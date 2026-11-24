#!/usr/bin/env python3
"""P04-025: AlreadyCommitted as confirmation, not a second commit.

The box names a string that does not exist in the tree, so the gate's first job is to keep that
zero honest: the moment someone adds an `AlreadyCommitted` outcome it must stop passing silently
and make the page say so. The rest of the gate holds the distinction the page draws — the server
deduplicates a commit by its exact bytes and refuses a second ledger row, but it has no
authoritative current epoch to advance, so "does not advance the epoch twice" is not enforceable
there and the box stays open.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

DOC = "docs/security/mls-already-committed-reconciliation.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
HANDOVER = "docs/qa/e2ee-series-agent-handover.md"
GATE = "tools/verify-mls-already-committed-reconciliation.py"
SUITE = "tools/test_verify_mls_already_committed_reconciliation.py"

SQL_SEQUENCE = "supabase/migrations/20270118131700_mls_group_commit_sequence.sql"
SQL_LIFECYCLE = "supabase/migrations/20261114143610_mls_group_lifecycle.sql"
KT_COORD = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
KT_REJECTION = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt"

BOXD = "P04-025"
DEMAND = "Handle AlreadyCommitted as confirmation/reconciliation rather than a second commit."
ACCEPT = (
    "Duplicate publication does not advance the epoch twice or create a second membership record."
)

MEASURED_KEYS = (
    "already-committed names in production",
    "hash-equality dedupe sites",
    "commit-hash unique constraints",
    "commit-sequence allocation sites",
    "epoch adjacency checks",
    "authoritative epoch columns on the group row",
    "claimed-at guards",
    "client receipt equality fields",
)

# (file, line, line count, expected snippet) — every pin must also be cited on the page.
PINS = (
    (SQL_SEQUENCE, 175, 175, "e.commit_hash = lower(p_commit_hash)"),
    (SQL_SEQUENCE, 177, 177, "if existing.id is not null then"),
    (SQL_SEQUENCE, 190, 190, "return query select existing.id"),
    (SQL_SEQUENCE, 128, 128, "p_epoch <> p_claimed_prior_epoch + 1"),
    (SQL_SEQUENCE, 212, 213, "select coalesce(max(e.commit_seq), 0) + 1"),
    (SQL_SEQUENCE, 230, 230, "and p.claimed_at is null"),
    (SQL_SEQUENCE, 155, 155, "for update;"),
    (SQL_LIFECYCLE, 42, 42, "mls_group_commit_events_hash_unique"),
    (SQL_LIFECYCLE, 7, 16, "create table if not exists public.mls_conversation_groups ("),
    (KT_COORD, 96, 96, "private var acceptedPending: AcceptedPending? = null"),
    (KT_COORD, 339, 346, "receipt.groupId != groupIdText"),
    (KT_COORD, 238, 238, "native.ensureGroup("),
)

COMPANIONS_OPEN = ("P04-024", "P04-026")
COMPANIONS_CLOSED = ("P04-019",)

MAX_LINE = 120

PRODUCTION_ROOTS = ("core", "feature", "app", "native", "supabase")
PRODUCTION_SUFFIXES = (".kt", ".sql")


def read(root: Path, rel: str) -> str:
    return (root / rel).read_text(encoding="utf-8")


def production_files(root: Path) -> list[Path]:
    out: list[Path] = []
    for area in PRODUCTION_ROOTS:
        base = root / area
        if not base.is_dir():
            continue
        for path in sorted(base.rglob("*")):
            if path.suffix not in PRODUCTION_SUFFIXES:
                continue
            text = str(path.relative_to(root))
            if "/build/" in text or "Test" in text or "/commonTest/" in text:
                continue
            out.append(path)
    return out


def strip_comments(text: str) -> str:
    """Drop SQL and Kotlin comments so a mention inside one is not a use site."""
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    text = re.sub(r"--[^\n]*", "", text)
    return re.sub(r"//[^\n]*", "", text)


def count_in_production(root: Path, pattern: str) -> int:
    hits = 0
    for path in production_files(root):
        hits += len(re.findall(pattern, strip_comments(path.read_text(encoding="utf-8"))))
    return hits


def distinct_receipt_fields(root: Path) -> int:
    """How many distinct receipt fields the client compares before it may merge natively.

    Scoped to the acceptance block itself: `receipt` is also the name of the durable Welcome
    acknowledgement record elsewhere in the coordinator, and counting those would measure a
    different thing than the page claims.
    """
    path = root / KT_COORD
    if not path.is_file():
        return -1
    text = strip_comments(path.read_text(encoding="utf-8"))
    # Anchor on the first comparison and read forward to the closing parenthesised condition.
    index = text.find("receipt.groupId !=")
    if index < 0:
        return -1
    tail = text[index:]
    end = tail.find("\n                ) {")
    block = tail if end < 0 else tail[:end]
    return len(set(re.findall(r"receipt\.([a-zA-Z]+)", block)))


def group_row_epoch_columns(root: Path) -> int:
    """The group row's declared columns that name an epoch. The page claims this is zero."""
    path = root / SQL_LIFECYCLE
    if not path.is_file():
        return -1
    text = strip_comments(path.read_text(encoding="utf-8"))
    match = re.search(
        r"create table if not exists public\.mls_conversation_groups\s*\((.*?)\n\);",
        text,
        re.S,
    )
    if match is None:
        return -1
    return len(re.findall(r"(?mi)^\s*(?:epoch|current_epoch|mls_epoch)\b", match.group(1)))


def measured(root: Path) -> dict[str, int]:
    return {
        "already-committed names in production": count_in_production(
            root, r"\bAlreadyCommitted\b|\balready_committed\b|\bALREADY_COMMITTED\b"
        ),
        "hash-equality dedupe sites": count_in_production(
            # Only the accept-path lookup that *returns* the existing row (`for update` after the
            # hash predicate). The group-state-echo publish guards with the same predicate raises
            # on mismatch instead, so it is a binding check, not a dedupe return site.
            root, r"commit_hash\s*=\s*lower\(p_commit_hash\)\s*for\s+update"
        ),
        "commit-hash unique constraints": count_in_production(
            root, r"mls_group_commit_events_hash_unique"
        ),
        "commit-sequence allocation sites": count_in_production(root, r"max\(e\.commit_seq\)"),
        "epoch adjacency checks": count_in_production(
            root, r"p_epoch\s*<>\s*p_claimed_prior_epoch\s*\+\s*1"
        ),
        "authoritative epoch columns on the group row": group_row_epoch_columns(root),
        "claimed-at guards": count_in_production(root, r"claimed_at\s+is\s+null"),
        "client receipt equality fields": distinct_receipt_fields(root),
    }


def parse_measured(text: str) -> dict[str, int] | None:
    match = re.search(r"(?m)^MEASURED:(.*)$", text)
    if not match:
        return None
    result: dict[str, int] = {}
    for part in match.group(1).split(";"):
        part = part.strip()
        if not part:
            continue
        if "=" not in part:
            return None
        key, value = part.rsplit("=", 1)
        key, value = key.strip(), value.strip()
        if not re.fullmatch(r"-?\d+", value):
            return None
        result[key] = int(value)
    return result


def note_line(lines: list[str], box: str) -> str | None:
    for line in lines:
        if line.startswith("  * **MEASURED") and f"{box}:" in line:
            return line
    return None


def box_line(lines: list[str], box: str) -> tuple[int, str] | None:
    pattern = re.compile(rf"^- \[[ x~]\] \*\*{re.escape(box)}\b")
    for index, line in enumerate(lines):
        if pattern.match(line):
            return index, line
    return None


def findings(root: Path, *, verbose: bool = False) -> list[str]:
    out: list[str] = []

    # ---- F1: the page exists and is a real page ----
    doc_path = root / DOC
    if not doc_path.is_file():
        return [f"F1: missing security page {DOC}"]
    doc = doc_path.read_text(encoding="utf-8")

    if f"**Box:** {BOXD}" not in doc:
        out.append(f"F1: {DOC} does not name {BOXD} in its header")
    if "left OPEN on purpose" not in doc:
        out.append(f"F1: {DOC} must say the box is left OPEN on purpose")
    if re.search(r"\bTODO\b|\bTBD\b|<placeholder>", doc):
        out.append(f"F1: {DOC} contains a TODO/TBD/placeholder")

    demand_flat = " ".join(DEMAND.split())
    if demand_flat not in " ".join(doc.split()):
        out.append(f"F1: {DOC} does not quote the roadmap demand verbatim")
    accept_flat = " ".join(ACCEPT.split())
    if accept_flat not in " ".join(doc.split()):
        out.append(f"F1: {DOC} does not quote the acceptance clause verbatim")

    if len(re.findall(r"(?m)^##\s*\d+\.", doc)) < 5:
        out.append(f"F1: {DOC} needs at least five numbered sections")

    for number, line in enumerate(doc.split("\n"), 1):
        if len(line) > MAX_LINE and not line.lstrip().startswith(("|", "MEASURED")):
            out.append(f"F1: {DOC}:{number} exceeds {MAX_LINE} columns")

    # ---- F2: every figure re-derives ----
    stated = parse_measured(doc)
    if stated is None:
        out.append(f"F2: {DOC} has no parsable `MEASURED:` block")
    else:
        if set(stated) != set(MEASURED_KEYS):
            out.append(f"F2: {DOC} MEASURED keys differ from the gate's expectations")
        else:
            actual = measured(root)
            for key in MEASURED_KEYS:
                if stated[key] != actual[key]:
                    out.append(
                        f"F2: {DOC} says {stated[key]} but the tree measures {actual[key]} "
                        f"for '{key}'"
                    )

    # ---- F3: the box stays open until the epoch becomes checkable ----
    roadmap_path = root / ROADMAP
    if not roadmap_path.is_file():
        out.append(f"F3: missing {ROADMAP}")
        # F4-F7 still run: a broken roadmap must not silently disable half the gate.
        lines, raw = [], ""
    else:
        lines = roadmap_path.read_text(encoding="utf-8").split("\n")
        found = box_line(lines, BOXD)
        if found is None:
            out.append(f"F3: {ROADMAP} has no box line for {BOXD}")
            raw = ""
        else:
            _, raw = found

    if "- [x]" in raw:
        # The ledger row is deduplicated by hash; the epoch is not checked against anything. A tick
        # would claim the acceptance's second clause, which the server has no state to enforce.
        out.append(
            f"F3: {BOXD} is ticked, but the DS stores no authoritative epoch to advance, so the "
            "acceptance's second clause cannot hold"
        )
    if "- [~]" in raw:
        out.append(f"F3: {BOXD} cannot be marked [~] N/A")

    for companion in (COMPANIONS_OPEN if lines else ()):
        entry = box_line(lines, companion)
        if entry is None:
            out.append(f"F3: companion box {companion} missing from {ROADMAP}")
        elif "- [x]" in entry[1]:
            out.append(f"F3: companion box {companion} is now [x]; this box's context changed")
    for companion in (COMPANIONS_CLOSED if lines else ()):
        entry = box_line(lines, companion)
        if entry is None:
            out.append(f"F3: previously closed companion {companion} missing from {ROADMAP}")
        elif "- [x]" not in entry[1]:
            out.append(f"F3: companion box {companion} is no longer closed")

    note = note_line(lines, BOXD) if lines else None
    if lines and note is None:
        out.append(f"F3: {ROADMAP} has no MEASURED sub-bullet for {BOXD}")
    elif note is not None:
        for token in ("(left OPEN on purpose)", DOC, GATE):
            if token not in note:
                out.append(f"F3: {BOXD} MEASURED sub-bullet is missing {token!r}")

    census = re.search(r"(?m)^\|\s*P04\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|", "\n".join(lines))
    if census is None:
        if lines:
            out.append("F3: no P04 census row in the roadmap")
    elif (int(census.group(1)), int(census.group(2)), int(census.group(3))) != (67, 20, 47):
        out.append("F3: P04 census drifted from 67 total / 20 completed / 47 remaining")

    # The closing condition must be an enumerated list inside its own section.
    closing = re.search(r"(?mis)^##\s*\d+\.[^\n]*clos[^\n]*\n(.*?)(?=^##\s|\Z)", doc)
    if closing is None:
        out.append(f"F3: {DOC} names no closing condition")
    elif not re.search(r"(?m)^\d+\.\s", closing.group(1)):
        out.append(f"F3: {DOC} closing condition is not an enumerated list")

    # ---- F4: every cite resolves and every pin is cited ----
    # Citations may be written as a bare file name or as the full repository-relative path; both
    # must resolve, and a path that is not under the cited file's directory must not.
    known: dict[str, int] = {}
    full_paths: dict[str, str] = {}
    for rel in (SQL_SEQUENCE, SQL_LIFECYCLE, KT_COORD, KT_REJECTION):
        path = root / rel
        length = len(path.read_text(encoding="utf-8").split("\n")) if path.is_file() else 0
        known[Path(rel).name] = length
        full_paths[rel] = length
    for name, count in known.items():
        if count == 0:
            out.append(f"F4: page cites unknown file or missing source {name}")

    cite = re.compile(r"`([A-Za-z0-9_./]+\.(?:kt|sql)):(\d+)(?:-(\d+))?`")
    for match in cite.finditer(doc):
        name, start = match.group(1), int(match.group(2))
        end = int(match.group(3)) if match.group(3) else start
        if name in known:
            length = known[name]
        elif name in full_paths:
            length = full_paths[name]
        else:
            out.append(f"F4: {DOC} cites unknown file {name}")
            continue
        if start < 1 or end > length or start > end:
            out.append(f"F4: {DOC} cites {name}:{start}-{end} outside 1..{length}")

    for line in doc.split("\n"):
        if re.search(r"`:\d", line) and not re.search(r"`[A-Za-z0-9_.]+\.[a-z]+:\d+", line):
            out.append(f"F4: {DOC} has an orphan bare cite: {line.strip()[:70]}")
            break

    for rel, line_no, line_count, snippet in PINS:
        path = root / rel
        if not path.is_file():
            out.append(f"F4: missing pinned source {rel}")
            continue
        body = path.read_text(encoding="utf-8").split("\n")
        if line_no > len(body):
            out.append(f"F4: {rel}:{line_no} is past the end of a {len(body)}-line file")
            continue
        window = "\n".join(body[line_no - 1 : line_no - 1 + line_count])
        if snippet not in window:
            out.append(f"F4: {rel}:{line_no} no longer carries {snippet!r}")
            continue
        name = Path(rel).name
        if f"{name}:{line_no}" not in doc and f"{rel}:{line_no}" not in doc:
            out.append(f"F4: {DOC} no longer cites pinned witness {name}:{line_no}")

    # ---- F5: the arrangement that makes the first clause true, and the absence that keeps the
    # ---- second clause unenforceable ----
    actual = measured(root)
    if actual["hash-equality dedupe sites"] != 1:
        out.append("F5: the RPC no longer returns an existing commit by its hash")
    if actual["commit-hash unique constraints"] != 1:
        out.append("F5: the commit-hash unique constraint is gone; two rows can carry one commit")
    if actual["commit-sequence allocation sites"] != 1:
        out.append("F5: the commit sequence is no longer allocated from the ledger")
    if actual["epoch adjacency checks"] != 1:
        out.append("F5: the epoch-adjacency shape check is gone")
    if actual["claimed-at guards"] < 12:
        out.append("F5: a KeyPackage claim lost its claimed_at guard")
    if actual["client receipt equality fields"] < 7:
        out.append("F5: the client receipt comparison lost a field")

    # The page's central claim, in both directions.
    if actual["already-committed names in production"] != 0:
        out.append(
            "F5: an AlreadyCommitted outcome now exists; the page's premise is stale and the "
            "reconciliation must be documented before this box can stay as measured"
        )
    if actual["authoritative epoch columns on the group row"] != 0:
        out.append(
            "F5: mls_conversation_groups now stores an epoch; the server can check the claim, so "
            "the box's closing condition may be satisfiable and the page is out of date"
        )

    # ---- F6: the page must not overclaim ----
    overreach = (
        re.compile(r"\b(?:the\s+)?duplicate\s+publication\s+(?:is|can\s+no\s+longer)\b", re.I),
        re.compile(rf"\b{BOXD}\s+is\s+(?:now\s+)?(?:closed|complete|done)\b", re.I),
        re.compile(r"\b(?:the\s+)?epoch\s+(?:is\s+now\s+|can\s+now\s+be\s+)?checked\b", re.I),
        re.compile(r"\bthe\s+server\s+(?:now\s+)?tracks\s+the\s+(?:current\s+)?epoch\b", re.I),
    )
    for pattern in overreach:
        for match in pattern.finditer(doc):
            # Negation is exempt only inside the same sentence: the pages negate constantly, and a
            # fixed character window let a real overclaim hide behind an unrelated "not".
            start = max(doc.rfind(". ", 0, match.start()), doc.rfind("\n\n", 0, match.start()))
            end = doc.find(". ", match.end())
            sentence = doc[start + 1 : (end + 1 if end >= 0 else len(doc))]
            if re.search(r"\b(?:not|never|no|cannot)\b", sentence, re.I):
                continue
            out.append(f"F6: {DOC} claims work the tree does not do: {match.group(0)!r}")
            break

    # ---- F7: registration ----
    if not (root / GATE).is_file():
        out.append(f"F7: gate file {GATE} is missing")
    if not (root / SUITE).is_file():
        out.append(f"F7: mutation suite {SUITE} is missing")

    baseline = root / BASELINE
    if not baseline.is_file():
        out.append(f"F7: missing {BASELINE}")
    else:
        text = baseline.read_text(encoding="utf-8")
        row = next(
            (line for line in text.split("\n") if line.startswith(f"| `python3 {GATE}` |")),
            None,
        )
        if row is None:
            out.append(f"F7: {GATE} is not registered as an exit-0 entry point in {BASELINE}")
        elif BOXD not in row or DOC not in row:
            out.append(f"F7: the {BASELINE} row for {GATE} must name both {BOXD} and {DOC}")

    for layer in ("static", "gradle", "cargo", "device", "probe"):
        if f"`{layer}`:" not in doc:
            out.append(f"F7: {DOC} carries no verdict for `{layer}`")

    if verbose:
        print(f"P04-025 measurements from {root}:")
        for key in MEASURED_KEYS:
            print(f"  {key} = {actual.get(key, '?')}")
    return out


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", default=".", help="repository root")
    parser.add_argument("--report", action="store_true", help="print the measurements")
    args = parser.parse_args(argv)

    root = Path(args.root).resolve()
    out = findings(root, verbose=args.report)
    if out:
        for finding in out:
            print(f"FAIL: {finding}", file=sys.stderr)
        return 1
    print(
        "PASS: P04-025 open-on-purpose invariants hold "
        "(commits dedupe by hash under a unique constraint; the group row stores no epoch to check)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
