#!/usr/bin/env python3
"""Static verifier for P04-018: admin-role changes and the authorization they must control.

P04-018 asks for "admin-role changes as authenticated group-context/policy updates", with the
acceptance "a demoted device cannot authorize a later membership change under the recorded policy".

This is the first box in this series whose second clause is *violated by the shipped code* rather
than merely unbuilt, and the gate is written to say so plainly:

  * the role lives in one place, `conversation_participants.role`, and `set_group_member_role`
    changes it under an admin check, a last-administrator guard and a row lock. That is a coherent
    authority model **for the table it lives in**.
  * no MLS group-context extension carries the policy. **0** admin-policy extensions are written at
    group creation and **0** are read back, so the roster the client validates and the role the
    server enforces are two separate books.
  * `accept_mls_group_commit` mentions `role` **0** times and filters participants **0** times by
    admin. It admits any participant with an active device. So a demoted device that still holds a
    leaf can submit an Add or Update commit and the Delivery Service will order it: the acceptance's
    second clause does not hold.

The gate fails in both directions. A tick is refused while the server-side role gate is absent, and
the page is refused the moment such a gate lands, because §3's headline finding would then be wrong.

Run:  python3 tools/verify-mls-admin-role-authority.py [--report]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

DOC = "docs/security/mls-admin-role-authority.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
HANDOVER = "docs/qa/e2ee-series-agent-handover.md"
GATE = "tools/verify-mls-admin-role-authority.py"
SUITE = "tools/test_verify_mls_admin_role_authority.py"
BOX = "P04-018"

DEMAND_VERBATIM = "Implement admin-role changes as authenticated group-context/policy updates."
ACCEPTANCE_VERBATIM = (
    "**Acceptance:** a demoted device cannot authorize a later membership change under the recorded "
    "policy."
)

NATIVE_DIR = "native/mls-core/src"
RS_LIFE = f"{NATIVE_DIR}/lifecycle.rs"
RS_POLICY = f"{NATIVE_DIR}/operational_policy.rs"

KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
KT_REPO = f"{KDATA}/group/OfflineFirstGroupRepository.kt"
KT_COORD = f"{KDATA}/e2ee/MlsDeviceLifecycleCoordinator.kt"
KT_ADAPTER = f"{KDATA}/e2ee/MlsNativeGroupAdapter.kt"

SQL_DIR = "supabase/migrations"
SQL_ROLE = f"{SQL_DIR}/20261015120400_group_conversations.sql"
SQL_SEQ = f"{SQL_DIR}/20270118131700_mls_group_commit_sequence.sql"
SQL_LIFE = f"{SQL_DIR}/20261114143610_mls_group_lifecycle.sql"

SQL_FILES = (SQL_ROLE, SQL_SEQ, SQL_LIFE,
             f"{SQL_DIR}/20261015120600_restore_group_conversations.sql",
             f"{SQL_DIR}/20261015120800_group_photos_and_membership_events.sql")

MEASURED_KEYS = (
    "admin-policy group-context extensions written at group creation",
    "group-context extensions read back by any native path",
    "server commit-acceptance paths filtering callers by admin role",
    "server commit-acceptance paths admitting any participant",
    "role-column update sites",
    "last-administrator guards on a demotion",
    "MLS writes inside the role-change RPC",
    "client role-change entry points that reach the MLS layer",
    "native predicates that consult a role or policy identifier",
)

PINS: dict[tuple[str, int, int], str] = {
    (SQL_ROLE, 430, 435): r"create function public\.set_group_member_role",
    (SQL_ROLE, 455, 462): r"and participant\.role = 'admin'",
    (SQL_ROLE, 470, 474): r"group_last_administrator",
    (SQL_ROLE, 476, 478): r"set role = p_role",
    (SQL_SEQ, 133, 143): r"from public\.conversation_participants cp",
    (SQL_SEQ, 144, 151): r"and d\.lifecycle = 'active'",
    (RS_LIFE, 264, 276): r"MlsGroup::new_with_group_id",
    (KT_REPO, 401, 405): r"override suspend fun removeMember",
}

OPEN_SIBLINGS = ("P04-017", "P04-019", "P04-021", "P04-027")

OVERREACH: tuple[tuple[re.Pattern[str], str], ...] = (
    (
        re.compile(r"\b(?:P04-018\s+(?:is|stands)\s+(?:now\s+)?(?:closed|complete|implemented|satisfied|done))\b", re.I),
        "claims P04-018 is closed while the server applies no role gate to a commit",
    ),
    (
        re.compile(r"\bthe\s+demoted\s+device\s+(?:can\s*not|cannot|can't)\s+authoriz", re.I),
        "asserts the acceptance's second clause as satisfied, which the measured zero denies",
    ),
    (
        re.compile(r"\bthe\s+(?:server|DS|Delivery Service)\s+(?:enforces|applies|checks)\s+(?:the\s+)?admin\s+(?:role|authority)", re.I),
        "credits the DS with a role check that `accept_mls_group_commit` does not contain",
    ),
    (
        re.compile(r"\bthe\s+role\s+(?:is\s+)?(?:carried|bound|recorded)\s+in\s+the\s+group\s+context", re.I),
        "claims the policy is in the group context; no extension carries it",
    ),
)

NEGATION = re.compile(
    r"\b(?:no|not|never|neither|nor|none|nothing|zero|0|without|absent|missing|lacks?|omits?|"
    r"fails?|refuses?|blocks?|forbids?|until|before|contradicts?|corrects?|narrows?|rests?|depends?|open|does\s+not)\b",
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
    best, best_line = "", -1
    for m in re.finditer(rf"create (?:or replace )?function public\.{name}\s*\(", src):
        end = src.find("$$;", m.start())
        if end >= 0:
            best, best_line = src[m.start():end], m.start()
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

    # 1/2. Group-context extensions: written at creation, read anywhere.
    creation = life[life.find("MlsGroup::new_with_group_id"):] if "MlsGroup::new_with_group_id" in life else ""
    creation = creation[: creation.find(");")] if creation else ""
    policy_ext_written = len(re.findall(r"extensions\s*:", creation)) + len(
        re.findall(r"Extension::", creation)
    )
    policy_ext_read = len(re.findall(r"group_context\(\)\s*\.\s*extensions\(\)", life))

    # 3/4. The commit-acceptance gate: does it filter by role, or only by participation?
    seq = strip_sql_comments(read(root, SQL_SEQ))
    accept, _ = sql_body(seq, "accept_mls_group_commit")
    role_filters = len(re.findall(r"\.role\s*=\s*'admin'", accept))
    participant_admits = len(re.findall(r"from public\.conversation_participants", accept))

    # 5/6/7. The role-change RPC.
    role_src = strip_sql_comments(read(root, SQL_ROLE))
    set_role, _ = sql_body(role_src, "set_group_member_role")
    role_updates = len(re.findall(r"update\s+public\.conversation_participants\s+set\s+role\s*=", set_role, re.I))
    last_admin_guards = len(re.findall(r"group_last_administrator", set_role))
    mls_writes = len(
        re.findall(r"mls_devices|mls_conversation_groups|mls_group_commit_events", set_role)
    )

    # 8. Client role-change entry points. `setGroupMemberRole`-style calls that reach MLS.
    kt = clean_kotlin(read(root, KT_REPO)) + clean_kotlin(read(root, KT_COORD)) + clean_kotlin(
        read(root, KT_ADAPTER)
    )
    role_calls = len(re.findall(r"setGroupMemberRole|setMemberRole|promoteMember|demoteMember", kt))
    client_mls_role = role_calls if re.search(r"\bnative\.", kt) else 0

    # 9. Native predicates consulting a role or policy identifier.
    native_role_preds = len(re.findall(r"\b(?:admin|role|policy_version|admin_policy)\b", life, re.I))

    values = (
        policy_ext_written,
        policy_ext_read,
        role_filters,
        participant_admits,
        role_updates,
        last_admin_guards,
        mls_writes,
        client_mls_role,
        native_role_preds,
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

    # ---- F3: bidirectional. The closing condition is a *presence*, not a zero. ----
    state = None
    if item_line:
        m_state = re.match(r"^- \[([ x~])\]", item_line)
        state = m_state.group(1) if m_state else None
    server_gate_absent = got[MEASURED_KEYS[2]] == 0
    no_policy_carrier = got[MEASURED_KEYS[0]] == 0 and got[MEASURED_KEYS[1]] == 0
    holds = (
        got[MEASURED_KEYS[4]] >= 1
        and got[MEASURED_KEYS[5]] >= 1
        and got[MEASURED_KEYS[3]] >= 1
    )
    page_open = "left OPEN on purpose" in raw
    if not holds:
        out.append(
            "F3: a P04-018 holding guard moved (role update site, last-administrator guard, or "
            "participant admission)"
        )
    if state == "x" and (server_gate_absent or no_policy_carrier or not holds):
        out.append(
            f"F3: {BOX} is ticked [x] while the acceptance's second clause is denied by the tree "
            f"(admin filters in accept_mls_group_commit={got[MEASURED_KEYS[2]]}, "
            f"policy extensions={got[MEASURED_KEYS[0]]})"
        )
    elif state == "~":
        out.append(f"F3: {BOX} cannot be marked [~] N/A")
    elif not server_gate_absent and holds and (state != "x" or page_open):
        out.append(
            "F3: the server now filters commits by admin role; §3's headline finding has closed and "
            "the page must move with it"
        )
    elif server_gate_absent and not page_open:
        out.append(f"F3: {DOC} dropped 'left OPEN on purpose' while the role gate is still absent")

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
        ROADMAP, HANDOFF, HANDOVER, GATE, BASELINE, RS_LIFE, RS_POLICY,
        KT_REPO, KT_COORD, KT_ADAPTER,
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

    # ---- F5: the finding must stay true ----
    seq = strip_sql_comments(read(root, SQL_SEQ))
    accept, _ = sql_body(seq, "accept_mls_group_commit")
    if re.search(r"\.role\s*=\s*'admin'", accept):
        out.append(
            "F5: `accept_mls_group_commit` now filters by admin role; §3's headline has to be "
            "rewritten rather than edited"
        )
    life = strip_rust(read(root, RS_LIFE))
    if re.search(r"group_context\(\)\s*\.\s*extensions\(\)", life):
        out.append("F5: a native path now reads group-context extensions; §2's claim has to follow it")
    role_src = strip_sql_comments(read(root, SQL_ROLE))
    set_role, _ = sql_body(role_src, "set_group_member_role")
    if not re.search(r"set role = p_role", set_role):
        out.append("F5: `set_group_member_role` no longer updates the role column")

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
    print(f"PASS: {BOX} open-on-purpose invariants hold ({', '.join(f'{k}={v}' for k, v in got.items())})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
