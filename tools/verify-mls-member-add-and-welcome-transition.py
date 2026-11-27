#!/usr/bin/env python3
"""Static verifier for P04-015: the member-add transition and Welcome delivery.

P04-015 demands that a new leaf's Welcome is delivered only after the commit it belongs to is
accepted, and that the new leaf "joins the same epoch the group merged and cannot be left with an
invalid group instance".

This gate re-derives every figure in
`docs/security/mls-member-add-and-welcome-transition.md` from the checked-in Rust, Kotlin and SQL,
and it holds the box open for the reason the tree actually gives, not for a stale one:

  * the "same epoch the group merged" half HOLDS, and holds three times over — the accepted commit
    and the separately delivered Welcome are bound to each other in native before any local
    KeyPackage is consumed (`lifecycle.rs` join_group), so a Welcome for a different epoch, a
    different sender, or a commit that is not the one the DS ordered is refused rather than staged.
  * the "cannot be left with an invalid group instance" half is where the tree is thin, and the
    thinness is structural rather than a missing check: the DS stores **no per-device Welcome
    pointer**. An invitee learns that a Welcome exists for it only by paging the commit log from
    `commit_seq = 1` and filtering `recipient_device_ids` server-side, so delivery ordering is a
    property of the reader's loop, not of the log.

The gate fails in both directions: it refuses a premature `[x]` while the ordering zeros stand, and
it refuses a stale "left open" page the moment the tree closes them.

Run:  python3 tools/verify-mls-member-add-and-welcome-transition.py [--report]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

DOC = "docs/security/mls-member-add-and-welcome-transition.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
HANDOVER = "docs/qa/e2ee-series-agent-handover.md"
GATE = "tools/verify-mls-member-add-and-welcome-transition.py"
SUITE = "tools/test_verify_mls_member_add_and_welcome_transition.py"
BOX = "P04-015"

DEMAND_VERBATIM = "Implement member-add transition with Welcome delivery only after commit acceptance."
ACCEPTANCE_VERBATIM = (
    "**Acceptance:** the new leaf joins the same epoch the group merged and cannot be left with an "
    "invalid group instance."
)

NATIVE_DIR = "native/mls-core/src"
RS_LIFE = f"{NATIVE_DIR}/lifecycle.rs"
RS_RECEIVE = f"{NATIVE_DIR}/receive.rs"
RS_POLICY = f"{NATIVE_DIR}/operational_policy.rs"

KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
KT_COORD = f"{KDATA}/e2ee/MlsDeviceLifecycleCoordinator.kt"
KT_DIR = f"{KDATA}/device/MlsDeviceDirectorySource.kt"
KT_DIAG = f"{KDATA}/e2ee/MlsFailureDiagnostics.kt"
KT_REJECT = f"{KDATA}/e2ee/MlsRemoteRejection.kt"
KT_ACK = f"{KDATA}/e2ee/MlsWelcomeAcknowledgementStore.kt"

SQL_DIR = "supabase/migrations"
SQL_SEQ = f"{SQL_DIR}/20270118131700_mls_group_commit_sequence.sql"
SQL_LIFE = f"{SQL_DIR}/20261114143610_mls_group_lifecycle.sql"
SQL_ACK = f"{SQL_DIR}/20261114143626_mls_group_welcome_acknowledgements.sql"
SQL_CLAIM = f"{SQL_DIR}/20270118130500_mls_key_package_claim_floor.sql"

KOTLIN_FILES = (KT_COORD, KT_DIR, KT_DIAG, KT_REJECT, KT_ACK)
SQL_FILES = (SQL_SEQ, SQL_LIFE, SQL_ACK, SQL_CLAIM)

MEASURED_KEYS = (
    "native checks binding the accepted Commit to the delivered Welcome",
    "native epoch equality checks on the staged Welcome",
    "native idempotent re-join branches for an already installed epoch",
    "Kotlin call sites that hand a Welcome to native",
    "commit-acceptance RPC calls that carry a Welcome in the same request",
    "per-device Welcome pointer columns or tables in the MLS schema",
    "server-side recipients per commit derived from a claimed KeyPackage",
    "client catch-up loops that page the log to find a Welcome",
    "client refusals that treat a redacted Welcome as a terminal defect",
    "unit tests exercising the invitee join entry point",
)

# F4 — the lines the page leans hardest on, each with what must be found inside the cited range.
PINS: dict[tuple[str, int, int], str] = {
    (RS_LIFE, 926, 926): r"if accepted_epoch == 0",
    (RS_LIFE, 936, 936): r"computed_commit_hash\.as_slice\(\) != accepted_commit_hash",
    (RS_LIFE, 951, 951): r"Bind the DS-accepted commit to the Welcome before consuming any local KeyPackage",
    (RS_LIFE, 963, 963): r"checked_add\(1\) != Some\(accepted_epoch\)",
    (RS_LIFE, 1061, 1061): r"staged\.group_context\(\)",
    (RS_LIFE, 1063, 1063): r"welcome_sender_index\(\) != commit_sender",
    (RS_LIFE, 988, 988): r"already_applied_group_commit",
    (KT_COORD, 397, 397): r"source\.acceptGroupCommit\(",
    (KT_COORD, 165, 165): r"val committed = native\.commitGroupChecked\(",
    (KT_COORD, 694, 694): r"targetedToThisDevice = event\.recipientDeviceIds\.contains\(deviceId\)",
    (KT_COORD, 706, 706): r"!targetedToThisDevice\) return@withContext MlsAcceptedGroupCommitResult\.Skipped",
    (KT_COORD, 780, 780): r"MLS group commit welcome missing while needed",
    (KT_COORD, 816, 816): r"native\.joinGroup\(",
    (KT_COORD, 1422, 1422): r"source\.loadGroupCommitEventPage\(",
    (KT_DIR, 660, 660): r"welcome = row\.welcome\.orEmpty\(\)",
    (SQL_SEQ, 352, 352): r"or e\.recipient_device_ids && my_devices",
    (SQL_SEQ, 358, 358): r"char_length\(e\.welcome\) else 0 end",
    (SQL_SEQ, 226, 247): r"recipient_device_ids := array_append\(recipient_device_ids, claimed_device_id\)",
    (SQL_SEQ, 242, 246): r"if updated <> 1 then",
}

# F3 — boxes that must stay open while P04-015 cites them as open.
OPEN_SIBLINGS = ("P04-014", "P04-066")

# F5 — verbs that describe the invitee's own discovery of a Welcome; none may exist in production.
WELCOME_LOOKUP_VERBS = re.compile(
    r"\b(?:loadPendingWelcomes|findWelcomeFor|pendingWelcomeFor|welcomeForDevice)\s*\("
)

# F6 — claims the tree does not support, and the negation that makes them honest.
OVERREACH: tuple[tuple[re.Pattern[str], str], ...] = (
    (
        re.compile(
            r"\bW\w+\s+(?:is|are)\s+(?:delivered|sent|pushed)\s+(?:only\s+)?(?:after|once)\b", re.I
        ),
        "claims the DS defers Welcome delivery until after acceptance, which no schema object does",
    ),
    (
        re.compile(
            r"\b(?:server|DS|Delivery Service)\s+(?:pushes|addresses|targets|notifies)\s+"
            r"(?:the\s+)?(?:invitee|new leaf|new device)\b",
            re.I,
        ),
        "claims the DS addresses an invitee directly; there is no per-device pointer or push",
    ),
    (
        re.compile(
            r"\b(?:P04-015\s+(?:is|stands)\s+(?:now\s+)?(?:closed|complete|implemented|satisfied|done))\b",
            re.I,
        ),
        "claims P04-015 is closed while the ordering zeros stand",
    ),
    (
        re.compile(
            r"\b(?:guarantees?|ensures?)\s+(?:that\s+)?(?:no\s+)?(?:a\s+)?new leaf\s+"
            r"(?:can\s+never|cannot)\s+be\s+left\s+with\s+an\s+invalid\s+group",
            re.I,
        ),
        "claims the strongest reading of the acceptance and then contradicts itself with a zero",
    ),
)

NEGATION = re.compile(
    r"\b(?:no|not|never|neither|nor|none|nothing|zero|0|without|absent|missing|lacks?|omits?|"
    r"fails?|refuses?|blocks?|forbids?|defers?|until|before|contradicts?|corrects?|narrows?|"
    r"rests?|depends?|open)\b",
    re.I,
)


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def strip_rust(src: str) -> str:
    """Rust with `#[cfg(test)] mod tests` removed, so a test cannot be the evidence."""
    idx = src.find("#[cfg(test)]")
    return src[:idx] if idx >= 0 else src


def strip_sql_comments(src: str) -> str:
    return re.sub(r"--[^\n]*", "", src)


def squash(text: str) -> str:
    return " ".join(text.split())


def clean_kotlin(src: str) -> str:
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    return re.sub(r"//[^\n]*", "", src)


def rust_fn_body(src: str, signature: str) -> str:
    idx = src.find(signature)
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


def kotlin_suspend_body(src: str, needle: str) -> str:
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


def parse_measured(raw: str) -> dict[str, int] | None:
    """Parse the wrapped `MEASURED:` block: one statement across physical lines, `;`-separated."""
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
    join = rust_fn_body(life, "fn join_group_with_mode(")
    kt = clean_kotlin(read(root, KT_COORD))
    sql = strip_sql_comments(read(root, SQL_SEQ))

    # 1. Every authenticated projection that must agree before the Welcome is staged: the commit's
    #    group/content/sender, the Welcome's signer index, and the confirmation tag.
    welcome_bindings = 0
    welcome_bindings += len(re.findall(r"staged\.welcome_sender_index\(\)\s*!=\s*commit_sender", join))
    welcome_bindings += len(re.findall(r"content_type\(\)\s*!=\s*ContentType::Commit", join))
    welcome_bindings += len(re.findall(r"message\.group_id\(\)\.as_slice\(\)\s*!=\s*group_id", join))
    welcome_bindings += len(re.findall(r"Sender::Member\(index\)\s*=>\s*\*index", join))

    # 2. Exact epoch equality between the Welcome's group context and the DS-accepted epoch.
    epoch_equality = len(
        re.findall(r"staged\.group_context\(\)\.epoch\(\)\.as_u64\(\)\s*!=\s*accepted_epoch", join)
    )

    # 3. Idempotent re-join: a crashed ack must not become a second join.
    idempotent = len(re.findall(r"return already_applied_group_commit\(", join))

    # 4. Kotlin sites that hand Welcome bytes to native.
    welcome_to_native = len(re.findall(r"native\.joinGroup\(", kt))

    # 5. One RPC carries commit and Welcome together, so "delivery" is a single row.
    accept_with_welcome = len(re.findall(r"source\.acceptGroupCommit\(", kt))

    # 6. No per-device Welcome pointer anywhere in the MLS schema.
    pointer_hits = 0
    for rel in SQL_FILES:
        body = strip_sql_comments(read(root, rel)).lower()
        pointer_hits += len(re.findall(r"\bpending_welcome\b", body))
        pointer_hits += len(re.findall(r"\bwelcome_for_device\b", body))
        pointer_hits += len(re.findall(r"\bdevice_welcome\b", body))

    # 7. Server-derived recipients: one per claimed KeyPackage, never taken from the caller.
    derived = len(re.findall(r"recipient_device_ids := array_append\(recipient_device_ids, claimed_device_id\)", sql))

    # 8. Client loops that page the log searching for a Welcome.
    catchup_loops = len(re.findall(r"source\.loadGroupCommitEventPage\(", kt))

    # 9. Refusals that treat a redacted Welcome as terminal.
    redacted_refusals = len(
        re.findall(r"MlsFailureCode\.GroupCommitWelcomeRedacted\.value", kt)
    )

    # 10. Unit tests that invoke the invitee join entry point. A test fake that merely *overrides*
    #     `joinGroup` is a declaration, so only call sites count.
    test_calls = 0
    src_root = root / "core/data/src"
    native_root = root / NATIVE_DIR
    if src_root.is_dir():
        for tf in sorted(src_root.rglob("*Test.kt")):
            text = clean_kotlin(tf.read_text(encoding="utf-8"))
            test_calls += len(re.findall(r"(?<!fun )\bjoinGroup\s*\(", text))
            test_calls -= len(re.findall(r"\boverride\s+suspend\s+fun\s+joinGroup\s*\(", text))
    if native_root.is_dir():
        for rf in sorted(native_root.glob("*.rs")):
            src = read(root, str(rf.relative_to(root)))
            idx = src.find("#[cfg(test)]")
            if idx < 0:
                continue
            tests = src[idx:]
            test_calls += len(
                re.findall(r"\b(?:join_group|apply_welcome|process_welcome)\s*\(", tests)
            )

    values = (
        welcome_bindings,
        epoch_equality,
        idempotent,
        welcome_to_native,
        accept_with_welcome,
        pointer_hits,
        derived,
        catchup_loops,
        redacted_refusals,
        test_calls,
    )
    return dict(zip(MEASURED_KEYS, values))


def aux(root: Path) -> dict[str, int]:
    life = strip_rust(read(root, RS_LIFE))
    join = rust_fn_body(life, "fn join_group_with_mode(")
    policy = strip_rust(read(root, RS_POLICY))
    m_const = re.search(r"const MAX_GROUP_LEAVES: usize = (\d+)", policy)
    m_leaves = re.search(r"const fn max_group_leaves\(\) -> usize \{", policy)
    kt = clean_kotlin(read(root, KT_COORD))
    return {
        "max_group_leaves": int(m_const.group(1)) if m_const else -1,
        "max_group_leaves_pinned": int(bool(m_leaves)),
        "native_member_cap_checks": len(re.findall(r"staged\.members\(\)\.count\(\)", join)),
        "skipped_arm_present": int(
            "if (localEpoch == null && !targetedToThisDevice) return@withContext "
            "MlsAcceptedGroupCommitResult.Skipped" in kt
        ),
        "join_accepted_event_public": int("suspend fun joinAcceptedEvent(" in kt),
    }


def findings(root: Path) -> list[str]:
    out: list[str] = []
    doc_path = root / DOC
    if not doc_path.is_file():
        return [f"F1: missing security page {DOC}"]
    raw = read(root, DOC)
    lines = raw.split("\n")
    flat = " ".join(raw.split())

    # ---- F1: identity, verbatim demand/acceptance, layout, no placeholders -------------------
    box_line = next((line for line in lines if line.startswith("**Box:**")), "")
    if not box_line:
        out.append("F1: missing `**Box:**` header line")
    elif BOX not in box_line:
        out.append(f"F1: `**Box:**` line does not name {BOX}: {box_line[:80]!r}")
    elif "left open" in box_line.lower() and "closed" in box_line.lower():
        out.append("F1: `**Box:**` line says the box is both closed and left open")

    roadmap = read(root, ROADMAP)
    rm_lines = roadmap.split("\n")
    item_idx = -1
    for idx, line in enumerate(rm_lines):
        if line.startswith(f"- [") and f"**{BOX}" in line:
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
                out.append(f"F1: the page does not quote {label} verbatim ({text[:80]!r})")

    if len(re.findall(r"^## \d", raw, re.M)) < 5:
        out.append("F1: the page needs at least five numbered sections")
    if re.search(r"\bTODO\b|\bTBD\b|\bplaceholder\b", raw):
        out.append("F1: the page still carries a TODO/TBD/placeholder")
    for idx, line in enumerate(lines, 1):
        if line.lstrip().startswith(("|", "MEASURED:")) or line.startswith("  "):
            continue
        if len(line) > 120:
            out.append(f"F1: {DOC}:{idx} exceeds 120 columns ({len(line)})")

    # ---- F2: every figure re-derived ---------------------------------------------------------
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

    # ---- F3: bidirectional checkbox over the ordering half ------------------------------------
    a = aux(root)
    state = None
    if item_line:
        m_state = re.match(r"^- \[([ x~])\]", item_line)
        state = m_state.group(1) if m_state else None
    ordering_zeroes = [k for k in (MEASURED_KEYS[5], MEASURED_KEYS[9]) if got[k] == 0]
    holds = (
        got[MEASURED_KEYS[0]] >= 3
        and got[MEASURED_KEYS[1]] == 1
        and got[MEASURED_KEYS[2]] >= 1
        and got[MEASURED_KEYS[3]] == 1
        and got[MEASURED_KEYS[4]] >= 1
        and got[MEASURED_KEYS[6]] == 1
        and got[MEASURED_KEYS[7]] >= 2
        and got[MEASURED_KEYS[8]] == 1
        and a["native_member_cap_checks"] >= 1
        and a["skipped_arm_present"] == 1
    )
    page_open = "left OPEN on purpose" in raw
    if not holds:
        out.append(
            "F3: a P04-015 holding guard moved (welcome bindings, epoch equality, idempotent "
            f"re-join, one native Welcome entry, an accepting RPC, server-derived recipients, at "
            f"least two catch-up loops, one redacted-Welcome refusal, member cap, Skipped arm)"
        )
    if state == "x" and (ordering_zeroes or not holds):
        out.append(
            f"F3: {BOX} is ticked [x] while closing preconditions remain unmet: "
            f"{', '.join(ordering_zeroes) or 'a holding guard moved'}"
        )
    elif state == "~":
        out.append(f"F3: {BOX} cannot be marked [~] N/A")
    elif not ordering_zeroes and holds and (state != "x" or page_open):
        out.append(
            f"F3: every P04-015 closing precondition now measures present; update the page and tick together"
        )
    elif ordering_zeroes and not page_open:
        out.append(f"F3: {DOC} dropped 'left OPEN on purpose' while {len(ordering_zeroes)} ordering zero(es) stand")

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

    # Roadmap §1.3 census must still reproduce.
    p04_states = re.findall(r"(?m)^- \[([ x~])\] \*\*P04-\d{3}[a-z]?\b", roadmap)
    all_states = re.findall(r"(?m)^- \[([ x~])\] \*\*(?:P|M)\d{2}-", roadmap)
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

    # ---- F4: cites resolve, pins hold, hop anchors live ---------------------------------------
    cite_re = re.compile(
        r"(?P<file>(?:[A-Za-z0-9_./-]+/)?[A-Za-z0-9_-]+\.(?:sql|kt|rs|md)):"
        r"(?P<ranges>\d+(?:-\d+)?(?:\s*,\s*\d+(?:-\d+)?)*)"
    )
    bare_re = re.compile(r"(?<![A-Za-z0-9_./:-]):(?P<a>\d+)(?:-(?P<b>\d+))?\b")
    resolvable: dict[str, str] = {}
    for rel in (
        ROADMAP, HANDOFF, HANDOVER, GATE, BASELINE, RS_LIFE, RS_RECEIVE, RS_POLICY,
        KT_COORD, KT_DIR, KT_DIAG, KT_REJECT, KT_ACK,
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

    # ---- F5: the discovery gap is real, and nothing pretends otherwise ------------------------
    kt_clean = clean_kotlin(read(root, KT_COORD))
    if WELCOME_LOOKUP_VERBS.search(kt_clean):
        out.append(
            "F5: the coordinator now looks a Welcome up by device; there is no such server object, "
            "so §3's discovery argument has to be rewritten"
        )
    src_root = root / "core/data/src"
    if src_root.is_dir():
        for tf in sorted(src_root.rglob("*.kt")):
            text = clean_kotlin(tf.read_text(encoding="utf-8"))
            if WELCOME_LOOKUP_VERBS.search(text):
                out.append(f"F5: {tf.relative_to(root)} gained a per-device Welcome lookup that no RPC serves")

    # The Skipped arm is what keeps an early, unrelated commit from being read as a failed join.
    if not re.search(
        r"!targetedToThisDevice\)\s*return@withContext\s+MlsAcceptedGroupCommitResult\.Skipped", kt_clean
    ):
        out.append("F5: the coordinator lost the `Skipped` arm that lets an unaddressed device pass a commit")

    # Native must still refuse rather than stage on a mismatched epoch.
    join = rust_fn_body(strip_rust(read(root, RS_LIFE)), "fn join_group_with_mode(")
    if not re.search(r"staged\.group_context\(\)\.epoch\(\)\.as_u64\(\)\s*!=\s*accepted_epoch", join):
        out.append("F5: `join_group` no longer requires the staged Welcome's epoch to equal the accepted epoch")

    # ---- F6: negation-aware overreach ---------------------------------------------------------
    prose = "\n".join(
        line for line in lines if not line.startswith(("MEASURED:", "  ", "|", "#"))
    )
    for sentence in re.split(r"(?<=[.!?])\s+", prose):
        compact = " ".join(sentence.split())
        for pattern, why in OVERREACH:
            hit = pattern.search(compact)
            if hit and not NEGATION.search(compact[: hit.start()][-120:]):
                out.append(f"F6: overreach ({why}) in: {compact[:110]!r}")

    # ---- F7: registration and layer verdicts --------------------------------------------------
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
            m_layer = re.search(rf"^- `{layer}`:\s*(.+?)(?=^- `|\Z)", layer_sec, re.M | re.S)
            if not m_layer:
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
        for key, value in aux(root).items():
            print(f"  [aux] {key} = {value}")
    found = findings(root)
    if found:
        for item in found:
            print(f"FAIL: {item}", file=sys.stderr)
        print(f"{GATE}: {len(found)} finding(s)", file=sys.stderr)
        return 1
    got = measured(root)
    print(
        f"PASS: {BOX} open-on-purpose invariants hold "
        f"({', '.join(f'{k}={v}' for k, v in got.items())})"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
