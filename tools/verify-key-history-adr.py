#!/usr/bin/env python3
"""Verify ADR 0075 stays a citable record and never becomes a decision of its own (P02-052).

Why a script and not a review comment. The ADR's value is that every sentence can be checked against the tree.
The moment it drifts — a file renamed, a quote no longer there, a line number that slid off its target — it stops
being evidence and becomes prose, which is the failure mode this roadmap keeps hitting: a document asserting
something the code stopped saying.

Three checks guard the *claim*, not only the citations:

* the level sentence is quoted from ADR 0064 rather than re-derived, so there is one source of the stance;
* the operator-controlled disclaimer is cited from the migration header and the threat model, so the ADR cannot
  paraphrase "append-only" into something that sounds independent;
* the phrase "independent key transparency" may appear only on a line that negates it, which is P02-053's
  acceptance condition expressed as a lint.

And the ADR must keep disclaiming its own authority: it decides nothing while P02-053 is open. If a later edit
upgrades the Status line into an approval while the roadmap still shows the decision pending, that fails here.

Sources are compared after normalisation — markdown emphasis, code-span backticks, and comment leaders stripped,
whitespace collapsed — because every prose file here is hard-wrapped and a quote is allowed to span a line break.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ADR = Path("docs/adr/0075-key-history-and-transparency-level.md")

REQUIRED_SECTIONS = (
    "## The two things that get called transparency",
    "## The mechanism as shipped",
    "## What this can prove",
    "## What this cannot prove",
    "## DS equivocation and split-view limits",
    "## What P02-053 chose",
    "## Recorded limits",
)

# (why the sentence matters, the text that must carry it).
REQUIRED_CLAIMS = (
    ("the shipped level, quoted not re-derived", "client-checkpoint tamper-evident history only"),
    ("the witness gap named as such", "no independent publisher, no Merkle tree, no external witness"),
    ("the erase-path durability limit", "LocalTransactions.kt:46-48"),
    ("the cross-group check is not shipped", "P02-063 and still open"),
    ("the decision stays with the owner", "This document decides nothing"),
    ("the option table keeps B short of C", "the operator is still the publisher"),
    ("the count the code actually documents", "Four classes of answer"),
    ("the trust-on-first-use limit, in the file's words", "a decision that has not been made yet"),
)

# (cited file, sentence the ADR quotes from it).
QUOTES = (
    ("docs/adr/0064-e2ee-protocol-and-library-selection.md", "Key transparency level: client-checkpoint"),
    ("docs/adr/0064-e2ee-protocol-and-library-selection.md", "MLS is not a metadata-hiding system"),
    ("docs/security/e2ee-threat-model.md", "split-view attempts that require client detection"),
    ("docs/security/e2ee-threat-model.md", "Operator-only append-only history is not independent key"),
    (
        "supabase/migrations/20270118124000_mls_device_key_history.sql",
        "no independent publisher, no Merkle tree, no external witness",
    ),
    (
        "supabase/migrations/20270118124000_mls_device_key_history.sql",
        "which does not exist here and is not claimed here",
    ),
    (
        "supabase/migrations/20270118124000_mls_device_key_history.sql",
        "no promise that a compromised server cannot rewrite this table",
    ),
    ("supabase/migrations/20270118124000_mls_device_key_history.sql", "Refuses every UPDATE with EE023"),
    (
        "supabase/migrations/20270118124000_mls_device_key_history.sql",
        "Rows may be deleted only by the table owner",
    ),
    ("supabase/migrations/20270118124000_mls_device_key_history.sql", "EE023 key_history_append_only"),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        "internal data class KeyHistoryCheckpoint",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        "must be displayed as such",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        "it is history moving backwards, and it is treated as an attack until somebody proves otherwise",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        "why there are four rather than",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        "is a change somebody compared and accepted",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        "which no legitimate update does",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        "no two of them are handled by the same code path by accident",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        "never rendered in terms of who the person talks to",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        "fun outcome(classification: KeyChangeClass): SecurityOutcome",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/KeyHistoryCodec.kt",
        "read back wrong is worse than no checkpoint at all, because it can read as verified",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/PreferencesKeyHistoryStorage.kt",
        'const val KEY: String = "e2ee.key_history.v1"',
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/PreferencesKeyHistoryStorage.kt",
        "device that made the comparison",
    ),
    (
        "core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/LocalTransactions.kt",
        "clearAllTables()",
    ),
    (
        "supabase/migrations/20270118130900_mls_projection_ledger_requirement.sql",
        "shape, not provenance",
    ),
    ("docs/adr/0077-mls-as-ds-split-and-commit-ordering.md", "explicitly rejected as the sole signal"),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        "a decision that has not been made yet",
    ),
)

#: Every cited span in the document, bare `:84` included, attributed to the path it follows — which is how a
#: reader resolves it. Used to require that each ANCHORS range is a range the document actually cites, so the
#: numbers in the ADR are load-bearing and not decoration that can slide out of step with this table.
CITE_TOKEN = re.compile(
    r"`(?:(?P<file>[A-Za-z0-9_./-]+\.(?:kt|kts|sql|md|swift|py|toml)))?:(?P<first>\d+)(?:-(?P<last>\d+))?`"
)


def citation_spans(raw: str) -> list[tuple[str, int, int]]:
    spans: list[tuple[str, int, int]] = []
    last: str | None = None
    for match in CITE_TOKEN.finditer(raw):
        if match.group("file"):
            last = match.group("file")
        if last is None:
            continue
        first = int(match.group("first"))
        spans.append((last, first, int(match.group("last") or first)))
    return spans


def covers(spans: list[tuple[str, int, int]], rel: str, first: int, last: int) -> bool:
    name = Path(rel).name
    return any(
        Path(cited).name == name and start <= first and end >= last for cited, start, end in spans
    )


#: Symbols and file paths the ADR cites as evidence rather than quotes as prose: checked against the source only.
STRUCTURAL_QUOTES = {
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        "internal data class KeyHistoryCheckpoint",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        "fun outcome(classification: KeyChangeClass): SecurityOutcome",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/PreferencesKeyHistoryStorage.kt",
        'const val KEY: String = "e2ee.key_history.v1"',
    ),
    (
        "core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/LocalTransactions.kt",
        "clearAllTables()",
    ),
}

# (cited file, first line, last line, needle that must sit inside that window). The line numbers are the claim;
# a quote that exists somewhere else in the file is not the cited evidence.
ANCHORS = (
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        19,
        19,
        "internal data class KeyHistoryCheckpoint",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        27,
        56,
        "why there are four rather than",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        27,
        56,
        "data class Rollback",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        27,
        56,
        "it is treated as an attack",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        43,
        43,
        "the ordinary case",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        50,
        50,
        "previousFingerprint",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        36,
        36,
        "never rendered in terms of who the person talks to",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt",
        102,
        108,
        "SecurityOutcome.Alarm",
    ),
    ("docs/adr/0064-e2ee-protocol-and-library-selection.md", 229, 229, "MLS is not a metadata-hiding system"),
    ("docs/adr/0064-e2ee-protocol-and-library-selection.md", 231, 231, "Key transparency level: client-checkpoint"),
    ("docs/security/e2ee-threat-model.md", 51, 51, "Operator-only append-only history is not independent"),
    ("docs/security/e2ee-threat-model.md", 51, 51, "split-view attempts that require client detection"),
    (
        "supabase/migrations/20270118124000_mls_device_key_history.sql",
        13,
        15,
        "no new way for a client to write key material",
    ),
    ("supabase/migrations/20270118124000_mls_device_key_history.sql", 19, 26, "no external witness"),
    ("supabase/migrations/20270118124000_mls_device_key_history.sql", 33, 34, "order is the point"),
    ("supabase/migrations/20270118124000_mls_device_key_history.sql", 84, 84, "EE023"),
    ("supabase/migrations/20270118124000_mls_device_key_history.sql", 93, 93, "Rows may be deleted only by the table owner"),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/PreferencesKeyHistoryStorage.kt",
        32,
        32,
        "e2ee.key_history.v1",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/PreferencesKeyHistoryStorage.kt",
        8,
        13,
        "device that made the comparison",
    ),
    (
        "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/KeyHistoryCodec.kt",
        9,
        10,
        "read back wrong is worse than no checkpoint at all, because it can read as verified",
    ),
    (
        "core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/LocalTransactions.kt",
        46,
        48,
        "clearAllTables",
    ),
    (
        "supabase/migrations/20270118130900_mls_projection_ledger_requirement.sql",
        1,
        13,
        "shape, not provenance",
    ),
    ("docs/adr/0077-mls-as-ds-split-and-commit-ordering.md", 99, 99, "explicitly rejected as the sole signal"),
    ("docs/adr/0077-mls-as-ds-split-and-commit-ordering.md", 97, 101, "withhold proposals"),
    ("docs/adr/0077-mls-as-ds-split-and-commit-ordering.md", 106, 106, "Strong consistency costs availability"),
)


#: What the document must say once the owner has recorded a level: the choice, and the rule that enforces it.
POST_DECISION_CLAIMS = (
    ("recorded the same day by the owner as option A", "whose decision it was, in the Status line"),
    ("## What P02-053 chose", "the section that records the choice rather than the shortlist"),
    ("key-transparency", "the copy rule that pays option A's only cost"),
    ("Operator-only append-only history is not independent key transparency", "the disclaiming sentence verbatim"),
)

CITATION = re.compile(
    r"`((?:docs|core|feature|supabase|security|scripts)/[A-Za-z0-9_./-]+\.(?:kt|kts|sql|md|swift|py|toml))"
    r":(\d+)(?:-(\d+))?`"
)
MARKETING = "independent key transparency"
#: The roadmap box in its real shape: `- [ ] **P02-053 [OWNER][DECISION]** …`. Group 1 is the checkbox state.
ROADMAP_053 = re.compile(r"^- \[( |x)\] \*\*(P02-053[^*]*)\*\*", re.MULTILINE)
APPROVAL_WORDS = ("**Approved**", "Status:** Accepted", "is decided", "P02-053 is closed")
LEADER = re.compile(r"^[ \t]*(?:--|//)[ \t]*", re.M)


def norm(text: str) -> str:
    """Strip the markup a quote cannot survive intact, without changing what it says."""
    return re.sub(r"\s+", " ", LEADER.sub("", text.replace("**", "").replace("`", "").replace("*", ""))).strip()


def flat(root: Path, rel: str) -> str:
    return norm((root / rel).read_text(encoding="utf-8"))


def window(root: Path, rel: str, first: int, last: int) -> str:
    body = (root / rel).read_text(encoding="utf-8").splitlines()
    # Normalise per line, then join: LEADER anchors at a line start, and joining first would hide every
    # comment marker after the first line and leave "-- external witness" inside the compared text.
    return norm(" ".join(norm(line) for line in body[max(0, first - 3): min(len(body), last + 3)]))


def check(root: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []
    adr = root / ADR

    if not adr.is_file():
        return ([f"{ADR} does not exist; P02-052 asks for it"], notes)
    raw = adr.read_text(encoding="utf-8")
    doc = norm(raw)
    doc_lines = raw.splitlines()

    others = sorted(p.name for p in (root / "docs/adr").glob("0075-*.md") if p.name != ADR.name)
    if others:
        errors.append(f"docs/adr holds two ADRs numbered 0075: {', '.join(others + [ADR.name])}")

    for section in REQUIRED_SECTIONS:
        if norm(section) not in doc:
            errors.append(f"ADR 0075 lost a section: {section!r}")
    for why, needle in REQUIRED_CLAIMS:
        if norm(needle) not in doc:
            errors.append(f"ADR 0075 lost a claim ({why}): {needle!r}")

    # Every `path:N` / `path:N-M` citation must point at a real file and at lines that exist in it.
    cited = 0
    for match in CITATION.finditer(raw):
        rel, first, last = match.group(1), int(match.group(2)), int(match.group(3) or match.group(2))
        target = root / rel
        if not target.is_file():
            errors.append(f"ADR 0075 cites a file that is not there: {rel}")
            continue
        count = len(target.read_text(encoding="utf-8").splitlines())
        if last > count:
            errors.append(f"ADR 0075 cites {rel}:{first}-{last} but the file has {count} lines")
        cited += 1
    if cited < 10:
        errors.append(f"only {cited} file:line citations in ADR 0075; below 10 it is prose again")

    for rel, needle in QUOTES:
        if not (root / rel).is_file():
            errors.append(f"quoted source vanished: {rel}")
            continue
        if norm(needle) not in flat(root, rel):
            errors.append(f"{rel} no longer says {needle!r}, which ADR 0075 quotes")
        elif (rel, needle) not in STRUCTURAL_QUOTES and norm(needle) not in doc:
            errors.append(
                f"ADR 0075 no longer quotes {needle!r} from {rel}; the check is two-way, so a softened paraphrase "
                "in the document fails just like an edited source"
            )

    spans = citation_spans(raw)
    for rel, first, last, needle in ANCHORS:
        if not (root / rel).is_file():
            errors.append(f"anchored source vanished: {rel}")
            continue
        if not covers(spans, rel, first, last):
            errors.append(
                f"no citation in ADR 0075 covers {rel}:{first}-{last}, which this guard treats as the evidence "
                "for "
                f"{needle!r}; either the document moved its number or the table here did — bind them again"
            )
        if norm(needle) not in window(root, rel, first, last):
            errors.append(
                f"line anchor slid: {needle!r} is not near {rel}:{first}-{last} any more; re-measure the ADR "
                "against the code, do not edit the number until it matches"
            )

    # The copy rule, as a lint: the phrase is allowed only where it is negated.
    for number, line in enumerate(doc_lines, 1):
        clean = norm(line)
        if MARKETING in clean and " not " not in f" {clean} ":
            errors.append(
                f"ADR 0075:{number} states {MARKETING!r} without negating it; P02-053 is the decision that would "
                "change that, and it is open"
            )

    if not re.search(r"\*\*Status:\*\* Drafted", raw):
        errors.append("ADR 0075's Status line no longer says it was drafted by measurement under P02-052")
    for word in APPROVAL_WORDS:
        # Compared against the raw text on purpose: normalisation strips the `**` that makes "**Approved**" a
        # status marker rather than the key-change class `Approved`, which this ADR legitimately discusses.
        if word in raw:
            errors.append(f"ADR 0075 says {word!r}; it decides nothing while P02-053 is open")

    # Coupling to the owner's decision, with the roadmap line itself required to be findable: a regex that matches
    # nothing here would turn "still pending, so keep disclaiming" into a permanent pass.
    roadmap = root / "MetoChat_E2EE_Remediation_Roadmap.md"
    if roadmap.is_file():
        found = ROADMAP_053.findall(roadmap.read_text(encoding="utf-8"))
        if len(found) != 1:
            errors.append(
                f"expected exactly one P02-053 task line in the roadmap, found {len(found)}; the guard's coupling "
                "to that box cannot be trusted until the line is located"
            )
        elif found[0][0] == "x":  # checked box: a decision exists, so the record must show whose it was
            for needle, why in POST_DECISION_CLAIMS:
                if norm(needle) not in doc:
                    errors.append(
                        f"P02-053 is checked on the roadmap, so ADR 0075 must still carry {why}: {needle!r}"
                    )
        elif found[0][0] == " ":  # unchecked box: the decision is still the owner's
            if "P02-053 (the approval it waits for)" not in raw:
                errors.append(
                    "P02-053 is still open on the roadmap, so ADR 0075 must name it in its Roadmap tasks line as "
                    "the approval it waits for"
                )
            if "This document decides nothing" not in raw:
                errors.append("ADR 0075 dropped the sentence that says it has no decision authority")

    found = ROADMAP_053.findall(roadmap.read_text(encoding="utf-8")) if roadmap.is_file() else []
    state = {" ": "open", "x": "decided by the owner"}.get(found[0][0]) if len(found) == 1 else "not locatable"
    notes.append(
        f"{len(doc_lines)} lines, {cited} file:line citations, {len(ANCHORS)} line anchors re-measured, "
        f"{len(QUOTES)} quoted sentences re-read from source, P02-053 {state} on the roadmap"
    )
    return errors, notes


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--root", default=".", type=Path)
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args()
    errors, notes = check(args.root.resolve())
    if not args.quiet:
        for note in notes:
            print(f"  note: {note}")
        for error in errors:
            print(f"  FAIL: {error}")
        print(
            "PASS: ADR 0075's citations land, its quotes still exist, and it still disclaims its own authority"
            if not errors
            else f"{len(errors)} problem(s)"
        )
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
