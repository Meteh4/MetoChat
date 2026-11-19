#!/usr/bin/env python3
"""P04-024: re-encryption under a new epoch after the exact ciphertext is durable.

This box has two halves that look like one. The acceptance — unknown delivery resolves by
confirming the same bytes — holds structurally: the durable MLS envelope is written three times
and cleared zero times, so nothing can re-derive it from plaintext. The demand — prevent
re-encryption under a new epoch — is not satisfied for the message, only for the outbox row,
because the edit path re-seals at whatever epoch is current.

The gate therefore holds the absence *and* the presence at once: it fails if the page claims the
outbox can be re-encrypted, and it also fails if someone "fixes" the box by deleting the edit path
or by making the envelope clearable.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

DOC = "docs/security/mls-reecryption-after-durable-ciphertext.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
HANDOVER = "docs/qa/e2ee-series-agent-handover.md"
GATE = "tools/verify-mls-reecryption-after-durable-ciphertext.py"
SUITE = "tools/test_verify_mls_reecryption_after_durable_ciphertext.py"

KT_REPO = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OfflineFirstMessageRepository.kt"
KT_SENDER = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt"
KT_ATOMIC = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsAtomicCommit.kt"
KT_CONFIRM = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/MessageSendConfirmation.kt"

BOXD = "P04-024"
DEMAND = (
    "Prevent re-encryption under a new epoch after the exact ciphertext enters the durable outbox."
)
ACCEPT = "Unknown delivery uses confirmation/retry of the same bytes."

MEASURED_KEYS = (
    "sites that clear a durable MLS envelope",
    "sites that write a durable MLS envelope",
    "atomic-commit envelope equality guards",
    "epoch-dependent re-seal sites",
    "exact-transport verification sites",
    "unknown-delivery exception sites",
    "confirm-before-submit sites",
    "local retry entry points",
)

# (file, line, line count, expected snippet) — every pin must also be cited on the page.
PINS = (
    (KT_REPO, 1904, 1904, "prior.mlsEnvelope == null"),
    (KT_REPO, 1942, 1942, "mlsEnvelope = committed.envelope"),
    (KT_REPO, 1960, 1960, "confirmBeforeSubmit = prior.mlsEnvelope != null"),
    (KT_REPO, 1970, 1970, "mlsEnvelope = committed.envelope"),
    (KT_REPO, 915, 915, "private suspend fun editGroupEncrypted("),
    (KT_REPO, 941, 941, "val sealed = session.seal(groupId"),
    (KT_REPO, 951, 951, "epoch = sealed.epoch"),
    (KT_SENDER, 357, 357, "if (existing != null)"),
    (KT_SENDER, 743, 743, "private fun matchesExactTransport("),
    (KT_ATOMIC, 352, 352, "existing != null && !existing.matches("),
    (KT_ATOMIC, 373, 373, "mlsEnvelope = MlsOutboxEnvelope("),
    (KT_ATOMIC, 698, 698, "existing != null && !existing.matches("),
)

COMPANIONS_OPEN = ("P04-023", "P04-025")
# Two previously closed neighbours are listed so a regression that reopens them is caught.
COMPANIONS_CLOSED = ("P04-019",)

MAX_LINE = 120

PRODUCTION_ROOTS = ("core", "feature", "app", "native")


def read(root: Path, rel: str) -> str:
    return (root / rel).read_text(encoding="utf-8")


def production_files(root: Path) -> list[Path]:
    out: list[Path] = []
    for area in PRODUCTION_ROOTS:
        base = root / area
        if not base.is_dir():
            continue
        for path in sorted(base.rglob("*.kt")):
            text = str(path.relative_to(root))
            if "/build/" in text or "Test" in text or "/commonTest/" in text:
                continue
            out.append(path)
    return out


def strip_comments(text: str) -> str:
    """Drop line and block comments so a mention inside a comment is not a use site."""
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return re.sub(r"//[^\n]*", "", text)


def count_in_production(root: Path, pattern: str, *, code_only: bool = True) -> int:
    hits = 0
    for path in production_files(root):
        text = path.read_text(encoding="utf-8")
        if code_only:
            text = strip_comments(text)
        hits += len(re.findall(pattern, text))
    return hits


def measured(root: Path) -> dict[str, int]:
    return {
        "sites that clear a durable MLS envelope": count_in_production(
            root, r"\bmlsEnvelope\s*=\s*null\b"
        ),
        "sites that write a durable MLS envelope": count_in_production(
            root, r"\bmlsEnvelope\s*=\s*(?:committed\.envelope|MlsOutboxEnvelope\()"
        ),
        "atomic-commit envelope equality guards": count_in_production(
            root, r"existing\s*!=\s*null\s*&&\s*!existing\.matches\("
        ),
        "epoch-dependent re-seal sites": count_in_production(
            root, r"val\s+sealed\s*=\s*session\.seal\(groupId"
        ),
        "exact-transport verification sites": count_in_production(root, r"\bmatchesExactTransport\("),
        "unknown-delivery exception sites": count_in_production(root, r"DeliveryUnknownException\("),
        "confirm-before-submit sites": count_in_production(root, r"\bconfirmBeforeSubmit\b"),
        "local retry entry points": count_in_production(root, r"override fun retryMessage\("),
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

    # ---- F3: the box stays open until the demand is decided, not just guarded ----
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
        # The outbox half is genuinely airtight; the edit half is not. A tick here would claim the
        # demand holds for the message, which no rule in the tree states.
        out.append(
            f"F3: {BOXD} is ticked, but the tree re-seals an edited message under the current "
            "epoch and states no rule for the durable row that outlived it"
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
    if note is None:
        out.append(f"F3: {ROADMAP} has no MEASURED sub-bullet for {BOXD}")
    else:
        for token in ("(left OPEN on purpose)", DOC, GATE):
            if token not in note:
                out.append(f"F3: {BOXD} MEASURED sub-bullet is missing {token!r}")

    census = re.search(r"(?m)^\|\s*P04\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|", "\n".join(lines))
    if census is None and not lines:
        census = None  # already reported above; do not repeat
    if census is None:
        out.append("F3: no P04 census row in the roadmap")
    elif (int(census.group(1)), int(census.group(2)), int(census.group(3))) != (67, 15, 52):
        out.append("F3: P04 census drifted from 67 total / 15 completed / 52 remaining")

    # The page must name a closing condition, and the condition must be an enumerated list *inside
    # that section* — a numbered step anywhere else on the page is not a closing condition.
    closing = re.search(r"(?mis)^##\s*\d+\.[^\n]*clos[^\n]*\n(.*?)(?=^##\s|\Z)", doc)
    if closing is None:
        out.append(f"F3: {DOC} names no closing condition")
    elif not re.search(r"(?m)^\d+\.\s", closing.group(1)):
        out.append(f"F3: {DOC} closing condition is not an enumerated list")

    # ---- F4: every cite resolves and every pin is cited ----
    known: dict[str, int] = {}
    for rel in (KT_REPO, KT_SENDER, KT_ATOMIC, KT_CONFIRM):
        path = root / rel
        known[Path(rel).name] = len(path.read_text(encoding="utf-8").split("\n")) if path.is_file() else 0
    for name, count in known.items():
        if count == 0:
            out.append(f"F4: page cites unknown file or missing source {name}")

    cite = re.compile(r"`([A-Za-z0-9_.]+\.kt):(\d+)(?:-(\d+))?`")
    for match in cite.finditer(doc):
        name, start = match.group(1), int(match.group(2))
        end = int(match.group(3)) if match.group(3) else start
        if name not in known:
            out.append(f"F4: {DOC} cites unknown file {name}")
            continue
        if start < 1 or end > known[name] or start > end:
            out.append(f"F4: {DOC} cites {name}:{start}-{end} outside 1..{known[name]}")

    for line in doc.split("\n"):
        if re.search(r"`:\d", line) and not re.search(r"`[A-Za-z0-9_]+\.[a-z]+:\d+", line):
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
        if f"{name}:{line_no}" not in doc:
            out.append(f"F4: {DOC} no longer cites pinned witness {name}:{line_no}")

    # ---- F5: the structural absences that make the acceptance true ----
    actual = measured(root)
    if actual["sites that clear a durable MLS envelope"] != 0:
        out.append("F5: a durable MLS envelope can now be cleared, which removes the acceptance")
    if actual["sites that write a durable MLS envelope"] != 3:
        out.append("F5: the durable MLS envelope is no longer written at exactly three sites")
    if actual["atomic-commit envelope equality guards"] != 2:
        out.append("F5: the atomic commit no longer refuses a disagreeing durable envelope")
    if actual["exact-transport verification sites"] < 3:
        out.append("F5: the exact-transport verification lost a call site")
    if actual["epoch-dependent re-seal sites"] == 0:
        out.append("F5: the edit path no longer re-seals; the page's central finding is gone")
    if actual["unknown-delivery exception sites"] < 5:
        out.append("F5: an unknown delivery no longer surfaces as its own typed exception")

    # ---- F6: the page must not overclaim ----
    overreach = (
        re.compile(r"\b(?:the\s+)?re-?encryption\s+(?:is\s+)?(?:now\s+)?prevented\b", re.I),
        re.compile(rf"\b{BOXD}\s+is\s+(?:now\s+)?(?:closed|complete|done)\b", re.I),
        re.compile(r"\bthe\s+edit\s+path\s+(?:also\s+)?(?:refuses|is\s+blocked)\b", re.I),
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
        print(f"P04-024 measurements from {root}:")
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
        "PASS: P04-024 open-on-purpose invariants hold "
        "(durable MLS envelope written 3x and cleared 0x; the edit path re-seals at the current epoch)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
