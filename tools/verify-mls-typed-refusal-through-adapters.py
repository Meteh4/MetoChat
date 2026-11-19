#!/usr/bin/env python3
"""Static verifier for P04-021: typed refusals at a boundary that does not carry them.

P04-021 asks to "Preserve WrongEpoch, NotMember, CredentialUntrusted, CommitConflict,
ForkSuspected, and permanent-invalid results through the group adapter", with the acceptance "no
typed refusal is collapsed to null at the message boundary".

The acceptance holds, and it holds vacuously: the message boundary returns a non-null `Message`, so
nothing typed crosses it to be collapsed. The demand fails, and it fails for a different reason —
five of the six classes it names have no Kotlin type anywhere in production, and the two that exist
live in vocabularies with no production caller. A gate that ticked this box would be certifying the
absence it is supposed to measure.

So this gate guards an OPEN box, in the P04-013/P04-016/P04-017/P04-018 family. It has to fire in
the other direction too: the moment a real refusal type reaches a real adapter, the page's central
finding changes and the box has to be re-evaluated rather than quietly left open.

  * F1  the page names the box and quotes both halves of the roadmap item verbatim.
  * F2  every figure in the page's `MEASURED:` block is re-derived from source.
  * F3  bidirectional: refuses a tick while the five absences stand, and refuses the page the
        moment those absences close.
  * F4  every cited line resolves, and every pinned witness still carries its needle.
  * F5  the three absences the argument rests on are held individually.
  * F6  overreach: the page may not claim the refusals *are* preserved, and may not call the box
        closed.
  * F7  registration: baseline row, `**Layer status.**` verdicts, and the next-box pin in the
        handover.

Run:  python3 tools/verify-mls-typed-refusal-through-adapters.py [--report]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

DOC = "docs/security/mls-typed-refusal-through-adapters.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
HANDOVER = "docs/qa/e2ee-series-agent-handover.md"
GATE = "tools/verify-mls-typed-refusal-through-adapters.py"
SUITE = "tools/test_verify_mls_typed_refusal_through_adapters.py"
BOX = "P04-021"

DEMAND_VERBATIM = (
    "Preserve WrongEpoch, NotMember, CredentialUntrusted, CommitConflict, ForkSuspected, and "
    "permanent-invalid results through the group adapter."
)
ACCEPTANCE_VERBATIM = "**Acceptance:** no typed refusal is collapsed to null at the message boundary."

SIX_NAMES = (
    "WrongEpoch",
    "NotMember",
    "CredentialUntrusted",
    "CommitConflict",
    "ForkSuspected",
    "AlreadyCommitted",
)

KC_CRYPTO = "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto"
KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"

KT_ADAPTER = f"{KC_CRYPTO}/MlsConversationAdapter.kt"
KT_SERIALIZED = f"{KC_CRYPTO}/SerializedMlsConversationAdapter.kt"
KT_ENVELOPE = f"{KC_CRYPTO}/MlsTransportEnvelope.kt"
KT_PROCESSOR = f"{KDATA}/message/MlsIncomingMessageProcessor.kt"
KT_ATOMIC = f"{KDATA}/e2ee/MlsAtomicCommit.kt"
KT_DIAG = f"{KDATA}/e2ee/MlsFailureDiagnostics.kt"
KT_LEAF_STORE = f"{KDATA}/e2ee/MlsLeafProcessingStore.kt"

KT_FILES = (KT_ADAPTER, KT_SERIALIZED, KT_PROCESSOR, KT_ATOMIC, KT_DIAG, KT_LEAF_STORE)

MEASURED_KEYS = (
    "production Kotlin occurrences of the six demand classes",
    "distinct definitions among them",
    "adapter contract error members",
    "production implementations of the adapter interface",
    "MlsResult mentions in core/data production",
    "MlsAdapterError mentions outside its declaration file",
    "MlsLeafRefusalReason values",
    "message-boundary arms that fold a refusal into keepSealed",
    "message-boundary arms that swallow an exception",
)

PINS: dict[tuple[str, int, int], str] = {
    (KT_PROCESSOR, 42, 44): r"suspend fun process\(row: MessageDto, existing: Message\?\): Message",
    (KT_PROCESSOR, 40, 40): r"never retried through the legacy application-ciphertext opener",
    (KT_LEAF_STORE, 47, 48): r"internal enum class MlsLeafRefusalReason \{\s*\n\s*/\*\*",
    (KT_ATOMIC, 37, 44): r"internal sealed interface MlsAtomicCommitRefusal\s*\{\s*\n\s*data object InvalidInput",
    (KT_ATOMIC, 59, 65): r"internal sealed interface MlsIncomingReceiveResult",
    (KT_ADAPTER, 212, 234): r"public sealed interface MlsAdapterError",
    (KT_DIAG, 18, 66): r"internal enum class MlsFailureCode",
}

# Boxes this page names as context. Each must still be open, or the page is describing the tree wrong.
OPEN_SIBLINGS = ("P04-013", "P04-018", "P04-019", "P04-027")

OVERREACH: tuple[tuple[re.Pattern[str], str], ...] = (
    (
        re.compile(
            r"\b(?:the\s+six|all\s+six)\s+(?:named\s+)?refusals?\s+(?:are|is)\s+(?:now\s+)?preserved\b",
            re.I,
        ),
        "claims the six refusals are preserved while five have no type",
    ),
    (
        re.compile(r"\bP04-021\s+(?:is|stands)\s+(?:now\s+)?(?:closed|complete|satisfied|done)\b", re.I),
        "claims the box is closed while its demand is unimplemented",
    ),
    (
        re.compile(
            r"\b(?:the\s+)?group\s+adapter\s+(?:preserves|carries|propagates)\s+(?:the\s+|all\s+)?refusals?\b",
            re.I,
        ),
        "credits the adapter with a preservation the tree does not perform",
    ),
)

NEGATION = re.compile(
    r"\b(?:no|not|never|neither|nor|none|nothing|zero|without|absent|missing|lacks?|omits?|"
    r"fails?|refuses?|blocks?|forbids?|until|before|contradicts?|corrects?|narrows?|rests?|depends?|"
    r"open|does\s+not|instead|cannot|would)\b",
    re.I,
)


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def clean_kotlin(src: str) -> str:
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    return re.sub(r"//[^\n]*", "", src)


def production_kotlin_files(root: Path) -> list[Path]:
    """Every checked-in Kotlin file that is not a test source set."""
    out: list[Path] = []
    for path in root.rglob("*.kt"):
        parts = set(path.parts)
        if any("Test" in part for part in parts):
            continue
        if "/commonTest/" in path.as_posix() or "/jvmTest/" in path.as_posix():
            continue
        out.append(path)
    return out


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
    files = production_kotlin_files(root)
    blobs = {path: clean_kotlin(path.read_text(encoding="utf-8", errors="replace")) for path in files}

    # 1/2. The six demand classes, as occurrences and as distinct definitions.
    occurrences = 0
    definitions = 0
    for name in SIX_NAMES:
        pattern = re.compile(rf"\b{name}\b")
        for blob in blobs.values():
            hits = len(pattern.findall(blob))
            occurrences += hits
            if hits and re.search(rf"\b(?:object|class|enum\s+class|data\s+object)\s+{name}\b", blob):
                definitions += 1

    # 3. The adapter contract's own vocabulary size.
    adapter = blobs.get(root / KT_ADAPTER, "")
    adapter_members = len(re.findall(r"data object \w+ : MlsAdapterError", adapter))

    # 4. How many production classes implement the interface (excluding the decorator's delegate field).
    implementers = 0
    for path, blob in blobs.items():
        if path.name == Path(KT_SERIALIZED).name:
            implementers += len(re.findall(r"\)\s*:\s*MlsConversationAdapter\s*\{", blob))
            continue
        implementers += len(re.findall(r"\bclass\s+\w+[^\n{]*:\s*MlsConversationAdapter\s*\{", blob))

    # 5/6. Whether the adapter result type is used at all in the data layer.
    data_layer = "\n".join(
        blob for path, blob in blobs.items() if "/core/data/src/commonMain/" in path.as_posix()
    )
    mls_result_uses = len(re.findall(r"\bMlsResult\b", data_layer))
    adapter_error_outside = sum(
        len(re.findall(r"\bMlsAdapterError\b", blob))
        for path, blob in blobs.items()
        if path.name != Path(KT_ADAPTER).name
    )

    # 7. The leaf refusal vocabulary.
    leaf_store = blobs.get(root / KT_LEAF_STORE, "")
    leaf_block = leaf_store.partition("internal enum class MlsLeafRefusalReason")[2].partition("}")[0]
    leaf_values = len(re.findall(r"(?m)^\s*[A-Z][A-Za-z]+\s*[,;]", leaf_block))

    # 8/9. What the message boundary does with a refusal.
    processor = blobs.get(root / KT_PROCESSOR, "")
    fold_arms = len(re.findall(r"keepSealed\(base, existing\)", processor))
    swallow_arms = len(re.findall(r"catch \(_\s*:\s*Exception\)", processor))

    values = (
        occurrences,
        definitions,
        adapter_members,
        implementers,
        mls_result_uses,
        adapter_error_outside,
        leaf_values,
        fold_arms,
        swallow_arms,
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
    if BOX not in box_line:
        out.append(f"F1: `**Box:**` line does not name {BOX}")
    if "left OPEN on purpose" not in flat:
        out.append(f"F1: {DOC} must say the box is 'left OPEN on purpose'")
    if re.search(r"\bTODO\b|\bTBD\b|\bplaceholder\b", raw):
        out.append("F1: the page still carries a TODO/TBD/placeholder")
    if len(re.findall(r"^## \d", raw, re.M)) < 5:
        out.append("F1: the page needs at least five numbered sections")
    for idx, line in enumerate(lines, 1):
        if (
            line.lstrip().startswith(("|", "MEASURED:"))
            or line.startswith(("  ", "    "))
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

    # ---- F3: bidirectional. The box is open now; it becomes tickable only if the absences close. ----
    state = None
    if item_line:
        m_state = re.match(r"^- \[([ x~])\]", item_line)
        state = m_state.group(1) if m_state else None

    five_absent = got[MEASURED_KEYS[1]] <= 2 and got[MEASURED_KEYS[4]] == 0
    boundary_typed = got[MEASURED_KEYS[8]] == 0
    adapter_wired = got[MEASURED_KEYS[3]] >= 2 and got[MEASURED_KEYS[5]] > 0

    if state == "x":
        out.append(
            f"F3: {BOX} is ticked, but five of the six demanded refusals have no production type and "
            "the adapter has no production caller; untick it or land the types first"
        )
    elif state == "~":
        out.append(f"F3: {BOX} cannot be marked [~] N/A; the demand is unimplemented, not inapplicable")
    if five_absent and not boundary_typed and not adapter_wired:
        if "closing would require" not in raw.lower():
            out.append(f"F3: {BOX} is open for the measured reason but the page names no closing condition")
    else:
        out.append(
            "F3: a demanded refusal type or a wired adapter now exists; the page's central finding is "
            "stale and the box must be re-evaluated rather than left open"
        )

    if item_idx >= 0:
        if item_idx + 1 >= len(rm_lines) or not rm_lines[item_idx + 1].startswith("  * **MEASURED "):
            out.append(f"F3: missing MEASURED sub-bullet directly beneath {BOX}")
        else:
            note = rm_lines[item_idx + 1]
            for required in (DOC, GATE, "mutation cases", "left OPEN on purpose"):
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
        else:
            expected = "x" if sibling == "P04-019" else " "
            if m_sib.group(1) != expected:
                out.append(
                    f"F3: companion box {sibling} is now [{m_sib.group(1)}]; re-evaluate {DOC}"
                )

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

    # ---- F5: hold the three absences individually ----
    names_with_type = []
    for name in SIX_NAMES:
        for path in production_kotlin_files(root):
            blob = clean_kotlin(path.read_text(encoding="utf-8", errors="replace"))
            if re.search(
                rf"\b(?:object|class|enum\s+class|data\s+object|data\s+class)\s+{name}\b",
                blob,
            ) or re.search(rf"(?m)^\s*{name}\s*[,;]\s*$", blob):
                names_with_type.append(name)
                break
    if len(names_with_type) > 2:
        out.append(
            f"F5: {len(names_with_type)} of the six demanded refusals now have production types "
            f"({sorted(set(names_with_type))}); the page's 'five do not exist' no longer holds"
        )
    processor_src = clean_kotlin(read(root, KT_PROCESSOR))
    boundary = re.search(
        r"suspend fun process\(\s*row:\s*MessageDto,\s*existing:\s*Message\?\s*\)\s*:\s*([A-Za-z_][\w.]*\??)",
        processor_src,
    )
    if boundary is None:
        out.append("F5: the message boundary no longer declares the expected process(row, existing) signature")
    elif boundary.group(1) != "Message":  # trailing `?` is captured, so a nullable return is caught
        out.append(
            f"F5: the message boundary returns `{boundary.group(1)}` instead of a non-null `Message`; "
            "the vacuum claim is void"
        )
    adapter_src = clean_kotlin(read(root, KT_ADAPTER))
    if not re.search(r"data object \w+ : MlsAdapterError", adapter_src):
        out.append("F5: the adapter contract no longer declares its typed error objects")

    # ---- F6 ----
    prose = "\n".join(
        line
        for line in lines
        if not line.startswith(("MEASURED:", "  ", "    ", "|", "#", "**Acceptance:**", "**Demand:**"))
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
