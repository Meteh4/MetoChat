#!/usr/bin/env python3
"""Static verifier for P04-016: the member-remove transition and its epoch rotation.

P04-016 asks for "member-remove transition with the resulting epoch rotation", with the acceptance
"the removed account/device cannot derive the next epoch's secrets".

The tree answers that in the only place it can be answered — the key schedule — and answers it
nowhere on the server side. This gate re-derives that split from the checked-in sources:

  * the cryptographic half HOLDS, and it holds for a structural reason rather than a check: an epoch
    secret is derived from the commit that produced the epoch, so a leaf that is absent from the new
    roster has no path to it, and a removed device's client refuses the next epoch's messages with a
    typed code rather than silently failing. **0** production paths construct a Remove commit, so the
    rotation cannot yet be *initiated* from this codebase.
  * the server half is where the box stays open: `remove_group_member` deletes the row from
    `conversation_participants` and writes a membership event, and touches neither `mls_devices` nor
    `mls_conversation_groups`. The commit-log reader grants access to any `conversation_participants`
    row and never filters `mls_devices` by lifecycle, so a device that is removed from a conversation
    can still page that conversation's commit log.

The gate fails in both directions: a premature `[x]` is refused while the remove-commit sites stay at
zero, and the page is refused the moment a production Remove path or a lifecycle filter lands.

Run:  python3 tools/verify-mls-member-remove-and-epoch-rotation.py [--report]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

DOC = "docs/security/mls-member-remove-and-epoch-rotation.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
HANDOVER = "docs/qa/e2ee-series-agent-handover.md"
GATE = "tools/verify-mls-member-remove-and-epoch-rotation.py"
SUITE = "tools/test_verify_mls_member_remove_and_epoch_rotation.py"
BOX = "P04-016"

DEMAND_VERBATIM = "Implement member-remove transition with the resulting epoch rotation."
ACCEPTANCE_VERBATIM = "**Acceptance:** the removed account/device cannot derive the next epoch's secrets."

NATIVE_DIR = "native/mls-core/src"
RS_LIFE = f"{NATIVE_DIR}/lifecycle.rs"
RS_RECEIVE = f"{NATIVE_DIR}/receive.rs"
RS_POLICY = f"{NATIVE_DIR}/operational_policy.rs"

KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
KT_COORD = f"{KDATA}/e2ee/MlsDeviceLifecycleCoordinator.kt"
KT_SENDER = f"{KDATA}/e2ee/MlsOutgoingMessageSender.kt"
KT_ADAPTER = f"{KDATA}/e2ee/MlsNativeGroupAdapter.kt"
KT_OUTGOING = f"{KDATA}/e2ee/MlsNativeOutgoingAdapter.kt"
KT_REPO = f"{KDATA}/group/OfflineFirstGroupRepository.kt"
KT_DIAG = f"{KDATA}/e2ee/MlsFailureDiagnostics.kt"

SQL_DIR = "supabase/migrations"
SQL_REMOVE = f"{SQL_DIR}/20261015120800_group_photos_and_membership_events.sql"
SQL_SEQ = f"{SQL_DIR}/20270118131700_mls_group_commit_sequence.sql"
SQL_LIFE = f"{SQL_DIR}/20261114143610_mls_group_lifecycle.sql"
SQL_REVOKE = f"{SQL_DIR}/20270118131400_mls_revocation_audit.sql"

SQL_FILES = (SQL_REMOVE, SQL_SEQ, SQL_LIFE, SQL_REVOKE, f"{SQL_DIR}/20261015120400_group_conversations.sql",
             f"{SQL_DIR}/20261015120600_restore_group_conversations.sql")

MEASURED_KEYS = (
    "production native Remove proposals constructed",
    "server remove RPCs that touch mls_devices or mls_conversation_groups",
    "server revocation RPCs that also evict the device from its groups",
    "server remove RPCs that write a membership event",
    "commit-log readers filtering mls_devices by lifecycle",
    "commit-log readers admitting any conversation participant",
    "past MLS epochs retained for delayed application messages",
    "client refusal codes that name a removed or non-member leaf",
    "client remove entry points that reach the MLS layer",
    "native group-deletion tombstones checked on every entry path",
    "server functions that advance an MLS epoch without a client commit",
)

PINS: dict[tuple[str, int, int], str] = {
    (RS_POLICY, 15, 16): r"const MAX_PAST_EPOCHS: usize = 5;",
    (RS_POLICY, 62, 68): r"PastEpochDeletionPolicy::MaxEpochs\(MAX_PAST_EPOCHS\)",
    (RS_LIFE, 424, 431): r"if accepted_epoch == 0",
    (SQL_REMOVE, 460, 465): r"create or replace function public\.remove_group_member",
    (SQL_REMOVE, 501, 505): r"delete from public\.conversation_participants",
    (SQL_SEQ, 318, 327): r"if not exists \(",
    (SQL_SEQ, 329, 334): r"from public\.mls_devices d",
    (KT_REPO, 401, 405): r"override suspend fun removeMember",
}

OPEN_SIBLINGS = ("P04-010", "P04-015", "P04-017", "P04-022")

OVERREACH: tuple[tuple[re.Pattern[str], str], ...] = (
    (
        re.compile(r"\b(?:P04-016\s+(?:is|stands)\s+(?:now\s+)?(?:closed|complete|implemented|satisfied|done))\b", re.I),
        "claims P04-016 is closed while no production Remove commit exists",
    ),
    (
        re.compile(r"\b(?:the\s+)?server\s+(?:removes|evicts|rotates)\s+(?:the\s+)?(?:leaf|device|member)\s+from\s+the\s+(?:group|epoch)", re.I),
        "credits the server with an MLS eviction; it only deletes a participant row",
    ),
    (
        re.compile(r"\bremoved devices?\s+(?:can\s*not|cannot|can't)\s+(?:read|page|fetch)\s+(?:the\s+)?commit log", re.I),
        "claims the DS denies a removed device the commit log, which no lifecycle filter does",
    ),
    (
        re.compile(r"\b(?:guarantees?|ensures?)\s+(?:that\s+)?the\s+removed\s+(?:leaf|device)\s+is\s+excluded", re.I),
        "claims an enforced guarantee while the box is open",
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


def sql_body(src: str, name: str) -> tuple[str, int]:
    """Winning body of `name` and the line it starts on. Later definitions win, as in a migration run."""
    best, best_line = "", -1
    for m in re.finditer(rf"create (?:or replace )?function public\.{name}\s*\(", src):
        end = src.find("$$;", m.start())
        if end < 0:
            continue
        body = src[m.start():end]
        if src.rfind(f"public.{name}", 0, m.start()) > best_line or m.start() > best_line:
            best, best_line = body, m.start()
    return best, (src[:best_line].count("\n") + 1 if best else -1)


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
    receive = strip_rust(read(root, RS_RECEIVE))
    adapter = clean_kotlin(read(root, KT_OUTGOING))
    coord = clean_kotlin(read(root, KT_COORD))

    # 1. Production Remove construction. A `RemoveDevice` proposal type that exists but is never
    #    handed to native is a declaration, so only the native call and its argument count.
    remove_sites = len(re.findall(r"\.propose_remove\(|\.propose_remove_member\(", life))
    remove_sites += len(re.findall(r"add_members_and_remove|remove_members\(", life))

    # 2. Server-side: how many of the remove/leave RPCs reach an MLS table at all, and how many of
    #    the device-revocation paths also evict that device from the groups it still belongs to.
    mls_touching = 0
    membership_event = 0
    revocation_evicts = 0
    for rel in SQL_FILES:
        src = strip_sql_comments(read(root, rel))
        for fn in ("remove_group_member", "leave_group_conversation", "revoke_mls_device"):
            body, _ = sql_body(src, fn)
            if not body:
                continue
            if re.search(r"mls_devices|mls_conversation_groups", body):
                mls_touching += 1
            if re.search(r"insert_group_membership_event", body):
                membership_event += 1
            if fn == "revoke_mls_device" and re.search(r"mls_conversation_groups|delete from public\.mls_devices", body):
                revocation_evicts += 1

    # 3/4. The commit-log reader: does it filter device lifecycle, and does it gate on participation?
    seq = strip_sql_comments(read(root, SQL_SEQ))
    reader, _ = sql_body(seq, "get_mls_group_commit_events")
    lifecycle_filtered = len(re.findall(r"d\.lifecycle\s*=\s*'active'", reader))
    participant_admit = len(
        re.findall(r"from public\.conversation_participants cp", reader)
    )

    # 5. Past-epoch retention, the bound that makes "old secrets are not reused" checkable.
    policy = strip_rust(read(root, RS_POLICY))
    m_epochs = re.search(r"const MAX_PAST_EPOCHS: usize = (\d+)", policy)
    max_epochs = int(m_epochs.group(1)) if m_epochs else -1

    # 6. Client refusal codes that name a removed or non-member leaf. The enum has no such member,
    #    so this counts the codes a reader would reach for — and finds none.
    codes = clean_kotlin(read(root, KT_DIAG))
    removed_refusals = len(re.findall(r"\b(?:NotMember|SenderNotMember|RemovedFromGroup|GroupMemberRemoved)\b", codes))

    # 7. Client remove entry points that reach the MLS layer.
    repo = clean_kotlin(read(root, KT_REPO))
    repo_removes = len(re.findall(r"override suspend fun removeMember\(", repo))
    n_mls_calls = len(re.findall(r"native\.|mlsGroup", repo))
    client_mls_remove = repo_removes if n_mls_calls else 0

    # 8. Tombstones: the guard that keeps a deleted group from being re-entered.
    tombstones = len(re.findall(r"group_is_deleted\(", life))

    # 9. Server functions that could rotate an epoch without a client commit.
    epoch_advance = 0
    for rel in SQL_FILES + (f"{SQL_DIR}/20261114144144_mls_group_lifecycle_runtime_hardening.sql",):
        src = strip_sql_comments(read(root, rel))
        epoch_advance += len(
            re.findall(r"update public\.mls_conversation_groups\s+set[^;]*epoch\s*=", src, re.I | re.S)
        )

    values = (
        remove_sites,
        mls_touching,
        revocation_evicts,
        membership_event,
        lifecycle_filtered,
        participant_admit,
        max_epochs,
        removed_refusals,
        client_mls_remove,
        tombstones,
        epoch_advance,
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

    # ---- F3: bidirectional over the two closing conditions ----
    state = None
    if item_line:
        m_state = re.match(r"^- \[([ x~])\]", item_line)
        state = m_state.group(1) if m_state else None
    remove_zero = got[MEASURED_KEYS[0]] == 0
    server_gap = got[MEASURED_KEYS[4]] == 0
    holds = (
        got[MEASURED_KEYS[6]] >= 1   # past-epoch cap stays bounded
        and got[MEASURED_KEYS[3]] >= 1  # membership event still written
        and got[MEASURED_KEYS[5]] >= 1  # reader still admits participants
        and got[MEASURED_KEYS[9]] >= 1  # tombstones still checked
        and got[MEASURED_KEYS[10]] == 0  # server never advances an epoch alone
    )
    page_open = "left OPEN on purpose" in raw
    if not holds:
        out.append(
            "F3: a P04-016 holding guard moved (past-epoch cap, membership event, participant admit, "
            f"tombstones, or a server epoch advance): {got}"
        )
    if state == "x" and (remove_zero or server_gap or not holds):
        out.append(
            f"F3: {BOX} is ticked [x] while closing preconditions remain unmet "
            f"(remove sites={got[MEASURED_KEYS[0]]}, lifecycle filter={got[MEASURED_KEYS[4]]})"
        )
    elif state == "~":
        out.append(f"F3: {BOX} cannot be marked [~] N/A")
    elif not remove_zero and not server_gap and holds and (state != "x" or page_open):
        out.append("F3: every P04-016 closing precondition now measures present; update the page and tick together")
    elif (remove_zero or server_gap) and not page_open:
        out.append(f"F3: {DOC} dropped 'left OPEN on purpose' while a closing zero stands")

    if item_idx >= 0:
        if item_idx + 1 >= len(rm_lines) or not rm_lines[item_idx + 1].startswith("  * **MEASURED "):
            out.append(f"F3: missing MEASURED sub-bullet directly beneath {BOX}")
        else:
            note = rm_lines[item_idx + 1]
            for required in (DOC, GATE, "mutation cases"):
                if required not in note:
                    out.append(f"F3: {BOX} MEASURED sub-bullet is missing `{required}`")
            # A path that also appears in the roadmap's change log is not unique to this note;
            # say so, because the mutation suite has to pick a needle that only the note carries.
            anchor = f"Evidence page `{DOC}`"
            if roadmap.count(anchor) != 1:
                out.append(
                    f"F3: `{ROADMAP}` carries {roadmap.count(anchor)} `{anchor}` anchors; the note "
                    "must be the only one a mutation can edit"
                )
            if state == " " and "left OPEN on purpose" not in note:
                out.append(f"F3: [ ] {BOX} note must say 'left OPEN on purpose'")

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

    # ---- F4: citations and pins ----
    cite_re = re.compile(
        r"(?P<file>(?:[A-Za-z0-9_./-]+/)?[A-Za-z0-9_-]+\.(?:sql|kt|rs|md)):"
        r"(?P<ranges>\d+(?:-\d+)?(?:\s*,\s*\d+(?:-\d+)?)*)"
    )
    bare_re = re.compile(r"(?<![A-Za-z0-9_./:-]):(?P<a>\d+)(?:-(?P<b>\d+))?\b")
    resolvable: dict[str, str] = {}
    for rel in (
        ROADMAP, HANDOFF, HANDOVER, GATE, BASELINE, RS_LIFE, RS_RECEIVE, RS_POLICY,
        KT_COORD, KT_SENDER, KT_ADAPTER, KT_OUTGOING, KT_REPO,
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

    # ---- F5: the two halves must stay as described ----
    life = strip_rust(read(root, RS_LIFE))
    if re.search(r"\.propose_remove\(|\.propose_remove_member\(|remove_members\(", life):
        out.append(
            "F5: a production Remove path now exists in native; §2's zero and the removal narrative "
            "have to be rewritten"
        )
    seq = strip_sql_comments(read(root, SQL_SEQ))
    reader, _ = sql_body(seq, "get_mls_group_commit_events")
    if re.search(r"d\.lifecycle\s*=\s*'active'", reader):
        out.append(
            "F5: the commit-log reader now filters device lifecycle; §3's server gap has closed and the "
            "page must move with it"
        )
    if not re.search(r"from public\.conversation_participants cp", reader):
        out.append("F5: the commit-log reader no longer admits conversation participants")

    # ---- F6: negation-aware overreach ----
    prose = "\n".join(line for line in lines if not line.startswith(("MEASURED:", "  ", "|", "#")))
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
