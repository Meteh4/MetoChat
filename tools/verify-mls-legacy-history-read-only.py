#!/usr/bin/env python3
"""Gate for P04-037 — legacy group history stays read-only under MLS.

The acceptance ("new MLS state does not rewrite legacy epoch ciphertext") holds *behaviourally*: the two encryption
generations write disjoint column sets on the same `public.messages` row, and no routine writes both. Nothing in
the schema enforces that, so the whole guarantee lives in the routines — which means a single future `INSERT`
naming both generations would break it without any constraint complaining.

This gate classifies every `INSERT INTO public.messages` and every `UPDATE public.messages` in the migration tree by
the column set it touches, and refuses when:

  - a routine touches both generations and is not the documented tombstone, or
  - the MLS generation gains its first `UPDATE` path (the tree has 0 today, and that is the measurement), or
  - a legacy-only write site disappears, which would mean the legacy path was silently retired rather than
    preserved read-only, or
  - the page's figures drift from the tree.

The tombstone in `delete_message_for_everyone` is the interesting case: it nulls legacy and MLS columns together,
so a naive "no mixed write" rule would fail on a correct tree. It is therefore named and exempted *with its
sentinel* — the gate still refuses if a second mixed site appears.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

BOX = "P04-037"
DOC = "docs/security/mls-legacy-history-read-only.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
MIGRATIONS = "supabase/migrations"

LEGACY_COLUMNS = ("ciphertext", "nonce", "sender_key_id")
MLS_PREFIX = "mls_"

# The single routine allowed to name both generations. It is a user-requested tombstone for exactly one message id:
# it nulls both generations so a "deleted" row cannot still be opened. Any *other* mixed site is a rewrite.
TOMBSTONE_ROUTINE = "delete_message_for_everyone"

# Baseline counts. A drop in either generation's site count means one side was retired rather than preserved.
EXPECTED_LEGACY_INSERTS = 6
EXPECTED_LEGACY_UPDATES = 4
EXPECTED_MLS_INSERTS = 2
EXPECTED_MLS_UPDATES = 0


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def migration_files(root: Path) -> list[Path]:
    directory = root / MIGRATIONS
    return sorted(directory.glob("*.sql")) if directory.is_dir() else []


def _enclosing_routine(text: str, offset: int) -> str:
    names = [
        (m.start(), m.group(1))
        for m in re.finditer(r"create\s+(?:or\s+replace\s+)?function\s+(?:public\.)?(\w+)", text, re.I)
    ]
    enclosing = [name for start, name in names if start < offset]
    return enclosing[-1] if enclosing else "(top-level)"


def _classify(column_text: str) -> tuple[bool, bool]:
    lowered = column_text.lower()
    legacy = any(re.search(rf"\b{column}\b", lowered) for column in LEGACY_COLUMNS)
    mls = MLS_PREFIX in lowered
    return legacy, mls


def classify(root: Path) -> dict[str, list[tuple[str, int, str]]]:
    """Split every messages write into legacy-only / mls / mixed buckets."""
    buckets: dict[str, list[tuple[str, int, str]]] = {
        "legacy_inserts": [],
        "legacy_updates": [],
        "mls_inserts": [],
        "mls_updates": [],
        "mixed": [],
    }
    for path in migration_files(root):
        text = path.read_text(encoding="utf-8")
        if "public.messages" not in text and " messages" not in text:
            continue
        for match in re.finditer(r"insert\s+into\s+(?:public\.)?messages\s*\(([^)]*)\)", text, re.I):
            legacy, mls = _classify(match.group(1))
            line = text[: match.start()].count("\n") + 1
            routine = _enclosing_routine(text, match.start())
            if legacy and mls:
                buckets["mixed"].append((path.name, line, routine))
            elif legacy:
                buckets["legacy_inserts"].append((path.name, line, routine))
            elif mls:
                buckets["mls_inserts"].append((path.name, line, routine))
        for match in re.finditer(r"update\s+(?:public\.)?messages\b", text, re.I):
            statement = text[match.start() :]
            end = statement.find(";")
            body = statement if end < 0 else statement[:end]
            set_clause = re.search(r"set([\s\S]*?)where", body, re.I)
            if not set_clause:
                continue
            legacy, mls = _classify(set_clause.group(1))
            line = text[: match.start()].count("\n") + 1
            routine = _enclosing_routine(text, match.start())
            if legacy and mls:
                buckets["mixed"].append((path.name, line, routine))
            elif legacy:
                buckets["legacy_updates"].append((path.name, line, routine))
            elif mls:
                buckets["mls_updates"].append((path.name, line, routine))
    return buckets


def winning_tombstone_is_mixed(root: Path) -> bool | None:
    """Whether the *last* definition of the tombstone nulls both generations. None if undefined.

    Four definitions exist across the tree and only the last is live. Earlier ones set legacy columns only, so the
    check has to slice the winning body rather than scan a file.

    Inside that body the tombstone is not the only `update public.messages`: a second statement bumps `updated_at`
    on the replies that pointed at the deleted row. Matching `set ... where` on the statement is also unreliable
    because the tombstone's `where` clause is separated from its `set` list by comment lines. What is unambiguous is
    the pair of assignments the exemption is about, so the check looks for both.
    """
    latest: str | None = None
    for path in migration_files(root):
        text = path.read_text(encoding="utf-8")
        for match in re.finditer(
            r"create\s+(?:or\s+replace\s+)?function\s+(?:public\.)?" + TOMBSTONE_ROUTINE + r"\b", text, re.I
        ):
            following = re.search(r"create\s+(?:or\s+replace\s+)?function\s+", text[match.end() :], re.I)
            latest = text[match.end() :][: following.start()] if following else text[match.end() :]
    if latest is None:
        return None
    nulls_legacy = all(
        re.search(rf"\b{column}\s*=\s*null\b", latest, re.I) for column in LEGACY_COLUMNS
    )
    nulls_mls = bool(re.search(r"\bmls_\w+\s*=\s*null\b", latest, re.I))
    return bool(nulls_legacy and nulls_mls)


def findings(root: Path) -> list[str]:
    out: list[str] = []
    if not (root / MIGRATIONS).is_dir():
        return [f"F1: {MIGRATIONS} is missing"]

    buckets = classify(root)

    # ---- F1: no mixed write other than the tombstone ----
    for name, line, routine in buckets["mixed"]:
        if routine != TOMBSTONE_ROUTINE:
            out.append(
                f"F1: {name}:{line} in `{routine}` writes legacy and MLS columns in one statement; new MLS state "
                "would then be able to rewrite legacy epoch ciphertext, which is the acceptance"
            )

    # ---- F2: the MLS path has no UPDATE at all ----
    if buckets["mls_updates"]:
        sites = ", ".join(f"{n}:{l} ({r})" for n, l, r in buckets["mls_updates"])
        out.append(f"F2: the MLS generation has gained {len(buckets['mls_updates'])} UPDATE path(s): {sites}")

    # ---- F3: neither generation was silently retired ----
    if len(buckets["legacy_inserts"]) < EXPECTED_LEGACY_INSERTS:
        out.append(
            f"F3: legacy INSERT sites dropped to {len(buckets['legacy_inserts'])}, below the recorded "
            f"{EXPECTED_LEGACY_INSERTS}; the legacy path is being retired rather than preserved read-only"
        )
    if len(buckets["legacy_updates"]) < EXPECTED_LEGACY_UPDATES:
        out.append(
            f"F3: legacy UPDATE sites dropped to {len(buckets['legacy_updates'])}, below the recorded "
            f"{EXPECTED_LEGACY_UPDATES}"
        )
    if len(buckets["mls_inserts"]) < EXPECTED_MLS_INSERTS:
        out.append(
            f"F3: MLS INSERT sites dropped to {len(buckets['mls_inserts'])}, below the recorded "
            f"{EXPECTED_MLS_INSERTS}"
        )

    # ---- F4: the *winning* tombstone is still the tombstone ----
    # `delete_message_for_everyone` is created four times across the tree; only the last definition is live. The
    # earlier ones set legacy columns only, so a check over "any definition" would pass on a superseded body and a
    # check over "all definitions" would fail on a correct tree. What matters is the final one.
    if winning_tombstone_is_mixed(root) is not True:
        out.append(
            f"F4: the winning definition of `{TOMBSTONE_ROUTINE}` no longer nulls both generations; the documented "
            "exemption has nothing to exempt, and the page describes a routine that changed shape"
        )

    # ---- F5: the page's figures still match ----
    doc = read(root, DOC)
    if not doc:
        out.append(f"F5: {DOC} is missing")
    else:
        figures = {
            "legacy INSERT": len(buckets["legacy_inserts"]),
            "legacy UPDATE": len(buckets["legacy_updates"]),
            "MLS INSERT": len(buckets["mls_inserts"]),
            "MLS UPDATE": len(buckets["mls_updates"]),
        }
        for label, value in figures.items():
            if f"**{value}**" not in doc:
                out.append(f"F5: {DOC} does not carry the measured value {value} for {label!r}")

    # ---- F6: the box line exists in either state; the tick is the owner's recorded decision (2026-11-24) ----
    roadmap = read(root, ROADMAP)
    box_line = re.search(r"(?m)^- \[([ xX])\] \*\*" + BOX + r" \[", roadmap)
    if not box_line:
        out.append(f"F6: {ROADMAP} has no {BOX} box line")

    return out


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--report", action="store_true", help="print the measured figures")
    args = parser.parse_args()

    root = args.root.resolve()
    if args.report:
        buckets = classify(root)
        print(f"{BOX} measured figures")
        for key in ("legacy_inserts", "legacy_updates", "mls_inserts", "mls_updates", "mixed"):
            print(f"  {key:16s}: {len(buckets[key])}")
        for key in ("legacy_inserts", "legacy_updates", "mls_inserts", "mls_updates", "mixed"):
            for name, line, routine in buckets[key]:
                print(f"    {key:16s} {name}:{line}  {routine}")

    problems = findings(root)
    for problem in problems:
        print(problem)
    if problems:
        print(f"FAIL: {BOX} legacy-read-only invariants do not hold")
        return 1
    print(
        f"PASS: {BOX} behavioural invariants hold (legacy and MLS write disjoint column sets; "
        "0 MLS UPDATE paths; 1 documented tombstone)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
