#!/usr/bin/env python3
"""Verify docs/security/mls-rotation-on-removal-revocation-and-compromise.md (P04-010) against the tree.

P04-010 demands update/commit rotation on membership removal, device revocation, and suspected compromise,
with a two-part acceptance: the removed leaf is excluded from the new epoch's key schedule, and old secrets
are not reused for new messages. In the checked-in tree the second half holds and the first half is zero
across all three triggers, so this box stays open on purpose and this gate pins both sides from source:

  F1  box line, verbatim demand and acceptance from the roadmap, section layout, line widths, and non-claims
  F2  all ten MEASURED figures re-derived directly from Rust, Kotlin, and winning SQL files
  F3  bidirectional checkbox rule: refuses `[x]` while a rotation trigger stays zero or a non-reuse fence
      breaks, and refuses a stale open/zero page once Remove + SelfUpdate + welcomeless commits all land
  F4  every file:line cite (with line-local bare-cite inheritance) resolved to non-blank source, 70 exact
      source PINS, and all ten numbered chain hops anchored to live source needles
  F5  cross-layer coherence: leaf-set fail-closed equality, 36-byte conversationIdToGroupId mismatch,
      submit() zero re-encryption calls, sender-ratchet and operational-policy invariants, and P03-098 copy
  F6  five negation-aware overreach rules blocking false claims of closure, eviction, PCS, opaque deletion,
      or active-device checks in message-commit RPCs
  F7  dated select-only Supabase read markers, all five verification layers, recorded gradle/unit-test runs,
      live #[test] count across native/mls-core/src/*.rs, and roadmap + baseline registration

Run:  python3 tools/verify-mls-rotation-on-removal-revocation-and-compromise.py [--report]
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = "docs/security/mls-rotation-on-removal-revocation-and-compromise.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
GATE = "tools/verify-mls-rotation-on-removal-revocation-and-compromise.py"
SUITE = "tools/test_verify_mls_rotation_on_removal_revocation_and_compromise.py"
BOX = "P04-010"

ADR_0068 = "docs/adr/0068-mls-group-lifecycle-and-admin-authority.md"
ADR_0078 = "docs/adr/0078-mls-operational-policy.md"
SEC_REQS = "docs/security/e2ee-security-requirements.md"
FS_PCS_DOC = "docs/security/group-fs-pcs-limits.md"
RT_DOC = "docs/security/realtime-authorization-cache-limits.md"
REV_DOC = "docs/security/revocation-latency.md"
REVOKE_GATE = "tools/verify-mls-revoke-claims.py"
COUNT_CENSUS = "tools/count-roadmap-census.py"
RICH_PUSH = "scripts/verify-rich-push.sh"
STRINGS = "feature/profile/impl/src/commonMain/composeResources/values/strings.xml"

NATIVE_DIR = "native/mls-core/src"
LIFECYCLE = f"{NATIVE_DIR}/lifecycle.rs"
RECEIVE = f"{NATIVE_DIR}/receive.rs"
SEND = f"{NATIVE_DIR}/send.rs"
STORAGE = f"{NATIVE_DIR}/storage.rs"
OP_POLICY = f"{NATIVE_DIR}/operational_policy.rs"

CC = "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto"
ADAPTER = f"{CC}/MlsConversationAdapter.kt"
SERADAPTER = f"{CC}/SerializedMlsConversationAdapter.kt"

KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
COORD = f"{KDATA}/e2ee/MlsDeviceLifecycleCoordinator.kt"
SENDER = f"{KDATA}/e2ee/MlsOutgoingMessageSender.kt"
LEAF_SET = f"{KDATA}/e2ee/MlsCommittedLeafSet.kt"
LEAF_STORE = f"{KDATA}/e2ee/MlsLeafProcessingStore.kt"
DELETION = f"{KDATA}/e2ee/MlsGroupStateDeletion.kt"
CLEANUP = f"{KDATA}/e2ee/MlsPastEpochSecretCleanup.kt"
RECOV = f"{KDATA}/e2ee/MlsReceiveRecoveryStartup.kt"
REJECT = f"{KDATA}/e2ee/MlsRemoteRejection.kt"
GROUP_REPO = f"{KDATA}/group/OfflineFirstGroupRepository.kt"
CONV_REPO = f"{KDATA}/conversation/OfflineFirstConversationRepository.kt"
DEV_SEC = f"{KDATA}/device/DefaultDeviceSecurityCenter.kt"
DEV_CMP = f"{KDATA}/device/SupabaseMlsDeviceComparisonRepository.kt"
DEV_SRC = f"{KDATA}/device/MlsDeviceDirectorySource.kt"

KOTLIN_PROD_FILES = (
    ADAPTER, SERADAPTER, COORD, SENDER, LEAF_SET, LEAF_STORE, DELETION, CLEANUP,
    RECOV, REJECT, GROUP_REPO, CONV_REPO, DEV_SEC, DEV_CMP, DEV_SRC,
)

SQL_DIR = "supabase/migrations"
SQL_GROUP_MEMBER = f"{SQL_DIR}/20261015120800_group_photos_and_membership_events.sql"
SQL_LIFECYCLE = f"{SQL_DIR}/20261114143610_mls_group_lifecycle.sql"
SQL_ACK = f"{SQL_DIR}/20261114143626_mls_group_welcome_acknowledgements.sql"
SQL_ACCEPT_PRIOR = f"{SQL_DIR}/20261114144144_mls_group_lifecycle_runtime_hardening.sql"
SQL_ACCEPT = f"{SQL_DIR}/20270118131700_mls_group_commit_sequence.sql"
SQL_HANDOFF = f"{SQL_DIR}/20261114173908_mls_account_deletion_handoff.sql"
SQL_SEND = f"{SQL_DIR}/20270118124800_mls_message_attempt_binding.sql"
SQL_COMMIT_PRIOR = f"{SQL_DIR}/20270118125200_mls_message_conflict.sql"
SQL_COMMIT = f"{SQL_DIR}/20270118131700_mls_group_commit_sequence.sql"
# The 20270118125200 definition is retained in HISTORY below as the pre-P04-014 shape; the 20270118131700
# migration replaces `commit_mls_message`, so every live claim has to read that body.
SQL_KP_GET = f"{SQL_DIR}/20270118130000_mls_key_package_lifetime_expiry.sql"
SQL_KP_PUB = f"{SQL_DIR}/20270118130100_mls_key_package_publish_quota.sql"
SQL_KP_STOCK = f"{SQL_DIR}/20270118130300_mls_key_package_stock_count.sql"
SQL_KP_CLAIM = f"{SQL_DIR}/20270118130500_mls_key_package_claim_floor.sql"
SQL_EVENTS = f"{SQL_DIR}/20270118130800_mls_group_commit_welcome_redaction.sql"
SQL_REVOKE = f"{SQL_DIR}/20270118131400_mls_revocation_audit.sql"
SQL_DIR_BOUND = f"{SQL_DIR}/20270118131600_mls_directory_fetch_bound.sql"

SQL_FILES = (
    SQL_GROUP_MEMBER, SQL_LIFECYCLE, SQL_ACK, SQL_ACCEPT, SQL_ACCEPT_PRIOR, SQL_HANDOFF, SQL_SEND,
    SQL_COMMIT, SQL_COMMIT_PRIOR,
    SQL_KP_GET, SQL_KP_PUB, SQL_KP_STOCK, SQL_KP_CLAIM, SQL_EVENTS, SQL_REVOKE, SQL_DIR_BOUND,
)

SHORT_PATHS = {
    Path(p).name: p for p in (
        DOC, ROADMAP, BASELINE, HANDOFF, GATE, SUITE, ADR_0068, ADR_0078, SEC_REQS,
        FS_PCS_DOC, RT_DOC, REV_DOC, REVOKE_GATE, COUNT_CENSUS, RICH_PUSH, STRINGS,
        LIFECYCLE, RECEIVE, SEND, STORAGE, OP_POLICY,
    ) + KOTLIN_PROD_FILES + SQL_FILES
}

MEASURED_KEYS = (
    "production native Remove or Update commit sites",
    "production native Add commit sites advancing the key schedule",
    "production client callers constructing a RemoveDevice or SelfUpdate proposal",
    "MLS group writes inside remove_group_member, leave_group_conversation, and revoke_mls_device",
    "server-side Add-only assumptions blocking a welcomeless Remove or Update commit",
    "winning SQL predicates requiring an active device row on MLS RPCs",
    "active-device predicates in commit_mls_message and send_mls_message",
    "production native outgoing message-creation sites enforcing a post-ratchet digest change",
    "maximum past MLS epochs retained for delayed decryption",
    "native group-deletion tombstone checks keyed on the opaque GroupId",
)

PINS: dict[tuple[str, int, int], str] = {
    (ADAPTER, 31, 31): "public suspend fun propose(request: MlsProposeRequest)",
    (ADAPTER, 132, 141): "public data class RemoveDevice(public val member: MlsMemberRef)",
    (SERADAPTER, 31, 31): "delegate.propose(request)",
    (LIFECYCLE, 236, 236): "if group_is_deleted(host.as_ref(), &group_deletion_tombstone_key(group_id))",
    (LIFECYCLE, 343, 343): ".add_members(&staged_provider, &signing_key, &new_packages)",
    (LIFECYCLE, 849, 849): ".merge_pending_commit(&provider)",
    (LIFECYCLE, 418, 418): "if group_is_deleted(host.as_ref(), &group_deletion_tombstone_key(group_id))",
    (LIFECYCLE, 538, 538): "if group_is_deleted(host.as_ref(), &group_deletion_tombstone_key(group_id))",
    (LIFECYCLE, 1403, 1403): ".process_message(&staged_provider, protocol)",
    (LIFECYCLE, 1451, 1451): ".merge_staged_commit(&staged_provider, *staged_commit)",
    (SQL_GROUP_MEMBER, 501, 505): "delete from public.conversation_participants",
    (SQL_GROUP_MEMBER, 545, 563): "delete from public.conversations where id = p_conversation_id",
    (SQL_HANDOFF, 59, 71): "set created_by = v_replacement",
    (GROUP_REPO, 401, 409): "remote.removeMember(conversationId.value, memberId.value)",
    (GROUP_REPO, 419, 424): "retireGroup(conversationId.value)",
    (GROUP_REPO, 473, 473): "val retired = groupStateDeletion?.deleteConversationGroup(conversationId)",
    (CONV_REPO, 347, 347): "groupStateDeletion?.deleteConversationGroup(id.value)",
    (CONV_REPO, 513, 513): "if (wasGroup) groupStateDeletion?.deleteConversationGroup(conversationId.value)",
    (DELETION, 82, 83): "conversationIdToGroupId(conversationId)?.let { registerGroup(it) }",
    (DELETION, 150, 151): "conversationIdToGroupId(conversationId)?.let { deleteGroupState(it) }",
    (DELETION, 172, 176): "deleteGroupState(groupId.bytes)",
    (DELETION, 278, 281): "val bytes = conversationId.encodeToByteArray()",
    (SQL_LIFECYCLE, 27, 27): "welcome text not null",
    (SQL_LIFECYCLE, 90, 90): "value := encode(uuid_send(gen_random_uuid()), 'base64')",
    (RECEIVE, 392, 394): ".delete_past_epoch_secrets(&provider, self.operational_policy.past_epoch_cleanup())",
    (RECEIVE, 418, 424): ".delete(provider.storage())",
    (RECOV, 302, 302): "if (!maintenance.registerGroup(groupId))",
    (CLEANUP, 133, 133): "val allowed = groupStateDeletion?.registerGroup(groupId) ?: true",
    (SQL_REVOKE, 259, 278): "set lifecycle = 'revoked'",
    (SQL_REVOKE, 283, 287): "it does not evict the device from an MLS",
    (STRINGS, 301, 301): "It is not removed from encrypted conversations it has already joined",
    (DEV_SEC, 56, 58): "groupStateDeletion?.revokeDevice(current)",
    (DEV_SEC, 145, 153): "source.revokeDeviceAttempt(deviceId = deviceId, keyVersion = keyVersion)",
    (DEV_CMP, 40, 45): "groupStateDeletion?.revokeDevice(currentDevice)",
    (SQL_ACCEPT, 148, 148): "and d.lifecycle = 'active'",
    (SQL_ACCEPT, 240, 240): "and d.lifecycle = 'active'",
    (SQL_ACK, 68, 68): "and d.lifecycle = 'active'",
    (SQL_KP_GET, 63, 63): "where d.lifecycle = 'active'",
    (SQL_KP_STOCK, 49, 49): "and d.lifecycle = 'active'",
    (SQL_KP_PUB, 48, 48): "and d.lifecycle in ('pending_approval', 'active')",
    (SQL_COMMIT, 682, 682): "raise exception 'mls_message_conflict' using errcode = 'EM027'",
    (SQL_COMMIT, 727, 727): "raise exception 'mls_message_conflict' using errcode = 'EM027'",
    (SQL_SEND, 222, 222): "envelope_sender_device := convert_from(",
    (SQL_COMMIT, 558, 558): "envelope_sender_device := convert_from(",
    (SQL_EVENTS, 75, 91): "from public.mls_devices d",
    (SQL_DIR_BOUND, 150, 160): "join public.mls_devices d on d.user_id = cp.user_id",
    (LEAF_SET, 91, 91): "val active = current.values.filter { it.lifecycle == DeviceLifecycle.Active }",
    (LEAF_SET, 108, 116): "committed == it.leaves",
    (COORD, 276, 276): "if (!synchronizeAcceptedEventsLocked(conversationId))",
    (COORD, 222, 222): "own.binding.signingKeyFingerprint != fingerprint",
    (COORD, 267, 267): "if (own?.lifecycle != DeviceLifecycle.Active)",
    (COORD, 372, 372): "group.welcomes.size != 1",
    (COORD, 552, 552): "resolveCommittedLeafSet(",
    (COORD, 601, 601): "!refreshed.hasCredentialReview()",
    (SENDER, 418, 418): "MlsOutgoingCommitResult.GroupUnresolved",
    (SENDER, 432, 432): "MlsOutgoingCommitResult.CredentialChangeBlocked",
    (SENDER, 555, 555): "if (candidate.epoch != conversation.checkpoint.epoch)",
    (SENDER, 932, 932): "suspend fun submit(",
    (SEND, 1119, 1119): "group.past_epoch_deletion_policy()",
    (SEND, 1181, 1181): "group.create_message(&provider, &signer, plaintext.0.as_slice())",
    (SEND, 1198, 1198): "if pre_digest == post_digest",
    (OP_POLICY, 16, 22): "const MAX_PAST_EPOCHS: usize = 5;",
    (OP_POLICY, 78, 86): "PastEpochDeletionPolicy::KeepAll",
    (STORAGE, 860, 865): "fn delete_group_epoch_secrets",
    (STORAGE, 899, 910): "fn delete_encryption_epoch_key_pairs",
    (LEAF_STORE, 78, 78): "MAX_RETAINED_PAST_EPOCHS: Long = 5L",
    (REJECT, 173, 173): 'CommitEpochConflict("commit_mls_message", "EM020"',
}

HOPS: tuple[tuple[int, str, str, str], ...] = (
    (1, "The typed self-update caller now exists; member removal still has no caller", ADAPTER, "public data object SelfUpdate : MlsProposalIntent"),
    (2, "Native key-schedule transitions now include SelfUpdate, but not Remove", LIFECYCLE, ".add_members(&staged_provider, &signing_key, &new_packages)"),
    (3, "Membership removal and voluntary leave stop at the participant table", SQL_GROUP_MEMBER, "create or replace function public.remove_group_member("),
    (4, "Local retirement keys on the 36-byte conversation UUID", DELETION, "conversationId.encodeToByteArray()"),
    (5, "Device revocation stops at `mls_devices`", SQL_REVOKE, "create or replace function public.revoke_mls_device("),
    (6, "Honest-sender deadlock and Add-before-checkpoint ordering", LEAF_SET, "committed == it.leaves"),
    (7, "Suspected compromise blocks sends without rotating leaf material", SENDER, "MlsOutgoingCommitResult.CredentialChangeBlocked"),
    (9, "Single native encryption entry with mandatory ratchet advance", SEND, "if pre_digest == post_digest"),
    (8, "Two server-side Add-only assumptions block welcomeless commits", SQL_ACCEPT, "or p_welcome is null"),
    (10, "Canonical replay identity and bounded past-epoch retention", SQL_COMMIT, "saved.epoch is distinct from p_mls_epoch"),
)

NATIVE_REMOVE_UPDATE_RE = re.compile(
    r"\.\s*(?:remove_members|propose_remove_member|propose_remove_member_by_credential|"
    r"self_update|propose_self_update|commit_to_pending_proposals|leave_group|self_remove)\s*\(|"
    r"\bfn\s+self_update_group\s*\("
)
CLIENT_REMOVE_UPDATE_RE = re.compile(
    r"\.\s*propose\s*\(|\bMlsProposalIntent\s*\.\s*(?:RemoveDevice|SelfUpdate)\b|\bRemoveDevice\s*\("
)
SQL_MLS_GROUP_DML_RE = re.compile(
    r"\b(?:insert\s+into|update|delete\s+from)\s+public\.mls_"
    r"(?:conversation_groups|group_commit_events|group_commit_acknowledgements|messages|key_packages)\b",
    re.I,
)
ACTIVE_LIFECYCLE_FUNCS = (
    "accept_mls_group_commit",
    "acknowledge_mls_group_commit",
    "get_mls_key_packages",
    "get_mls_key_package_stock",
    "claim_mls_key_package",
    "get_mls_group_commit_events",
    "get_mls_conversation_devices",
    "get_or_create_mls_group",
)

NEG_WORDS = re.compile(
    r"\b(?:no|not|never|neither|nor|none|nothing|nobody|zero|0|without|absent|missing|lacks?|omits?|"
    r"fails?|refuses?|blocks?|forbids?|defer(?:s|red)?|until|before|requires?|must|open)\b",
    re.I,
)
CONTRAST_WORDS = re.compile(r"\b(?:but|however|yet|instead|whereas|although|though)\b", re.I)

OVERREACH: tuple[tuple[re.Pattern[str], str], ...] = (
    (
        re.compile(r"\bP04-010\s+(?:is|was|stands)\s+(?:now\s+)?(?:closed|complete|completed|implemented|satisfied|done)\b", re.I),
        "claims P04-010 is closed or implemented while the rotation triggers measure zero",
    ),
    (
        re.compile(
            r"\b(?:remove_group_member|leave_group_conversation|revoke_mls_device)\b[^.!?;]{0,90}"
            r"\b(?:evicts?|removes?\s+(?:the\s+|a\s+)?(?:revoked\s+|target\s+)?leaf|"
            r"excludes?\s+(?:the\s+|a\s+)?leaf|rotates?\s+(?:the\s+)?(?:group|epoch|key\s+schedule)|"
            r"commits?\s+a\s+Remove)\b",
            re.I,
        ),
        "claims a membership-removal or device-revocation RPC evicts a leaf or rotates the MLS epoch",
    ),
    (
        re.compile(
            r"\b(?:performs?|schedules?|runs?|executes?|ships?|provides?|achieves?|guarantees?)\s+"
            r"(?:an?\s+|automatic\s+|periodic\s+|7-day\s+|seven-day\s+|full\s+)?"
            r"(?:MLS\s+)?(?:self[- ]update|post-compromise\s+security|PCS)\b",
            re.I,
        ),
        "claims the shipped tree performs self-update rotation or achieves post-compromise security",
    ),
    (
        re.compile(
            r"\bdeleteConversationGroup\b[^.!?;]{0,80}"
            r"\b(?:erases?|deletes?|wipes?|tombstones?)\s+(?:the\s+|an\s+)?opaque\s+(?:native\s+)?(?:OpenMLS\s+)?(?:group|GroupId)\b",
            re.I,
        ),
        "claims deleteConversationGroup erases the opaque native GroupId despite the 36-byte UUID encoding",
    ),
    (
        re.compile(
            r"\b(?:commit_mls_message|send_mls_message)\b[^.!?;]{0,90}"
            r"\b(?:verifies|enforces|requires|checks)\s+(?:that\s+)?(?:the\s+)?(?:sending\s+|sender\s+)?device\s+"
            r"(?:row\s+)?(?:is\s+active|lifecycle\s*=\s*'active')\b",
            re.I,
        ),
        "claims commit_mls_message or send_mls_message enforces an active mls_devices row",
    ),
)

CITE_RE = re.compile(
    r"`(?:(?P<file>[A-Za-z0-9_./-]+\.(?:kt|rs|sql|md|xml|py|sh)))?:(?P<a>\d+)(?:-(?P<b>\d+))?`"
)


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def rust_test_spans(text: str) -> list[tuple[int, int]]:
    spans: list[tuple[int, int]] = []
    for match in re.finditer(r"#\[cfg\(test\)\]\s*(?:\n\s*)*(?:pub(?:\([^)]*\))?\s+)?mod\s+\w+\s*\{", text):
        depth, idx = 1, match.end()
        in_str = False
        esc = False
        while idx < len(text) and depth > 0:
            ch = text[idx]
            if in_str:
                if esc:
                    esc = False
                elif ch == "\\":
                    esc = True
                elif ch == '"':
                    in_str = False
            else:
                if ch == '"':
                    in_str = True
                elif ch == "{":
                    depth += 1
                elif ch == "}":
                    depth -= 1
            idx += 1
        spans.append((match.start(), idx))
    return spans


def strip_c_strings_and_comments(text: str, blank_ranges: list[tuple[int, int]] | None = None) -> str:
    chars = list(text)
    if blank_ranges:
        for start, stop in blank_ranges:
            for idx in range(start, min(stop, len(chars))):
                if chars[idx] != "\n":
                    chars[idx] = " "
    out: list[str] = []
    i, n = 0, len(chars)
    while i < n:
        ch = chars[i]
        nxt = chars[i + 1] if i + 1 < n else ""
        if ch == "/" and nxt == "/":
            while i < n and chars[i] != "\n":
                out.append(" ")
                i += 1
            continue
        if ch == "/" and nxt == "*":
            out.append(" ")
            out.append(" ")
            i += 2
            while i < n and not (chars[i] == "*" and i + 1 < n and chars[i + 1] == "/"):
                out.append("\n" if chars[i] == "\n" else " ")
                i += 1
            if i < n:
                out.append(" ")
                out.append(" ")
                i += 2
            continue
        if ch == '"':
            out.append('"')
            i += 1
            while i < n:
                if chars[i] == "\\" and i + 1 < n:
                    out.append(" ")
                    out.append(" ")
                    i += 2
                    continue
                if chars[i] == '"':
                    out.append('"')
                    i += 1
                    break
                out.append("\n" if chars[i] == "\n" else " ")
                i += 1
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def clean_rust(text: str) -> str:
    return strip_c_strings_and_comments(text, rust_test_spans(text))


def clean_kotlin(text: str) -> str:
    return strip_c_strings_and_comments(text)


def strip_sql_comments(text: str) -> str:
    out: list[str] = []
    i, n = 0, len(text)
    in_sq = False
    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if in_sq:
            out.append(ch)
            if ch == "'" and nxt == "'":
                out.append(nxt)
                i += 2
                continue
            if ch == "'":
                in_sq = False
            i += 1
            continue
        if ch == "'":
            in_sq = True
            out.append(ch)
            i += 1
            continue
        if ch == "-" and nxt == "-":
            while i < n and text[i] != "\n":
                out.append(" ")
                i += 1
            continue
        if ch == "/" and nxt == "*":
            out.append("  ")
            i += 2
            while i < n and not (text[i] == "*" and i + 1 < n and text[i + 1] == "/"):
                out.append("\n" if text[i] == "\n" else " ")
                i += 1
            if i < n:
                out.append("  ")
                i += 2
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def winning_sql_functions(root: Path) -> dict[str, str]:
    winners: dict[str, str] = {}
    sql_dir = root / SQL_DIR
    paths = sorted(sql_dir.glob("*.sql")) if sql_dir.is_dir() else []
    func_re = re.compile(
        r"create\s+or\s+replace\s+function\s+public\.(\w+)\s*\(.*?\).*?as\s+(?P<tag>\$\w*\$)(?P<body>.*?)(?P=tag)",
        re.I | re.S,
    )
    for path in paths:
        cleaned = strip_sql_comments(read(path))
        for match in func_re.finditer(cleaned):
            winners[match.group(1).lower()] = match.group("body")
    return winners


def all_sql_cleaned(root: Path) -> str:
    sql_dir = root / SQL_DIR
    if not sql_dir.is_dir():
        return ""
    return "\n".join(strip_sql_comments(read(p)) for p in sorted(sql_dir.glob("*.sql")))


def rust_sources(root: Path) -> list[Path]:
    src = root / NATIVE_DIR
    return sorted(src.glob("*.rs")) if src.is_dir() else []


def enclosing_brace_block(text: str, pos: int) -> str:
    fn_hits = list(re.finditer(r"\bfn\s+\w+[^{]*\{", text[:pos]))
    if not fn_hits:
        return ""
    brace_open = fn_hits[-1].end() - 1
    depth, idx = 1, brace_open + 1
    while idx < len(text) and depth > 0:
        if text[idx] == "{":
            depth += 1
        elif text[idx] == "}":
            depth -= 1
        idx += 1
    return text[brace_open:idx] if idx > pos else ""


def count_create_message_sites(root: Path) -> tuple[int, int]:
    total = 0
    guarded = 0
    for path in rust_sources(root):
        cleaned = clean_rust(read(path))
        for match in re.finditer(r"\.\s*create_message\s*\(", cleaned):
            total += 1
            body = enclosing_brace_block(cleaned, match.start())
            if (
                re.search(r"if\s+pre_digest\s*==\s*post_digest\b", body)
                and "past_epoch_deletion_policy()" in body
            ):
                guarded += 1
    return total, guarded


def measured(root: Path) -> dict[str, int]:
    native_remove_update = 0
    native_add = 0
    tombstone_checks = 0
    for path in rust_sources(root):
        cleaned = clean_rust(read(path))
        native_remove_update += len(NATIVE_REMOVE_UPDATE_RE.findall(cleaned))
        native_add += len(re.findall(r"\.\s*add_members\s*\(", cleaned))
        tombstone_checks += len(re.findall(r"\bif\s+group_is_deleted\s*\(", cleaned))

    client_callers = 0
    for rel in KOTLIN_PROD_FILES:
        if rel in (ADAPTER, SERADAPTER):
            continue
        cleaned = clean_kotlin(read(root / rel))
        client_callers += len(CLIENT_REMOVE_UPDATE_RE.findall(cleaned))

    funcs = winning_sql_functions(root)
    mls_group_writes = 0
    for fname in ("remove_group_member", "leave_group_conversation", "revoke_mls_device"):
        mls_group_writes += len(SQL_MLS_GROUP_DML_RE.findall(funcs.get(fname, "")))

    sql_all = all_sql_cleaned(root)
    accept_body = funcs.get("accept_mls_group_commit", "")
    # P04-014 dropped `mls_group_commit_events_welcome_nonempty` in favour of `..._welcome_bounded`
    # (`20270118131700_mls_group_commit_sequence.sql:32-37`) so a self-update or Remove can carry an empty
    # Welcome. The blocker fell; what survives is the surrogate: the column is still `not null`, so an empty
    # welcome is expressible but a missing one is not, and the page must say exactly that.
    has_welcome_check = bool(
        re.search(
            r"constraint\s+mls_group_commit_events_welcome_nonempty\s+check\s*\(\s*welcome\s*<>\s*''",
            sql_all,
            re.I,
        )
        and not re.search(
            r"drop\s+constraint\s+(?:if\s+exists\s+)?mls_group_commit_events_welcome_nonempty\b",
            sql_all,
            re.I,
        )
    )
    welcome_still_not_null = bool(
        re.search(r"\bwelcome\s+text\s+not\s+null\b", sql_all, re.I)
        and not re.search(r"alter\s+column\s+welcome\s+drop\s+not\s+null", sql_all, re.I)
    )
    rejects_blank_welcome = bool(
        re.search(r"p_welcome\s+is\s+null\s+or\s+p_welcome\s*=\s*''", accept_body, re.I)
    )
    additive_only_leaf = bool(
        re.search(
            r"set\s+leaf_count\s*=\s*leaf_count\s*\+\s*coalesce\s*\(\s*array_length\s*\(\s*p_key_packages\s*,\s*1\s*\)\s*,\s*0\s*\)",
            accept_body,
            re.I,
        )
        and not re.search(r"\bleaf_count\s*-", sql_all, re.I)
    )
    server_blockers = int(welcome_still_not_null) + int(rejects_blank_welcome) + int(additive_only_leaf)

    active_preds = sum(
        len(re.findall(r"\blifecycle\s*=\s*'active'", funcs.get(fname, ""), re.I))
        for fname in ACTIVE_LIFECYCLE_FUNCS
    )

    msg_active_preds = sum(
        len(re.findall(r"\bmls_devices\b|\blifecycle\s*=\s*'active'", funcs.get(fname, ""), re.I))
        for fname in ("commit_mls_message", "send_mls_message")
    )

    _, guarded_creates = count_create_message_sites(root)

    pol_clean = clean_rust(read(root / OP_POLICY))
    m_epochs = re.search(r"\bconst\s+MAX_PAST_EPOCHS\s*:\s*usize\s*=\s*(\d+)\s*;", pol_clean)
    max_epochs = int(m_epochs.group(1)) if m_epochs else -1

    values = (
        native_remove_update,
        native_add,
        client_callers,
        mls_group_writes,
        server_blockers,
        active_preds,
        msg_active_preds,
        guarded_creates,
        max_epochs,
        tombstone_checks,
    )
    return dict(zip(MEASURED_KEYS, values))


def parse_measured(raw: str) -> dict[str, int] | None:
    lines = raw.split("\n")
    try:
        start = next(idx for idx, line in enumerate(lines) if line.startswith("MEASURED:"))
    except StopIteration:
        return None
    stop = start + 1
    while stop < len(lines) and lines[stop].strip():
        stop += 1
    joined = " ".join(line.strip() for line in lines[start:stop])
    if not joined.endswith("."):
        return None
    body = joined[len("MEASURED:"): -1].strip()
    if not body:
        return None
    parsed: dict[str, int] = {}
    for entry in body.split(";"):
        piece = entry.strip()
        if "=" not in piece:
            return None
        key, raw_val = piece.split("=", 1)
        key = " ".join(key.split())
        raw_val = raw_val.strip()
        if not re.fullmatch(r"-?\d+", raw_val) or key in parsed:
            return None
        parsed[key] = int(raw_val)
    return parsed


def resolve_doc_path(token: str) -> str | None:
    if token in SHORT_PATHS:
        return SHORT_PATHS[token]
    if "/" in token:
        return token
    return None


def extract_cites(raw: str) -> tuple[list[tuple[int, str, int, int]], list[str]]:
    cites: list[tuple[int, str, int, int]] = []
    errors: list[str] = []
    for lineno, line in enumerate(raw.split("\n"), 1):
        current: str | None = None
        for match in CITE_RE.finditer(line):
            file_tok = match.group("file")
            if file_tok is not None:
                resolved = resolve_doc_path(file_tok)
                if resolved is None:
                    errors.append(f"F4: line {lineno} cites unknown file `{file_tok}`")
                    current = None
                    continue
                current = resolved
            elif current is None:
                errors.append(
                    f"F4: line {lineno} carries orphan bare cite {match.group(0)} with no file named earlier on the line"
                )
                continue
            a = int(match.group("a"))
            b = int(match.group("b") or a)
            cites.append((lineno, current, a, b))
    return cites, errors


def is_negated(sentence: str, match: re.Match[str]) -> bool:
    before = sentence[: match.start()]
    contrasts = list(CONTRAST_WORDS.finditer(before))
    if contrasts:
        before = before[contrasts[-1].end():]
    tail = before[-95:]
    if NEG_WORDS.search(tail):
        return True
    span = match.group(0)
    if NEG_WORDS.search(span):
        return True
    return False


def prose_only(raw: str) -> str:
    kept: list[str] = []
    in_meas = False
    for line in raw.split("\n"):
        if line.startswith("MEASURED:"):
            in_meas = True
            continue
        if in_meas:
            if not line.strip():
                in_meas = False
            continue
        if line.startswith(("#", "|")):
            continue
        kept.append(line)
    return "\n".join(kept)


def rust_test_count(root: Path) -> int:
    return sum(len(re.findall(r"#\[test\]", read(path))) for path in rust_sources(root))


def kotlin_method_body(text: str, signature_needle: str) -> str:
    idx = text.find(signature_needle)
    if idx < 0:
        return ""
    brace = text.find("{", idx)
    if brace < 0:
        return ""
    depth, pos = 1, brace + 1
    while pos < len(text) and depth > 0:
        if text[pos] == "{":
            depth += 1
        elif text[pos] == "}":
            depth -= 1
        pos += 1
    return text[brace:pos]


def findings(root: Path) -> list[str]:
    out: list[str] = []
    doc_path = root / DOC
    if not doc_path.is_file():
        return [f"F1: missing security page {DOC}"]
    raw = read(doc_path)
    lines = raw.split("\n")
    flat_nostar = " ".join(raw.replace("*", "").split())

    # F1 — identity, verbatim demand + acceptance, sections, line widths, and non-claims.
    box_line = next((line for line in lines if line.startswith("**Box:**")), "")
    if not box_line:
        out.append("F1: missing `**Box:**` header line on the security page")
    elif BOX not in box_line:
        out.append(f"F1: `**Box:**` line does not name {BOX}: {box_line[:80]!r}")
    elif re.search(r"\bclosed by measurement\b", box_line, re.I) and re.search(r"\bleft open\b", box_line, re.I):
        out.append("F1: `**Box:**` line says the box is both closed and left open")

    roadmap = read(root / ROADMAP)
    rm_lines = roadmap.split("\n")
    item_idx = next(
        (idx for idx, line in enumerate(rm_lines) if f"**{BOX}" in line and line.lstrip().startswith("- [")),
        -1,
    )
    item_line = rm_lines[item_idx] if item_idx >= 0 else ""
    if not item_line:
        out.append(f"F1: {BOX} is missing from {ROADMAP}")
    else:
        demand, _, acceptance = item_line.partition("**Acceptance:**")
        demand = re.sub(rf"^\s*-\s*\[[ xX]\]\s*\*\*{BOX}[^*]*\*\*\s*", "", demand)
        for part, label in ((demand, "the roadmap demand"), (acceptance, "the acceptance clause")):
            needle = " ".join(part.replace("*", "").split())
            if needle and needle not in flat_nostar:
                out.append(f"F1: the page does not quote {label} verbatim ({needle[:90]!r})")

    if len(re.findall(r"^## [1-6]\.\s+\S", raw, re.M)) < 6:
        out.append("F1: the page must keep all six numbered sections (§1 overview through §6 verdicts)")
    if re.search(r"\b(?:TODO|TBD|FIXME|placeholder)\b", raw):
        out.append("F1: the page carries a TODO/TBD/FIXME/placeholder marker")
    if any(line.lstrip().startswith("```") for line in lines):
        out.append("F1: fenced code block found on the page; keep facts in prose, tables, and MEASURED")

    in_meas = False
    for lineno, line in enumerate(lines, 1):
        if line.startswith("MEASURED:"):
            in_meas = True
        elif in_meas and not line.strip():
            in_meas = False
        if line.startswith("|"):
            continue
        if in_meas and len(line) > 104:
            out.append(f"F1: MEASURED line {lineno} is {len(line)} cols (limit 104)")
        elif len(line) > 118:
            out.append(f"F1: prose line {lineno} is {len(line)} cols (limit 118)")

    non_claims = raw.partition("**What is deliberately not claimed.**")[2]
    if not non_claims:
        out.append("F1: missing `**What is deliberately not claimed.**` block")
    elif len(re.findall(r"^- ", non_claims, re.M)) < 4:
        out.append("F1: `**What is deliberately not claimed.**` must list at least four non-claim bullets")

    # F2 — recompute all ten MEASURED figures directly from source.
    got = measured(root)
    stated = parse_measured(raw)
    if stated is None:
        out.append("F2: missing or unparsable `MEASURED:` block on the page")
    else:
        missing = sorted(set(MEASURED_KEYS) - set(stated))
        extra = sorted(set(stated) - set(MEASURED_KEYS))
        if missing or extra:
            out.append(f"F2: MEASURED key mismatch (missing={missing}, unexpected={extra})")
        for key, val in stated.items():
            if key in got and got[key] != val:
                out.append(f"F2: `{key}` is {val} on the page but the tree measures {got[key]}")

    # F3 — bidirectional checkbox and second-clause status rule.
    total_creates, guarded_creates = count_create_message_sites(root)
    funcs = winning_sql_functions(root)
    # P04-014 retired the DS epoch cursor on purpose: `p_mls_epoch` is now an authenticated-envelope claim,
    # not Delivery Service truth, so `p_mls_epoch <> current_epoch` / EM020 no longer exists in the winner.
    # Requiring it kept this box's `**Holds**` tied to a gate the tree deliberately deleted. The ledger's real
    # non-reuse contribution is the byte-exact retry identity below plus the client's own epoch checkpoint.
    commit_body = funcs.get("commit_mls_message", "")
    ledger_replay_ok = bool(
        re.search(r"saved\.epoch\s+is\s+distinct\s+from\s+p_mls_epoch", commit_body, re.I)
        and commit_body.count("'EM027'") >= 2
        and "current_epoch" not in commit_body
    )
    client_checkpoint_ok = bool(
        re.search(
            r"if\s*\(\s*candidate\.epoch\s*!=\s*conversation\.checkpoint\.epoch\s*\)",
            clean_kotlin(read(root / SENDER)),
        )
    )
    non_reuse_ok = (
        total_creates == 1
        and guarded_creates == 1
        and 0 <= got[MEASURED_KEYS[8]] <= 5
        and ledger_replay_ok
        and client_checkpoint_ok
    )
    first_half_landed = (
        got[MEASURED_KEYS[0]] >= 1
        and got[MEASURED_KEYS[2]] >= 1
        and got[MEASURED_KEYS[4]] == 0
    )
    ticked = bool(re.match(r"^\s*-\s*\[[xX]\]", item_line))
    says_open = bool(re.search(r"\bleft open on purpose\b", box_line, re.I) and "does not tick it" in box_line)

    if ticked and not (first_half_landed and non_reuse_ok):
        out.append(
            f"F3: {BOX} is ticked `[x]` on {ROADMAP} while rotation gaps remain or non-reuse broke "
            f"(native_remove_update={got[MEASURED_KEYS[0]]}, client_callers={got[MEASURED_KEYS[2]]}, "
            f"server_add_only={got[MEASURED_KEYS[4]]}, non_reuse_ok={non_reuse_ok})"
        )
    if first_half_landed and non_reuse_ok and (not ticked or says_open):
        out.append(
            f"F3: Remove/SelfUpdate producers and welcomeless commit support are all non-zero while {BOX} "
            "or its `**Box:**` line still declares the box left open on purpose; re-verify and close together"
        )
    if not first_half_landed and not says_open:
        out.append(
            f"F3: {BOX}'s rotation triggers are still absent, so `**Box:**` must state `left open on purpose` "
            "and `does not tick it`"
        )
    if not non_reuse_ok and re.search(r"\*\*Old secrets not reused for new messages\*\*[^\n]*\*\*Holds\*\*", raw):
        out.append(
            "F3: §1 still marks the second acceptance clause `**Holds**` after a secret-non-reuse fence broke "
            f"(total_creates={total_creates}, guarded_creates={guarded_creates}, "
            f"max_past_epochs={got[MEASURED_KEYS[8]]}, ledger_replay_ok={ledger_replay_ok}, "
            f"client_checkpoint_ok={client_checkpoint_ok})"
        )

    # F4 — resolve every cite, verify all source PINS, and check all 10 numbered hops.
    cites, cite_errors = extract_cites(raw)
    out.extend(cite_errors)
    cited_spans: dict[str, list[tuple[int, int]]] = {}
    file_cache: dict[str, list[str]] = {}
    for lineno, rel, a, b in cites:
        cited_spans.setdefault(rel, []).append((a, b))
        target = root / rel
        if not target.is_file():
            out.append(f"F4: line {lineno} cites missing file `{rel}`")
            continue
        src_lines = file_cache.setdefault(rel, read(target).split("\n"))
        if a < 1 or b < a or b > len(src_lines):
            out.append(f"F4: line {lineno} cite `{rel}:{a}-{b}` falls outside file length {len(src_lines)}")
            continue
        snippet = "\n".join(src_lines[a - 1: b])
        if not snippet.strip():
            out.append(f"F4: line {lineno} cite `{rel}:{a}-{b}` lands on blank line(s)")

    for (rel, a, b), needle in PINS.items():
        label = f"{Path(rel).name}:{a}" if a == b else f"{Path(rel).name}:{a}-{b}"
        spans = cited_spans.get(rel, [])
        if not any(ca <= a and b <= cb for ca, cb in spans):
            out.append(f"F4: the page no longer cites pinned witness `{label}`")
            continue
        src_lines = file_cache.setdefault(rel, read(root / rel).split("\n"))
        if b > len(src_lines) or needle not in "\n".join(src_lines[a - 1: b]):
            out.append(f"F4: pinned source `{label}` no longer carries `{needle}`")

    for num, heading_prefix, rel, src_needle in HOPS:
        if not re.search(rf"^{num}\.\s+\*\*{re.escape(heading_prefix)}", raw, re.M):
            out.append(f"F4: chain hop {num} (`{heading_prefix}`) is missing from §2/§3")
        if src_needle not in read(root / rel):
            out.append(f"F4: chain hop {num}'s anchor `{src_needle}` disappeared from `{rel}`")

    # F5 — cross-layer coherence checks.
    adapter_clean = clean_kotlin(read(root / ADAPTER))
    for intent in ("data class AddDevice", "data class RemoveDevice", "data object SelfUpdate"):
        if intent not in adapter_clean:
            out.append(f"F5: {ADAPTER} lost `{intent}`")
    if "delegate.propose(request)" not in clean_kotlin(read(root / SERADAPTER)):
        out.append(f"F5: {SERADAPTER} no longer delegates `propose(request)`")

    leaf_clean = clean_kotlin(read(root / LEAF_SET))
    if "it.lifecycle == DeviceLifecycle.Active" not in leaf_clean or "committed == it.leaves" not in leaf_clean:
        out.append(f"F5: {LEAF_SET} weakened the active-only exact committed-leaf equality check")
    coord_clean = clean_kotlin(read(root / COORD))
    if "resolveCommittedLeafSet(" not in coord_clean or "group.welcomes.size != 1" not in coord_clean:
        out.append(f"F5: {COORD} changed `resolveCommittedLeafSet` or `group.welcomes.size != 1` without updating hop 6/8")

    del_clean = clean_kotlin(read(root / DELETION))
    has_utf8_conv_key = bool(
        re.search(
            r"fun\s+conversationIdToGroupId\s*\([^)]*\)\s*:\s*ByteArray\?\s*\{[^}]*conversationId\.encodeToByteArray\(\)",
            del_clean,
            re.S,
        )
    )
    if not has_utf8_conv_key and "36-byte conversation UUID" in " ".join(raw.split()):
        out.append(
            f"F5: {DELETION} no longer encodes the 36-byte conversation UUID in `conversationIdToGroupId`; "
            "rewrite hop 4 and the non-claim instead of retaining a fixed bug"
        )

    flat = " ".join(raw.split())
    lif_clean = clean_rust(read(root / LIFECYCLE))
    # A `self_removed()` call is only a retirement branch if it is not the shipped
    # `inspect_staged_commit` refusal (WrongGroup). That one call predates this rule and
    # is exactly what the page's zero means: no branch retires local group state.
    if "**0** `self_removed`" in flat:
        for sm in re.finditer(r"\.\s*self_removed\s*\(", lif_clean):
            if "WrongGroup" not in lif_clean[sm.start(): sm.start() + 320]:
                out.append(
                    f"F5: {LIFECYCLE} gained a `self_removed()` handler while hop 2 still counts 0"
                )
                break

    sender_clean = clean_kotlin(read(root / SENDER))
    submit_body = kotlin_method_body(sender_clean, "suspend fun submit(")
    if not submit_body:
        out.append(f"F5: could not locate `suspend fun submit(` in {SENDER}")
    elif re.search(r"\bnative\s*\.\s*prepare\s*\(", submit_body):
        out.append(f"F5: {SENDER} `submit()` calls `native.prepare(`; retry path must never re-encrypt")

    if total_creates != guarded_creates:
        out.append(
            f"F5: found {total_creates} production `.create_message(` call(s) but only {guarded_creates} "
            "enforce both `past_epoch_deletion_policy()` and `if pre_digest == post_digest`"
        )

    pol_clean = clean_rust(read(root / OP_POLICY))
    for req_token, desc in (
        ("return Err(MlsOperationalConfigError::KeepAllForbidden)", "KeepAll rejection"),
        ("return Err(MlsOperationalConfigError::MaxEpochsIsUnbounded)", "usize::MAX rejection"),
        ("const SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE: u32 = 32;", "32-generation out-of-order tolerance"),
        ("const SENDER_RATCHET_MAX_FORWARD_DISTANCE: u32 = 1_000;", "1000-generation forward distance"),
        ("const PAST_EPOCH_CLEANUP_AGE: Duration = Duration::from_secs(7 * 24 * 60 * 60);", "7-day cleanup age"),
    ):
        if req_token not in pol_clean:
            out.append(f"F5: {OP_POLICY} lost {desc} (`{req_token}`)")

    leaf_store_clean = clean_kotlin(read(root / LEAF_STORE))
    m_kt_epoch = re.search(r"\bconst\s+val\s+MAX_RETAINED_PAST_EPOCHS\s*:\s*Long\s*=\s*(\d+)L\b", leaf_store_clean)
    if not m_kt_epoch or int(m_kt_epoch.group(1)) != got[MEASURED_KEYS[8]]:
        out.append(
            f"F5: {LEAF_STORE} MAX_RETAINED_PAST_EPOCHS does not match {OP_POLICY} MAX_PAST_EPOCHS "
            f"({got[MEASURED_KEYS[8]]})"
        )

    pub_body = funcs.get("publish_mls_key_package", "")
    if not re.search(r"lifecycle\s+in\s*\(\s*'pending_approval'\s*,\s*'active'\s*\)", pub_body, re.I) or "'EE022'" not in pub_body:
        out.append("F5: winning `publish_mls_key_package` lost its `lifecycle in ('pending_approval', 'active')` EE022 guard")
    events_body = funcs.get("get_mls_group_commit_events", "")
    if re.search(r"\blifecycle\s*=\s*'active'", events_body, re.I):
        out.append("F5: `get_mls_group_commit_events` gained an active-device filter; update hop 5's account-scope statement")
    if "It is not removed from encrypted conversations it has already joined" not in read(root / STRINGS):
        out.append(f"F5: {STRINGS} changed the P03-098 non-eviction revoke copy cited in hop 5")

    # F6 — negation-aware overreach checks.
    for sentence in re.split(r"(?<=[.!?])\s+|\n\n+", prose_only(raw)):
        compact = " ".join(sentence.replace("*", "").split())
        if not compact:
            continue
        for pattern, reason in OVERREACH:
            hit = pattern.search(compact)
            if hit and not is_negated(compact, hit):
                out.append(f"F6: overreach ({reason}) in sentence: {compact[:110]!r}")

    # F7 — deployment read markers, verification layers, recorded quotes, and registrations.
    flat = " ".join(raw.split())
    for marker, why in (
        ("2026-11-17", "date of the deployment read"),
        ("`select`-only", "read-only query discipline"),
        ("`wflcfgmqwymgqnuuxwqc`", "Supabase project ref"),
        ("15 public functions", "function inventory verified live"),
        ("39 validated constraints", "constraint inventory verified live"),
        ("26 columns", "column inventory verified live"),
        ("`mls_group_commit_events_welcome_bounded`", "welcomeless-commit schema shape"),
        ("`EM027`", "live message-conflict code"),
        ("**0** `last_resort` columns", "last-resort column absence"),
    ):
        if marker not in flat:
            out.append(f"F7: deployment read is missing {why} ({marker})")

    if re.search(r"\blast_resort\b\s+(?:boolean|bool|timestamptz)", all_sql_cleaned(root), re.I):
        out.append("F7: migrations now define a `last_resort` column while §1/§4 still state **0** `last_resort` columns")

    layer_sec = raw.partition("**Layer status.**")[2].partition("**What is deliberately not claimed.**")[0]
    if not layer_sec:
        out.append("F7: missing `**Layer status.**` section")
    else:
        for layer in ("gradle", "cargo", "unit-test", "device", "probe"):
            m_layer = re.search(rf"^- `{layer}`:\s*(.+?)(?=^\- `|\Z)", layer_sec, re.M | re.S)
            if not m_layer:
                out.append(f"F7: `**Layer status.**` carries no verdict for `{layer}`")
                continue
            verdict = " ".join(m_layer.group(1).split())
            first_clause = verdict.split(".", 1)[0]
            not_run = bool(re.search(r"\bnot run\b", first_clause, re.I))
            if not not_run and not re.search(r"\b20\d\d-\d\d-\d\d\b", first_clause):
                out.append(f"F7: `{layer}` verdict reads as a run without an ISO date: {first_clause[:90]!r}")

        gradle_quote = "TOTAL 584 tests 0 failed 0 errors 0 skipped (76 classes)"
        if gradle_quote not in layer_sec:
            out.append("F7: `gradle` layer no longer quotes the recorded JVM baseline run")
        elif gradle_quote not in read(root / HANDOFF):
            out.append(f"F7: `gradle` layer quotes `{gradle_quote}` which {HANDOFF} does not record")

        m_cargo = re.search(r"\*\*(\d+)\*\*\s+`#\[test\]`", layer_sec)
        actual_tests = rust_test_count(root)
        if not m_cargo:
            out.append("F7: `cargo` layer does not state the crate's `#[test]` count")
        elif int(m_cargo.group(1)) != actual_tests:
            out.append(f"F7: `cargo` layer states {m_cargo.group(1)} `#[test]` functions but the crate has {actual_tests}")

        m_unit = re.search(r"`Ran (\d+) tests`, OK", layer_sec)
        baseline = read(root / BASELINE)
        disc_row = next((line for line in baseline.split("\n") if "discover -s tools" in line), "")
        recorded_runs = set(re.findall(r"\b\d{2,5}\b", re.sub(r"20\d\d-\d\d-\d\d", "", disc_row)))
        if not m_unit:
            out.append("F7: `unit-test` layer does not record a `Ran N tests, OK` discovery result")
        elif m_unit.group(1) not in recorded_runs:
            out.append(
                f"F7: `unit-test` layer quotes `Ran {m_unit.group(1)} tests` which {BASELINE}'s discover row "
                "does not record as a run"
            )

    baseline = read(root / BASELINE)
    gate_row = next((line for line in baseline.split("\n") if line.startswith(f"| `python3 {GATE}` |")), "")
    if not gate_row or "| 0 |" not in gate_row:
        out.append(f"F7: {GATE} is not registered as an exit-0 entry point in {BASELINE}")
    elif f"**{BOX}" not in gate_row or f"`{DOC}`" not in gate_row:
        out.append(f"F7: {GATE}'s row in {BASELINE} must name both `**{BOX}` and `{DOC}`")

    if item_idx >= 0:
        sub = "\n".join(rm_lines[item_idx + 1: item_idx + 4])
        if DOC not in sub or GATE not in sub:
            out.append(f"F7: {ROADMAP}'s {BOX} entry must carry a measurement sub-bullet naming `{DOC}` and `{GATE}`")
        if not ticked and "left OPEN on purpose" not in sub:
            out.append(f"F7: while {BOX} stays unchecked, its {ROADMAP} sub-bullet must say `left OPEN on purpose`")

    return out


def main(argv: list[str]) -> int:
    if "--report" in argv:
        for key, val in measured(ROOT).items():
            print(f"  {key} = {val}")
        print(f"  crate #[test] count = {rust_test_count(ROOT)}")
    found = findings(ROOT)
    if found:
        for item in found:
            print(f"FAIL  {item}", file=sys.stderr)
        return 1
    print(f"OK    {BOX} ({DOC}): 10 measured figures, {len(PINS)} pins, {len(HOPS)} hops verified")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
