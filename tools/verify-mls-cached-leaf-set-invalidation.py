#!/usr/bin/env python3
"""Static verifier for P04-019: cached leaf sets and the epoch they must follow.

P04-019 asks to "invalidate cached leaf sets on membership/credential changes", with the acceptance
"subsequent sends use the newly committed epoch rather than a stale snapshot".

The tree satisfies this in a way the demand does not literally describe, and the difference is the
whole finding: **there is no cache to invalidate**. Every send resolves the checkpoint from native
state and the directory again, so a stale snapshot cannot survive between sends — it has no place to
live. The acceptance is met by construction rather than by an invalidation hook.

That makes this the second box in the series the gate can *close*, and closing it is safe only
because the evidence is a set of structural absences plus the four guards that replace them:

  * **0** cached leaf-set or checkpoint fields, and **0** invalidation verbs, across the sender, the
    coordinator and the checkpoint type.
  * **1** per-send resolution at the sender, backed by **1** post-preparation revalidation, **1**
    epoch-equality guard, and **1** native-epoch binding on the decoded projection.
  * the checkpoint carries the epoch it was authorized for, and `sameMembership` / `matchesNative`
    compare epoch *and* leaves rather than leaves alone.

The gate fails in both directions: a tick is refused while any of those guards is missing, and the
tick is refused again the moment a cache field or an invalidation verb appears — because then the
page's central sentence ("there is no cache") would be false and the reasoning would have to be
rewritten rather than edited.

Run:  python3 tools/verify-mls-cached-leaf-set-invalidation.py [--report]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

DOC = "docs/security/mls-cached-leaf-set-invalidation.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
HANDOVER = "docs/qa/e2ee-series-agent-handover.md"
GATE = "tools/verify-mls-cached-leaf-set-invalidation.py"
SUITE = "tools/test_verify_mls_cached_leaf_set_invalidation.py"
BOX = "P04-019"

DEMAND_VERBATIM = "Invalidate cached leaf sets on membership/credential changes."
ACCEPTANCE_VERBATIM = (
    "**Acceptance:** subsequent sends use the newly committed epoch rather than a stale snapshot."
)

NATIVE_DIR = "native/mls-core/src"
RS_LIFE = f"{NATIVE_DIR}/lifecycle.rs"

KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
KT_SENDER = f"{KDATA}/e2ee/MlsOutgoingMessageSender.kt"
KT_COORD = f"{KDATA}/e2ee/MlsDeviceLifecycleCoordinator.kt"
KT_LEAF = f"{KDATA}/e2ee/MlsCommittedLeafSet.kt"

KT_FILES = (KT_SENDER, KT_COORD, KT_LEAF)

MEASURED_KEYS = (
    "cached leaf-set or checkpoint fields across the outgoing path",
    "invalidation verbs naming a leaf set or checkpoint",
    "per-send checkpoint resolutions at the sender",
    "post-preparation checkpoint revalidations",
    "epoch-equality guards between candidate and checkpoint",
    "native-epoch bindings on the decoded leaf projection",
    "checkpoint helpers that compare the epoch, not only the leaves",
    "credential-review carriers on the checkpoint",
)

PINS: dict[tuple[str, int, int], str] = {
    (KT_SENDER, 397, 397): r"lifecycle\.ensureConversation\(conversationId\)",
    (KT_SENDER, 555, 555): r"candidate\.epoch != conversation\.checkpoint\.epoch",
    (KT_SENDER, 566, 566): r"lifecycle\.validateCommittedLeafSet\(",
    (KT_SENDER, 585, 585): r"committed leaf checkpoint changed before atomic write",
    (KT_COORD, 532, 532): r"takeIf \{ it\.epoch == nativeLifecycle\.epoch \}",
    (KT_COORD, 552, 552): r"resolveCommittedLeafSet\(",
    (KT_LEAF, 35, 39): r"internal class MlsCommittedLeafSetCheckpoint",
    (KT_LEAF, 45, 49): r"epoch == other\.epoch && leaves == other\.leaves",
    (KT_LEAF, 48, 49): r"epoch == native\.epoch && leaves == native\.leaves",
    (KT_LEAF, 113, 116): r"directoryLeafSet\(directory, native\.epoch, credentialReviewDeviceIds\)",
}

# Boxes whose open state this page cites as context, not as a dependency to be discharged here.
OPEN_SIBLINGS = ("P04-013", "P04-018", "P04-021", "P04-027")

OVERREACH: tuple[tuple[re.Pattern[str], str], ...] = (
    (
        re.compile(r"\b(?:P04-019\s+(?:is|stands)\s+(?:now\s+)?(?:left\s+open|open|unmet|blocked))\b", re.I),
        "claims the box is open while its acceptance is met by construction",
    ),
    (
        re.compile(r"\b(?:the|a)\s+leaf[- ]set\s+cache\s+is\s+(?:invalidated|cleared|refreshed)\b", re.I),
        "describes an invalidation the tree performs; no cache exists to invalidate",
    ),
    (
        re.compile(r"\bsends?\s+(?:are\s+|is\s+)?authori[sz]ed\s+(?:by|against)\s+a\s+cached\b", re.I),
        "claims a cached snapshot authorizes sends, which the per-send resolution denies",
    ),
)

NEGATION = re.compile(
    r"\b(?:no|not|never|neither|nor|none|nothing|zero|0|without|absent|missing|lacks?|omits?|"
    r"fails?|refuses?|blocks?|forbids?|until|before|contradicts?|corrects?|narrows?|rests?|depends?|"
    r"open|does\s+not|instead)\b",
    re.I,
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
    coord = clean_kotlin(read(root, KT_COORD))
    leaf = clean_kotlin(read(root, KT_LEAF))
    combined = "\n".join(clean_kotlin(read(root, rel)) for rel in KT_FILES)

    # 1/2. The two absences the page's argument rests on.
    cache_fields = len(
        re.findall(r"\b(?:leafSetCache|checkpointCache|leafCache|cachedLeafSet|cachedCheckpoint)\b", combined)
    )
    invalidation_verbs = len(
        re.findall(r"\b(?:invalidateLeaf|invalidateCheckpoint|clearLeafSet|dropLeafSet)", combined)
    )

    # 3. Per-send resolution and the revalidation that follows preparation.
    per_send = len(re.findall(r"lifecycle\.ensureConversation\(", sender))
    revalidations = len(re.findall(r"lifecycle\.validateCommittedLeafSet\(", sender))

    # 4. The epoch guards.
    epoch_guard = len(re.findall(r"candidate\.epoch != conversation\.checkpoint\.epoch", sender))
    native_binding = len(re.findall(r"takeIf \{ it\.epoch == nativeLifecycle\.epoch \}", coord))

    # 5. Epoch-sensitive equality helpers on the checkpoint type.
    epoch_helpers = len(re.findall(r"epoch == (?:other|native)\.epoch && leaves ==", leaf))

    # 6. The credential-review carrier.
    review_carriers = len(re.findall(r"credentialReviewDeviceIds", leaf))

    values = (
        cache_fields,
        invalidation_verbs,
        per_send,
        revalidations,
        epoch_guard,
        native_binding,
        epoch_helpers,
        review_carriers,
    )
    return dict(zip(MEASURED_KEYS, values))


def findings(root: Path) -> list[str]:
    out: list[str] = []
    if not (root / DOC).is_file():
        return [f"F1: missing security page {DOC}"]
    raw = read(root, DOC)
    lines = raw.split("\n")
    flat = " ".join(raw.split())

    # ---- F1 ----
    box_line = next((line for line in lines if line.startswith("**Box:**")), "")
    if BOX not in box_line:
        out.append(f"F1: `**Box:**` line does not name {BOX}")
    if re.search(r"\bTODO\b|\bTBD\b|\bplaceholder\b", raw):
        out.append("F1: the page still carries a TODO/TBD/placeholder")
    if len(re.findall(r"^## \d", raw, re.M)) < 5:
        out.append("F1: the page needs at least five numbered sections")
    for idx, line in enumerate(lines, 1):
        if line.lstrip().startswith(("|", "MEASURED:")) or line.startswith("  "):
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
        demand = re.sub(rf"^\s*-\s*\[[ xX]\]\s*\*\*{BOX}[^*]*\*\*\s*", "", demand)
        nostar = flat.replace("*", "")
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

    # ---- F3: bidirectional. Both a tick and the page are refused when the guards move. ----
    state = None
    if item_line:
        m_state = re.match(r"^- \[([ x~])\]", item_line)
        state = m_state.group(1) if m_state else None
    guards_intact = (
        got[MEASURED_KEYS[2]] >= 1
        and got[MEASURED_KEYS[3]] >= 1
        and got[MEASURED_KEYS[4]] >= 1
        and got[MEASURED_KEYS[5]] >= 1
        and got[MEASURED_KEYS[6]] >= 2
        and got[MEASURED_KEYS[7]] >= 1
    )
    cache_appeared = got[MEASURED_KEYS[0]] > 0 or got[MEASURED_KEYS[1]] > 0
    page_closed = "closed by measurement" in raw

    if not guards_intact:
        out.append(
            "F3: a P04-019 holding guard moved (per-send resolution, revalidation, epoch equality, "
            "native-epoch binding, or an epoch-comparing helper)"
        )
    if state == "~":
        out.append(f"F3: {BOX} cannot be marked [~] N/A")
    elif cache_appeared:
        out.append(
            f"F3: a leaf-set cache or an invalidation verb now exists "
            f"(fields={got[MEASURED_KEYS[0]]}, verbs={got[MEASURED_KEYS[1]]}); §2's 'there is no "
            "cache' must be rewritten and the box re-evaluated"
        )
    elif state != "x" and guards_intact and not cache_appeared:
        out.append(f"F3: every P04-019 closing condition holds but {BOX} is not ticked")
    elif state == "x" and not page_closed:
        out.append(f"F3: {BOX} is ticked but {DOC} does not say 'closed by measurement'")

    if item_idx >= 0:
        if item_idx + 1 >= len(rm_lines) or not rm_lines[item_idx + 1].startswith("  * **MEASURED "):
            out.append(f"F3: missing MEASURED sub-bullet directly beneath {BOX}")
        else:
            note = rm_lines[item_idx + 1]
            for required in (DOC, GATE, "mutation cases"):
                if required not in note:
                    out.append(f"F3: {BOX} MEASURED sub-bullet is missing `{required}`")
            anchor = f"Evidence page `{DOC}`"
            if roadmap.count(anchor) != 1:
                out.append(
                    f"F3: `{ROADMAP}` carries {roadmap.count(anchor)} `{anchor}` anchors; the note "
                    "must be the only one a mutation can edit"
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
    for rel in (ROADMAP, HANDOFF, HANDOVER, GATE, BASELINE, RS_LIFE) + KT_FILES:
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

    # ---- F5: the absence must stay an absence, and the guards must stay guards ----
    combined = "\n".join(clean_kotlin(read(root, rel)) for rel in KT_FILES)
    if re.search(r"\b(?:leafSetCache|checkpointCache|leafCache|cachedLeafSet|cachedCheckpoint)\b", combined):
        out.append("F5: a cached leaf-set field now exists; the page's central sentence is stale")
    if re.search(r"\b(?:invalidateLeaf|invalidateCheckpoint|clearLeafSet|dropLeafSet)", combined):
        out.append("F5: an invalidation verb now exists; the 'no cache' argument has to be rewritten")
    if not re.search(r"candidate\.epoch != conversation\.checkpoint\.epoch", clean_kotlin(read(root, KT_SENDER))):
        out.append("F5: the sender no longer compares the candidate epoch with the checkpoint epoch")

    # ---- F6 ----
    prose = "\n".join(
        line for line in lines
        if not line.startswith(("MEASURED:", "  ", "|", "#", "**Acceptance:**", "**Demand:**"))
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
    got = measured(root)
    print(f"PASS: {BOX} closed by measurement ({', '.join(f'{k}={v}' for k, v in got.items())})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
