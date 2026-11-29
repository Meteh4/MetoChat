#!/usr/bin/env python3
"""Static verifier for P04-022: the refusal classes that reach the UI as one word.

P04-022 asks to "Map refusal classes to distinct domain/UI outcomes", with the acceptance "a
temporary epoch race is not shown as an irreversible encryption defect".

The measurement is unusually clean, and it goes the wrong way. `MlsOutgoingMessageSender` already
computes **six** distinct `MlsFailureCode` values in the sender, alongside eleven `Refused` returns, including
`StaleEpoch` at the very three sites the acceptance is about — and then returns one fieldless
`data object Refused`. The repository maps that single value onto `MessageError.EncryptionFailed`,
which is documented as the irreversible "content could not be encrypted" case.

So the information exists, is written to a log, and is discarded before the caller sees it. The box
stays open until `Refused` carries a reason and `MessageError` has a transient seat to receive it.

This gate guards an OPEN box in the P04-013…021 family, and like its neighbours it fires in both
directions: it refuses the tick while the fold stands, and it refuses the page the moment the fold
closes — because then the page's central sentence ("one word") would be false.

  * F1  the page names the box, says it is open on purpose, and quotes both halves verbatim.
  * F2  every figure in the page's `MEASURED:` block is re-derived from source.
  * F3  bidirectional: refuses a tick while the single-value fold stands; fires when it closes.
  * F4  every cited line resolves and every pinned witness still carries its needle.
  * F5  the three absences the argument rests on are held individually.
  * F6  overreach: the page may not claim the classes are mapped, nor call the box closed.
  * F7  registration: baseline row and `**Layer status.**` verdicts.

Run:  python3 tools/verify-mls-refusal-class-ui-mapping.py [--report]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

DOC = "docs/security/mls-refusal-class-ui-mapping.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
HANDOVER = "docs/qa/e2ee-series-agent-handover.md"
GATE = "tools/verify-mls-refusal-class-ui-mapping.py"
SUITE = "tools/test_verify_mls_refusal_class_ui_mapping.py"
BOX = "P04-022"

DEMAND_VERBATIM = "Map refusal classes to distinct domain/UI outcomes."
ACCEPTANCE_VERBATIM = (
    "**Acceptance:** a temporary epoch race is not shown as an irreversible encryption defect."
)

KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
KT_SENDER = f"{KDATA}/e2ee/MlsOutgoingMessageSender.kt"
KT_REJECTION = f"{KDATA}/e2ee/MlsRemoteRejection.kt"
KT_REPO = f"{KDATA}/message/OfflineFirstMessageRepository.kt"
KT_ERROR = "core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/message/MessageError.kt"

KT_FILES = (KT_SENDER, KT_REJECTION, KT_REPO, KT_ERROR)

MEASURED_KEYS = (
    "MlsOutgoingCommitResult.Refused return sites",
    "distinct MlsFailureCode values logged in the sender",
    "MessageError members",
    "MessageError.EncryptionFailed production producers",
    "MessageError members naming a transient epoch race",
    "stale-epoch diagnostic sites that return Refused",
    "retryability booleans in MlsRemoteRejection entries",
    "callers of the Refused arm in the message repository",
)

PINS: dict[tuple[str, int, int], str] = {
    (KT_SENDER, 320, 320): r"data object Refused : MlsOutgoingCommitResult",
    (KT_SENDER, 593, 593): r"candidate\.epoch != conversation\.checkpoint\.epoch",
    (KT_SENDER, 623, 623): r"committed leaf checkpoint changed before atomic write",
    (KT_SENDER, 584, 584): r"native candidate failed post-fence validation",
    (KT_REPO, 2014, 2015): r"MlsOutgoingCommitResult\.Refused -> \{\s*\n\s*fail\(store, clientId, MessageError\.EncryptionFailed\)",
    (KT_ERROR, 116, 118): r"the content could not be encrypted, so nothing was sent",
    (KT_REJECTION, 265, 265): r"is Rejection -> !rejection\.retryable",
    (KT_REJECTION, 287, 296): r"internal data class MlsKeyPackageTopUp",
}

# Boxes this page names as context; all are still open except P04-019, which closed by measurement.
OPEN_SIBLINGS = ("P04-013", "P04-021", "P04-027")
CLOSED_SIBLINGS = ("P04-019",)

OVERREACH: tuple[tuple[re.Pattern[str], str], ...] = (
    (
        re.compile(
            r"\b(?:the|each|every)\s+(?:distinct\s+)?refusal\s+class(?:es)?\s+(?:is|are)\s+(?:now\s+)?mapped\b",
            re.I,
        ),
        "claims the refusal classes are mapped while Refused carries no reason",
    ),
    (
        re.compile(r"\bP04-022\s+(?:is|stands)\s+(?:now\s+)?(?:closed|complete|satisfied|done)\b", re.I),
        "claims the box is closed while every refusal still renders as EncryptionFailed",
    ),
    (
        re.compile(
            r"\ba\s+(?:transient|temporary)\s+epoch\s+race\s+is\s+(?:shown|rendered|surfaced)\s+as\s+(?:a\s+)?"
            r"(?:distinct|separate|retryable|its\s+own)\b",
            re.I,
        ),
        "claims the epoch race has its own outcome, which the one-word fold denies",
    ),
)

NEGATION = re.compile(
    r"\b(?:no|not|never|neither|nor|none|nothing|zero|without|absent|missing|lacks?|omits?|"
    r"fails?|refuses?|blocks?|forbids?|until|before|contradicts?|corrects?|narrows?|rests?|depends?|"
    r"open|does\s+not|instead|cannot|would|is\s+the\s+exact)\b",
    re.I,
)

# Names a MessageError member would need before this box could tick.
TRANSIENT_SEAT = re.compile(
    r"data\s+(?:object|class)\s+(?:[A-Za-z]*Epoch[A-Za-z]*|GroupMoved|StaleEpoch|EpochChanged)\s*[:,]",
)


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def clean_kotlin(src: str) -> str:
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    return re.sub(r"//[^\n]*", "", src)


def parse_measured(raw: str) -> dict[str, int] | None:
    lines = raw.split("\n")
    try:
        start = next(i for i, line in enumerate(lines) if line.startswith("MEASURED:"))
    except StopIteration:
        return None
    chunk = lines[start][len("MEASURED:"):]
    idx = start + 1
    while idx < len(lines) and lines[idx].strip() and not lines[idx].startswith("#"):
        chunk += " " + lines[idx]
        idx += 1
    parsed: dict[str, int] = {}
    for piece in chunk.split(";"):
        piece = piece.strip()
        if not piece:
            continue
        if "=" not in piece:
            return None
        key, value = piece.split("=", 1)
        key = " ".join(key.split())
        value = value.strip()
        if not re.fullmatch(r"-?\d+", value) or key in parsed:
            return None
        parsed[key] = int(value)
    return parsed


def measured(root: Path) -> dict[str, int]:
    sender = clean_kotlin(read(root, KT_SENDER))
    rejection = clean_kotlin(read(root, KT_REJECTION))
    repo = clean_kotlin(read(root, KT_REPO))
    error = clean_kotlin(read(root, KT_ERROR))

    refused_sites = len(re.findall(r"MlsOutgoingCommitResult\.Refused\b", sender))
    codes = len(set(re.findall(r"MlsFailureCode\.([A-Za-z]+)", sender)))

    error_members = len(re.findall(r"(?m)^\s*public\s+data\s+(?:object|class)\s+\w+", error))
    # Every production Kotlin file, not just core/: the UI translation lives in feature/ and is the
    # whole point of a box about what the user is shown.
    encryption_producers = 0
    for path in root.rglob("*.kt"):
        rel = path.as_posix()
        if "Test" in rel or "/build/" in rel:
            continue
        blob = clean_kotlin(path.read_text(encoding="utf-8", errors="replace"))
        encryption_producers += len(re.findall(r"MessageError\.EncryptionFailed", blob))

    transient_members = len(
        re.findall(
            r"(?m)^\s*public\s+data\s+(?:object|class)\s+(?:[A-Za-z]*Epoch[A-Za-z]*|GroupMoved|StaleEpoch)\s*[:,]",
            error,
        )
    )

    # The three stale-epoch sites: a `StaleEpoch` diagnostic whose enclosing block returns Refused.
    stale_sites = 0
    for block in re.split(r"(?m)^\s*(?=if \()", sender):
        if "MlsFailureCode.StaleEpoch" in block and "MlsOutgoingCommitResult.Refused" in block:
            stale_sites += block.count("MlsFailureCode.StaleEpoch")
    if stale_sites == 0:
        stale_sites = len(re.findall(r"MlsFailureCode\.StaleEpoch", sender))

    retry_flags = len(re.findall(r",\s*(?:true|false)\)", rejection))
    repo_arms = len(re.findall(r"MlsOutgoingCommitResult\.Refused\s*->", repo))

    values = (
        refused_sites,
        codes,
        error_members,
        encryption_producers,
        transient_members,
        stale_sites,
        retry_flags,
        repo_arms,
    )
    return dict(zip(MEASURED_KEYS, values))


def findings(root: Path) -> list[str]:
    out: list[str] = []
    if not (root / DOC).is_file():
        return [f"F1: missing security page {DOC}"]
    raw = read(root, DOC)
    lines = raw.split("\n")
    flat = " ".join(raw.split())
    nostar = flat.replace("*", "")

    # ---- F1 ----
    box_line = next((line for line in lines if line.startswith("**Box:**")), "")
    if not box_line:
        out.append("F1: the page carries no `**Box:**` line")
    elif BOX not in box_line:
        out.append(f"F1: `**Box:**` line does not name {BOX}")
    elif "left OPEN on purpose" not in box_line:
        out.append(f"F1: the `**Box:**` line must say {BOX} is 'left OPEN on purpose'")
    if re.search(r"\bTODO\b|\bTBD\b|\bplaceholder\b", raw):
        out.append("F1: the page still carries a TODO/TBD/placeholder")
    if len(re.findall(r"^## \d", raw, re.M)) < 5:
        out.append("F1: the page needs at least five numbered sections")
    for idx, line in enumerate(lines, 1):
        if (
            line.lstrip().startswith(("|", "MEASURED:"))
            or line.startswith(("  ", "    ", "```"))
            or re.match(r"^\d+\. ", line)
        ):
            continue
        if len(line) > 120:
            out.append(f"F1: {DOC}:{idx} exceeds 120 columns ({len(line)})")

    roadmap = read(root, ROADMAP)
    rm_lines = roadmap.split("\n")
    item_idx = -1
    for idx, line in enumerate(rm_lines):
        if line.startswith("- [") and f"**{BOX}" in line:
            item_idx = idx
            break
    if item_idx < 0:
        out.append(f"F1: {BOX} is missing from {ROADMAP}")
        item_line = ""
    else:
        item_line = rm_lines[item_idx]
        demand, _, acceptance = item_line.partition("**Acceptance:**")
        demand = re.sub(rf"^\s*-?\s*\[[ xX~]\]\s*\*\*{BOX}[^*]*\*\*\s*", "", demand)
        for part, label in ((demand, "the roadmap demand"), (acceptance, "the acceptance clause")):
            text = " ".join(part.split()).replace("*", "")
            if len(text) > 12 and text not in nostar:
                out.append(f"F1: the page does not quote {label} verbatim")

    # ---- F2 ----
    got = measured(root)
    stated = parse_measured(raw)
    if stated is None:
        out.append("F2: no parsable `MEASURED:` block")
    elif set(stated) != set(MEASURED_KEYS):
        out.append(
            f"F2: MEASURED keys differ (missing={sorted(set(MEASURED_KEYS) - set(stated))}, "
            f"unexpected={sorted(set(stated) - set(MEASURED_KEYS))})"
        )
    else:
        for key, value in stated.items():
            if got[key] != value:
                out.append(f"F2: `{key}` says {value} but the tree measures {got[key]}")

    # ---- F3: bidirectional on the fold ----
    state = None
    if item_line:
        m_state = re.match(r"^- \[([ x~])\]", item_line)
        state = m_state.group(1) if m_state else None

    refusal_carries_reason = bool(
        re.search(r"data\s+class\s+Refused\s*\(", clean_kotlin(read(root, KT_SENDER)))
    )
    has_transient_seat = bool(TRANSIENT_SEAT.search(clean_kotlin(read(root, KT_ERROR))))
    fold_stands = not refusal_carries_reason and not has_transient_seat

    if state == "x":
        if fold_stands:
            out.append(
                f"F3: {BOX} is ticked, but `Refused` is still a fieldless object and {KT_ERROR} has no "
                "member for a transient epoch race; the fold stands"
            )
    elif state == "~":
        out.append(f"F3: {BOX} cannot be marked [~] N/A; the mapping is missing, not inapplicable")
    if fold_stands:
        if "closing would require" not in raw.lower():
            out.append(f"F3: {BOX} is open for the measured reason but the page names no closing condition")
    else:
        out.append(
            "F3: `Refused` now carries a reason or `MessageError` has a transient seat; the page's "
            "one-word finding is stale and the box must be re-evaluated rather than left open"
        )

    if item_idx >= 0:
        if item_idx + 1 >= len(rm_lines) or not rm_lines[item_idx + 1].startswith("  * **MEASURED "):
            out.append(f"F3: missing MEASURED sub-bullet directly beneath {BOX}")
        else:
            note = rm_lines[item_idx + 1]
            for required in (BOX, DOC, GATE, "mutation cases", "left OPEN on purpose"):
                if required not in note:
                    out.append(f"F3: {BOX} MEASURED sub-bullet is missing `{required}`")
            anchor = f"Evidence page `{DOC}`"
            if roadmap.count(anchor) != 1:
                out.append(
                    f"F3: `{ROADMAP}` carries {roadmap.count(anchor)} `{anchor}` anchors; the note must "
                    "be the only one a mutation can edit"
                )

    for sibling in OPEN_SIBLINGS:
        m_sib = re.search(rf"(?m)^- \[([ x~])\] \*\*{re.escape(sibling)}\b", roadmap)
        if not m_sib:
            out.append(f"F3: companion box {sibling} missing from {ROADMAP}")
        elif m_sib.group(1) != " ":
            out.append(f"F3: companion box {sibling} is now [{m_sib.group(1)}]; re-evaluate {DOC}")
    for sibling in CLOSED_SIBLINGS:
        m_sib = re.search(rf"(?m)^- \[([ x~])\] \*\*{re.escape(sibling)}\b", roadmap)
        if not m_sib:
            out.append(f"F3: companion box {sibling} missing from {ROADMAP}")
        elif m_sib.group(1) != "x":
            out.append(f"F3: companion box {sibling} is no longer closed; re-evaluate {DOC}")

    p04_states = re.findall(r"(?m)^- \[([ x~])\] \*\*P04-\d{3}[a-z]?\b", roadmap)
    m_row = re.search(r"(?m)^\|\s*P04\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|", roadmap)
    if m_row:
        want = (
            len(p04_states),
            sum(1 for s in p04_states if s == "x"),
            sum(1 for s in p04_states if s == " "),
        )
        if tuple(int(x) for x in m_row.groups()) != want:
            out.append(f"F3: roadmap §1.3 P04 census drifted from actual {want}")
    else:
        out.append("F3: roadmap §1.3 P04 census row is missing")

    # ---- F4 ----
    cite_re = re.compile(
        r"(?P<file>(?:[A-Za-z0-9_./-]+/)?[A-Za-z0-9_-]+\.(?:sql|kt|rs|md)):"
        r"(?P<ranges>\d+(?:-\d+)?(?:\s*,\s*\d+(?:-\d+)?)*)"
    )
    bare_re = re.compile(r"(?<![A-Za-z0-9_./:-]):(?P<a>\d+)(?:-(?P<b>\d+))?\b")
    resolvable: dict[str, str] = {}
    for rel in (ROADMAP, HANDOFF, HANDOVER, GATE, BASELINE) + KT_FILES:
        resolvable[rel] = rel
        resolvable[Path(rel).name] = rel

    cited: dict[str, list[tuple[int, int]]] = {}
    cache: dict[str, list[str]] = {}
    for lineno, line in enumerate(lines, 1):
        current: str | None = None
        for m in cite_re.finditer(line):
            rel = resolvable.get(m.group("file"))
            if rel is None:
                out.append(f"F4: line {lineno} cites unknown file `{m.group('file')}`")
                current = None
                continue
            current = rel
            for part in m.group("ranges").split(","):
                part = part.strip()
                if "-" in part:
                    a_s, b_s = part.split("-", 1)
                    a, b = int(a_s), int(b_s)
                else:
                    a = b = int(part)
                cited.setdefault(rel, []).append((a, b))
                if not (root / rel).is_file():
                    out.append(f"F4: line {lineno} cites missing file `{rel}`")
                    continue
                src = cache.setdefault(rel, read(root, rel).split("\n"))
                if a < 1 or b < a or b > len(src):
                    out.append(f"F4: line {lineno} cites `{Path(rel).name}:{a}-{b}` outside {len(src)} lines")
                elif not any(s.strip() for s in src[a - 1:b]):
                    out.append(f"F4: line {lineno} cites `{Path(rel).name}:{a}-{b}` on blank lines")
        if current is None:
            for bm in bare_re.finditer(line):
                out.append(
                    f"F4: line {lineno} has an orphan bare cite `{bm.group(0)}` with no file named on the line"
                )

    for (rel, a, b), needle in PINS.items():
        label = f"{Path(rel).name}:{a}" if a == b else f"{Path(rel).name}:{a}-{b}"
        spans = cited.get(rel, [])
        if not any(ca <= a and b <= cb for ca, cb in spans):
            out.append(f"F4: the page no longer cites pinned witness `{label}`")
            continue
        src = cache.setdefault(rel, read(root, rel).split("\n"))
        if b > len(src) or not re.search(needle, "\n".join(src[a - 1:b])):
            out.append(f"F4: pinned source `{label}` no longer carries `{needle}`")

    # ---- F5: hold the absences individually ----
    sender_src = clean_kotlin(read(root, KT_SENDER))
    if re.search(r"data\s+class\s+Refused\s*\(", sender_src):
        out.append("F5: `MlsOutgoingCommitResult.Refused` now carries a field; the one-word finding is stale")
    repo_src = clean_kotlin(read(root, KT_REPO))
    if not re.search(r"MlsOutgoingCommitResult\.Refused\s*->\s*\{?\s*fail\([^)]*MessageError\.EncryptionFailed", repo_src):
        out.append("F5: the repository no longer maps the bare `Refused` onto `MessageError.EncryptionFailed`")
    if not re.search(r"MessageError\.EncryptionFailed", clean_kotlin(read(root, KT_ERROR))) and not re.search(
        r"data object EncryptionFailed", clean_kotlin(read(root, KT_ERROR))
    ):
        out.append("F5: `MessageError.EncryptionFailed` no longer exists; the page's argument changed shape")

    # ---- F6 ----
    prose = "\n".join(
        line
        for line in lines
        if not line.startswith(("MEASURED:", "  ", "    ", "|", "#", "```", "**Acceptance:**", "**Demand:**"))
    )
    for sentence in re.split(r"(?<=[.!?])\s+", prose):
        compact = " ".join(sentence.split())
        for pattern, why in OVERREACH:
            hit = pattern.search(compact)
            if hit and not NEGATION.search(compact[: hit.start()][-140:]):
                out.append(f"F6: overreach ({why}) in: {compact[:110]!r}")

    # ---- F7 ----
    baseline = read(root, BASELINE)
    gate_row = next(
        (line for line in baseline.split("\n") if line.startswith(f"| `python3 {GATE}` |")), ""
    )
    if not gate_row:
        out.append(f"F7: {GATE} is not registered as an exit-0 entry point in {BASELINE}")
    elif f"**{BOX}" not in gate_row or f"`{DOC}`" not in gate_row:
        out.append(f"F7: {GATE}'s baseline row must name both `**{BOX}` and `{DOC}`")

    layer_sec = raw.partition("**Layer status.**")[2]
    if not layer_sec:
        out.append("F7: missing `**Layer status.**` section")
    else:
        for layer in ("gradle", "cargo", "unit-test", "device", "probe"):
            if not re.search(rf"^- `{layer}`:", layer_sec, re.M):
                out.append(f"F7: `**Layer status.**` carries no verdict for `{layer}`")

    return out


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--report", action="store_true")
    ap.add_argument("--root", default=str(ROOT))
    args = ap.parse_args(argv)
    root = Path(args.root).resolve()
    if args.report:
        print(f"{BOX} ({DOC}) — source-derived measurements:")
        for key, value in measured(root).items():
            print(f"  {key} = {value}")
    found = findings(root)
    if found:
        for item in found:
            print(f"FAIL: {item}", file=sys.stderr)
        print(f"{GATE}: {len(found)} finding(s)", file=sys.stderr)
        return 1
    values = measured(root)
    summary = ", ".join(f"{key}={value}" for key, value in values.items())
    print(f"PASS: {BOX} open-on-purpose invariants hold ({summary})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
