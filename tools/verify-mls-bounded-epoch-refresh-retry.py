#!/usr/bin/env python3
"""Static verifier for P04-023: the bounded retry that guards the wrong failure.

P04-023 asks for "bounded epoch refresh and commit retry only before a message has been durably
serialized", with the acceptance "refresh has a retry limit and revalidates membership/credentials".

The two halves of that acceptance are already true and the demand is still unimplemented, which is
what makes this box different from P04-021/022:

  * A bounded retry exists — `repeat(MAX_COMMIT_ATTEMPTS)` with `MAX_COMMIT_ATTEMPTS = 2` — and it
    sits in the correct window, after the durable write rather than around it.
  * The per-send revalidation exists: `ensureConversation` plus `validateCommittedLeafSet` for
    membership, and `CredentialChangeBlocked` for credentials.
  * But **0** epoch-refresh functions exist, the retry is triggered by a missing attachment rather
    than by an epoch, and a stale epoch refusal is terminal on the first detection.

So a reviewer checking only the acceptance would tick the box today. The gate exists to make that
impossible: it holds the three absences that separate the demand from the acceptance, and it fires
the moment any of them closes.

  * F1  the page names the box, says it is open on purpose, and quotes both halves verbatim.
  * F2  every figure in the page's `MEASURED:` block is re-derived from source.
  * F3  bidirectional: refuses a tick while the epoch half is absent; fires when it lands.
  * F4  every cited line resolves and every pinned witness still carries its needle.
  * F5  the three absences are held individually.
  * F6  overreach: the page may not claim an epoch refresh, nor call the box closed.
  * F7  registration: baseline row and `**Layer status.**` verdicts.

Run:  python3 tools/verify-mls-bounded-epoch-refresh-retry.py [--report]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

DOC = "docs/security/mls-bounded-epoch-refresh-retry.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
HANDOVER = "docs/qa/e2ee-series-agent-handover.md"
GATE = "tools/verify-mls-bounded-epoch-refresh-retry.py"
SUITE = "tools/test_verify_mls_bounded_epoch_refresh_retry.py"
BOX = "P04-023"

DEMAND_VERBATIM = (
    "Implement bounded epoch refresh and commit retry only before a message has been durably serialized."
)
ACCEPTANCE_VERBATIM = (
    "**Acceptance:** refresh has a retry limit and revalidates membership/credentials."
)

KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
KT_SENDER = f"{KDATA}/e2ee/MlsOutgoingMessageSender.kt"
KT_REPO = f"{KDATA}/message/OfflineFirstMessageRepository.kt"
KT_REJECTION = f"{KDATA}/e2ee/MlsRemoteRejection.kt"

KT_FILES = (KT_SENDER, KT_REPO, KT_REJECTION)

REFRESH_VERBS = ("refreshEpoch", "catchUpEpoch", "reloadEpoch", "syncEpoch", "advanceEpoch", "renewEpoch")

MEASURED_KEYS = (
    "epoch refresh functions in production Kotlin",
    "bounded commit-retry constants",
    "trigger predicates that keep the retry loop going",
    "durable writes that precede the retry loop",
    "send-time membership revalidations",
    "send-time credential revalidations",
    "epoch refusals that reach a retry",
    "remote retryability classifications in the rejection table",
)

PINS: dict[tuple[str, int, int], str] = {
    (KT_REPO, 1570, 1570): r"if \(!persistDurably\(store, clientId\)\)",
    (KT_REPO, 1582, 1582): r"repeat\(MAX_COMMIT_ATTEMPTS\) \{ attempt ->",
    (KT_REPO, 1606, 1606): r"!error\.isAttachmentMissing\(\)",
    (KT_REPO, 2463, 2463): r"private const val MAX_COMMIT_ATTEMPTS = 2",
    (KT_SENDER, 317, 317): r"lifecycle\.ensureConversation\(conversationId\)",
    (KT_SENDER, 352, 352): r"MlsOutgoingCommitResult\.CredentialChangeBlocked",
    (KT_SENDER, 475, 483): r"candidate\.epoch != conversation\.checkpoint\.epoch",
    (KT_SENDER, 486, 486): r"lifecycle\.validateCommittedLeafSet\(",
    (KT_REJECTION, 173, 173): r"CommitEpochConflict\(\"commit_mls_message\", \"EM020\"",
}

OPEN_SIBLINGS = ("P04-022", "P04-024", "P04-025")
CLOSED_SIBLINGS = ("P04-019",)

OVERREACH: tuple[tuple[re.Pattern[str], str], ...] = (
    (
        re.compile(
            r"\b(?:the|a)\s+(?:bounded\s+)?epoch\s+refresh\s+(?:is\s+now\s+|has\s+been\s+|is\s+)?"
            r"(?:implemented|wired|added)\b",
            re.I,
        ),
        "claims an epoch refresh exists while the tree has no such function",
    ),
    (
        re.compile(r"\bP04-023\s+(?:is|stands)\s+(?:now\s+)?(?:closed|complete|satisfied|done)\b", re.I),
        "claims the box is closed while the retry guards an attachment, not an epoch",
    ),
    (
        re.compile(r"\bstale[- ]epoch\s+refusals?\s+(?:is|are)\s+(?:retried|retryable\s+in\s+the\s+send\s+path)\b", re.I),
        "claims a stale-epoch refusal is retried, which the sender does not do",
    ),
)

NEGATION = re.compile(
    r"\b(?:no|not|never|neither|nor|none|nothing|zero|without|absent|missing|lacks?|omits?|"
    r"fails?|refuses?|blocks?|forbids?|until|before|contradicts?|corrects?|narrows?|rests?|depends?|"
    r"open|does\s+not|instead|cannot|would|is\s+terminal)\b",
    re.I,
)


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def clean_kotlin(src: str) -> str:
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    return re.sub(r"//[^\n]*", "", src)


def production_kotlin(root: Path) -> list[Path]:
    out = []
    for path in root.rglob("*.kt"):
        rel = path.as_posix()
        if "Test" in rel or "/build/" in rel:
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
    blobs = {
        path: clean_kotlin(path.read_text(encoding="utf-8", errors="replace"))
        for path in production_kotlin(root)
    }
    sender = blobs.get(root / KT_SENDER, "")
    repo = blobs.get(root / KT_REPO, "")
    rejection = blobs.get(root / KT_REJECTION, "")

    refresh_fns = 0
    for blob in blobs.values():
        for verb in REFRESH_VERBS:
            refresh_fns += len(re.findall(rf"\bfun\s+{verb}\b", blob))

    retry_consts = len(re.findall(r"const val MAX_COMMIT_ATTEMPTS\b", repo))
    triggers = len(re.findall(r"!error\.isAttachmentMissing\(\)", repo))
    durable_before = len(re.findall(r"repeat\(MAX_COMMIT_ATTEMPTS\)", repo)) and len(
        re.findall(r"if \(!persistDurably\(store, clientId\)\)", repo)
    )
    membership = len(re.findall(r"lifecycle\.validateCommittedLeafSet\(", sender))
    credentials = len(re.findall(r"MlsOutgoingCommitResult\.CredentialChangeBlocked", sender))

    # An epoch refusal that reaches a retry would be a `StaleEpoch` failure inside a retry loop.
    epoch_refusals_retried = 0
    for blob in blobs.values():
        for block in re.split(r"(?m)^\s*(?=repeat\()", blob):
            if "repeat(" in block and "StaleEpoch" in block:
                epoch_refusals_retried += 1

    retryable_entries = len(re.findall(r",\s*(?:true|false)\)", rejection))

    values = (
        refresh_fns,
        retry_consts,
        triggers,
        int(bool(durable_before)),
        membership,
        credentials,
        epoch_refusals_retried,
        retryable_entries,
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

    # ---- F3: bidirectional ----
    state = None
    if item_line:
        m_state = re.match(r"^- \[([ x~])\]", item_line)
        state = m_state.group(1) if m_state else None

    refresh_landed = got[MEASURED_KEYS[0]] > 0
    epoch_retried = got[MEASURED_KEYS[6]] > 0
    epoch_half_absent = not refresh_landed and not epoch_retried

    if state == "x":
        if epoch_half_absent:
            out.append(
                f"F3: {BOX} is ticked, but the tree has no epoch-refresh function and no retry that "
                "starts from an epoch refusal; only the attachment retry and the per-send revalidation exist"
            )
    elif state == "~":
        out.append(f"F3: {BOX} cannot be marked [~] N/A; the demand is unimplemented, not inapplicable")
    if epoch_half_absent:
        if not re.search(r"(?mi)^##\s*\d+\.\s.*clos", raw) or not re.search(r"(?m)^\d+\.\s", raw):
            out.append(f"F3: {BOX} is open for the measured reason but the page names no closing condition")
    else:
        out.append(
            "F3: an epoch-refresh function or an epoch-driven retry now exists; the page's central "
            "finding is stale and the box must be re-evaluated rather than left open"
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

    # ---- F5: the three absences held individually ----
    found_refresh = [
        verb
        for verb in REFRESH_VERBS
        for path in production_kotlin(root)
        if re.search(
            rf"\bfun\s+{verb}\b",
            clean_kotlin(path.read_text(encoding="utf-8", errors="replace")),
        )
    ]
    if found_refresh:
        out.append(
            f"F5: an epoch-refresh function now exists ({sorted(set(found_refresh))}); the page's "
            "'0 refresh functions' finding is stale"
        )
    repo_src = clean_kotlin(read(root, KT_REPO))
    if not re.search(r"!error\.isAttachmentMissing\(\)", repo_src):
        out.append("F5: the retry loop no longer keys on a missing attachment; the page's trigger claim changed")
    if not re.search(r"const val MAX_COMMIT_ATTEMPTS", repo_src):
        out.append("F5: MAX_COMMIT_ATTEMPTS is gone; the bounded-retry claim has no referent")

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
