#!/usr/bin/env python3
"""Static verifier for P04-017: voluntary leave and local state retirement.

P04-017 asks for "voluntary-leave transition with local state retirement", with the acceptance
"the leaving device cannot publish into later epochs and its local secrets are deleted".

Unlike P04-016, the *client* half of this box is real and the *cryptographic* half is what is
missing. This gate separates them:

  * local retirement is wired: `leaveGroup` calls the remote RPC and then `retireGroup`, which hands
    the conversation to `MlsGroupStateDeletionCoordinator` and clears the cached conversation,
    messages, outbox, drafts, reads and paging state in one write transaction. The coordinator
    writes a tombstone, deletes the native group state and checks the owner generation — so a stale
    callback cannot leave a newer installation's state half-deleted.
  * "cannot publish into later epochs" has no construction behind it. **0** production paths build a
    Leave proposal, so the device leaves the *conversation* but never leaves the *group*: its leaf
    stays in the roster and no epoch rotates away from it.
  * the retirement is also weaker than it reads. `groupStateDeletion` is a nullable constructor
    parameter that defaults to `null`, and `retireGroup` discards the `Boolean` that
    `deleteConversationGroup` returns. A retirement that fails, or a repository built without the
    coordinator, leaves the native group state in place with no caller able to tell.

The gate fails in both directions: a tick is refused while the Leave sites stay at zero, and the
page is refused the moment a Leave path, a required coordinator or a checked return lands.

Run:  python3 tools/verify-mls-voluntary-leave-and-local-retirement.py [--report]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

DOC = "docs/security/mls-voluntary-leave-and-local-retirement.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
HANDOVER = "docs/qa/e2ee-series-agent-handover.md"
GATE = "tools/verify-mls-voluntary-leave-and-local-retirement.py"
SUITE = "tools/test_verify_mls_voluntary_leave_and_local_retirement.py"
BOX = "P04-017"

DEMAND_VERBATIM = "Implement voluntary-leave transition with local state retirement."
ACCEPTANCE_VERBATIM = (
    "**Acceptance:** the leaving device cannot publish into later epochs and its local secrets are "
    "deleted."
)

NATIVE_DIR = "native/mls-core/src"
RS_LIFE = f"{NATIVE_DIR}/lifecycle.rs"
RS_RECEIVE = f"{NATIVE_DIR}/receive.rs"

KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
KT_REPO = f"{KDATA}/group/OfflineFirstGroupRepository.kt"
KT_DELETION = f"{KDATA}/e2ee/MlsGroupStateDeletion.kt"
KT_COORD = f"{KDATA}/e2ee/MlsDeviceLifecycleCoordinator.kt"

SQL_DIR = "supabase/migrations"
SQL_LEAVE = f"{SQL_DIR}/20261015120800_group_photos_and_membership_events.sql"
SQL_SEQ = f"{SQL_DIR}/20270118131700_mls_group_commit_sequence.sql"

SQL_FILES = (SQL_LEAVE, f"{SQL_DIR}/20261015120400_group_conversations.sql",
             f"{SQL_DIR}/20261015120600_restore_group_conversations.sql", SQL_SEQ)

MEASURED_KEYS = (
    "production native Leave proposals constructed",
    "client leave paths that retire local group state",
    "native group-state deletions reachable from the client",
    "nullable coordinator parameters defaulting to null",
    "Boolean retirement results discarded by the caller",
    "server leave RPCs that touch mls_devices or mls_conversation_groups",
    "cached stores cleared inside the retirement transaction",
    "past MLS epochs retained after a leave for delayed messages",
    "groups whose deletion tombstone a late callback still meets",
    "repair paths for a retirement that reports failure",
)

PINS: dict[tuple[str, int, int], str] = {
    (KT_REPO, 419, 424): r"override suspend fun leaveGroup",
    (KT_REPO, 466, 478): r"val retired = groupStateDeletion\?\.deleteConversationGroup\(conversationId\)",
    (KT_REPO, 480, 492): r"outbox\.deleteConversation\(conversationId\)",
    (KT_REPO, 88, 88): r"private val groupStateDeletion: MlsGroupStateDeletionCoordinator\? = null,",
    (KT_DELETION, 151, 151): r"conversationIdToGroupId\(conversationId\)\?\.let \{ deleteGroupState\(it\) \} \?: false",
    (KT_DELETION, 108, 148): r"tombstoneWritten && nativeDeleted && isCurrentOwner\(ownerSnapshot\)",
    (RS_RECEIVE, 270, 270): r"pub fn delete_group_state\(",
    (SQL_LEAVE, 482, 537): r"create or replace function public\.leave_group_conversation",
}

OPEN_SIBLINGS = ("P04-016", "P04-018", "P04-021", "P04-068")

OVERREACH: tuple[tuple[re.Pattern[str], str], ...] = (
    (
        re.compile(r"\b(?:P04-017\s+(?:is|stands)\s+(?:now\s+)?(?:closed|complete|implemented|satisfied|done))\b", re.I),
        "claims P04-017 is closed while no Leave proposal exists",
    ),
    (
        re.compile(r"\bthe\s+leaving\s+device\s+(?:leaves|is\s+removed\s+from)\s+the\s+(?:group|roster|epoch)", re.I),
        "credits a Leave that the codebase never constructs",
    ),
    (
        re.compile(r"\blocal\s+secrets\s+are\s+(?:always\s+|guaranteed\s+)?deleted", re.I),
        "claims an unconditional deletion that a nullable coordinator and a discarded Boolean deny",
    ),
    (
        re.compile(r"\bthe\s+server\s+(?:removes|retires|evicts)\s+(?:the\s+)?(?:leaving\s+)?(?:leaf|device)\s+from\s+the\s+(?:group|epoch)", re.I),
        "credits the server with an MLS transition it does not perform",
    ),
)

NEGATION = re.compile(
    r"\b(?:no|not|never|neither|nor|none|nothing|zero|0|without|absent|missing|lacks?|omits?|"
    r"fails?|refuses?|blocks?|forbids?|until|before|contradicts?|corrects?|narrows?|rests?|depends?|open)\b",
    re.I,
)


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def strip_rust(src: str) -> str:
    idx = src.find("#[cfg(test)]")
    return src[:idx] if idx >= 0 else src


def strip_sql_comments(src: str) -> str:
    return re.sub(r"--[^\n]*", "", src)


def clean_kotlin(src: str) -> str:
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    return re.sub(r"//[^\n]*", "", src)


def kotlin_body(src: str, needle: str) -> str:
    idx = src.find(needle)
    if idx < 0:
        return ""
    brace = src.find("{", idx)
    if brace < 0:
        return ""
    depth, pos = 1, brace + 1
    while pos < len(src) and depth > 0:
        if src[pos] == "{":
            depth += 1
        elif src[pos] == "}":
            depth -= 1
        pos += 1
    return src[brace:pos]


def sql_body(src: str, name: str) -> str:
    best = ""
    for m in re.finditer(rf"create (?:or replace )?function public\.{name}\s*\(", src):
        end = src.find("$$;", m.start())
        if end >= 0:
            best = src[m.start():end]
    return best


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
    life = strip_rust(read(root, RS_LIFE))
    repo = clean_kotlin(read(root, KT_REPO))
    deletion = clean_kotlin(read(root, KT_DELETION))

    # 1. Production Leave construction. A proposal type that is declared but never built counts 0.
    leave_sites = len(re.findall(r"propose_leave|\.leave_group\(|RemoveProposal::new", life))

    # 2. Client leave paths that retire state afterwards.
    leave_body = kotlin_body(repo, "override suspend fun leaveGroup(")
    retire_calls = len(re.findall(r"\bretireGroup\(", leave_body))

    # 3. Native group-state deletions the client can reach.
    native_delete = len(re.findall(r"\.deleteGroupState\(", clean_kotlin(read(root, KT_DELETION)) ))

    # 4. Nullable coordinator parameters that default to null.
    nullable_defaults = len(
        re.findall(r"MlsGroupStateDeletionCoordinator\?\s*=\s*null", repo)
    )

    # 5. Boolean retirement results discarded. The old pattern was `...\)\s*\n`, which matches whether the result
    # is bound or not - the call ends the line either way - so it counted 1 both before and after the fix. It was
    # measuring the call, not the discard. A discard is a call whose result nothing consumes: no `val x =`, no
    # comparison, no `check`/`require`, no log. Anything that reads the value counts as a reader.
    consumed = re.compile(r"(?:val\s+\w+\s*=|==\s*|!=\s*|check\(|require\(|log\.\w\()\s*$")
    discarded = 0
    for m in re.finditer(r"groupStateDeletion\?\.deleteConversationGroup\(conversationId\)", repo):
        before = repo[: m.start()].split("\n")[-1]
        if not consumed.search(before):
            discarded += 1

    # 6. Server leave RPCs reaching an MLS table.
    mls_leave = 0
    for rel in SQL_FILES:
        body = sql_body(strip_sql_comments(read(root, rel)), "leave_group_conversation")
        if body and re.search(r"mls_devices|mls_conversation_groups", body):
            mls_leave += 1

    # 7. Cached stores cleared in the retirement transaction.
    cache_body = kotlin_body(repo, "private suspend fun clearGroupCache(")
    stores = len(re.findall(r"\b(?:conversations|messages|outbox|drafts|pendingReads|pagingStates)\.delete", cache_body))

    # 8. Past-epoch retention is still the group's after a leave.
    policy = strip_rust(read(root, "native/mls-core/src/operational_policy.rs"))
    m_epochs = re.search(r"const MAX_PAST_EPOCHS: usize = (\d+)", policy)
    max_epochs = int(m_epochs.group(1)) if m_epochs else -1

    # 9. Tombstone guards a late callback meets.
    tombstones = len(re.findall(r"isConversationDeleted\(", repo)) + len(
        re.findall(r"conversationIdToGroupId\(", deletion)
    )

    # 10. Repair paths for a retirement that reports failure. A log line is not a
    # repair: it records the failure and lets the cache be cleared anyway, so the
    # group still looks retired while its keys may still be on disk. Count only
    # blocks that do something other than log after `retired == false`.
    repair = 0
    retire_body = kotlin_body(repo, "private suspend fun retireGroup(")
    m_retire = re.search(r"if \(retired == false\) \{(.*?)\n\s{8}\}", retire_body, re.S)
    if m_retire:
        for line in m_retire.group(1).splitlines():
            stripped = line.strip()
            if not stripped or stripped.startswith("//"):
                continue
            if re.match(r"log\.[a-z]", stripped):
                continue
            repair += 1

    values = (
        leave_sites,
        retire_calls,
        native_delete,
        nullable_defaults,
        discarded,
        mls_leave,
        stores,
        max_epochs,
        tombstones,
        repair,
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

    # ---- F3: bidirectional over the publish half and the two retirement weaknesses ----
    state = None
    if item_line:
        m_state = re.match(r"^- \[([ x~])\]", item_line)
        state = m_state.group(1) if m_state else None
    publish_zero = got[MEASURED_KEYS[0]] == 0
    weak_retirement = got[MEASURED_KEYS[3]] >= 1 or got[MEASURED_KEYS[4]] >= 1
    holds = (
        got[MEASURED_KEYS[1]] >= 1
        and got[MEASURED_KEYS[2]] >= 1
        and got[MEASURED_KEYS[6]] == 6
        and got[MEASURED_KEYS[7]] >= 1
        and got[MEASURED_KEYS[8]] >= 1
    )
    page_open = "left OPEN on purpose" in raw
    if not holds:
        out.append(
            "F3: a P04-017 holding guard moved (retirement call, native deletion, cached stores, "
            "past-epoch cap, or tombstone)"
        )
    if state == "x" and (publish_zero or weak_retirement or not holds):
        out.append(
            f"F3: {BOX} is ticked [x] while closing preconditions remain unmet "
            f"(leave sites={got[MEASURED_KEYS[0]]}, nullable defaults={got[MEASURED_KEYS[3]]}, "
            f"discarded results={got[MEASURED_KEYS[4]]})"
        )
    elif state == "~":
        out.append(f"F3: {BOX} cannot be marked [~] N/A")
    elif not publish_zero and not weak_retirement and holds and (state != "x" or page_open):
        out.append("F3: every P04-017 closing precondition now measures present; update the page and tick together")
    elif (publish_zero or weak_retirement) and not page_open:
        out.append(f"F3: {DOC} dropped 'left OPEN on purpose' while a closing zero or weakness stands")

    if item_idx >= 0:
        if item_idx + 1 >= len(rm_lines) or not rm_lines[item_idx + 1].startswith("  * **MEASURED "):
            out.append(f"F3: missing MEASURED sub-bullet directly beneath {BOX}")
        else:
            note = rm_lines[item_idx + 1]
            for required in (DOC, GATE, "mutation cases"):
                if required not in note:
                    out.append(f"F3: {BOX} MEASURED sub-bullet is missing `{required}`")
            if state == " " and "left OPEN on purpose" not in note:
                out.append(f"F3: [ ] {BOX} note must say 'left OPEN on purpose'")
            anchor = f"Evidence page `{DOC}`"
            if roadmap.count(anchor) != 1:
                out.append(
                    f"F3: `{ROADMAP}` carries {roadmap.count(anchor)} `{anchor}` anchors; the note "
                    "must be the only one a mutation can edit"
                )

    for sibling in OPEN_SIBLINGS:
        m_sib = re.search(rf"(?m)^- \[([ x~])\] \*\*{re.escape(sibling)}\b", roadmap)
        if not m_sib:
            out.append(f"F3: companion box {sibling} missing from {ROADMAP}")
        elif m_sib.group(1) != " ":
            out.append(f"F3: companion box {sibling} is now [{m_sib.group(1)}]; re-evaluate {DOC}")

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
    for rel in (
        ROADMAP, HANDOFF, HANDOVER, GATE, BASELINE, RS_LIFE, RS_RECEIVE,
        KT_REPO, KT_DELETION, KT_COORD,
    ) + SQL_FILES:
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

    # ---- F5: both halves must stay as described ----
    life = strip_rust(read(root, RS_LIFE))
    if re.search(r"propose_leave|\.leave_group\(|RemoveProposal::new", life):
        out.append(
            "F5: a production Leave path now exists in native; the publish half has closed and §2 "
            "has to be rewritten"
        )
    repo = clean_kotlin(read(root, KT_REPO))
    leave_body = kotlin_body(repo, "override suspend fun leaveGroup(")
    if "retireGroup(" not in leave_body:
        out.append("F5: `leaveGroup` no longer retires local group state")
    if not re.search(r"groupStateDeletion\?\.deleteConversationGroup\(conversationId\)", repo):
        out.append("F5: the retirement call changed shape; §3's weakness analysis has to follow it")

    # ---- F6 ----
    prose = "\n".join(
        line for line in lines
        if not line.startswith(("MEASURED:", "  ", "|", "#", "**Acceptance:**", "**Demand:**"))
    )
    for sentence in re.split(r"(?<=[.!?])\s+", prose):
        compact = " ".join(sentence.split())
        for pattern, why in OVERREACH:
            hit = pattern.search(compact)
            if hit and not NEGATION.search(compact[: hit.start()][-120:]):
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
    print(f"PASS: {BOX} open-on-purpose invariants hold ({', '.join(f'{k}={v}' for k, v in got.items())})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
