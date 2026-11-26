#!/usr/bin/env python3
"""Gate for P04-011 — additive MLS group commit-log and Welcome delivery tables, and legacy membership readability.

Roadmap P04-011 asks to add additive server tables for the per-group ordered commit/proposal log and Welcome delivery,
with the acceptance clause that legacy membership remains readable during expansion. The acceptance holds across the
checked-in tree and the deployed project, so the box closes by measurement while every limit behind the title — zero
server-side proposal objects, inline non-null non-scrubbed Welcome storage, epoch-keyed ordering rather than a separate
DS sequence column, and the filename-order replay inversion between `20261114*` and `20270118120000_restore_qr_e2ee.sql`
— is re-derived on every run and guarded against overreach:

  F1  page exists, satisfies house layout (<=118-col prose, <=104-col MEASURED, no fenced blocks, no leading
      space+backtick, no unfinished markers), quotes P04-011 verbatim, and cites its sibling authorities
  F2  all 10 figures on the MEASURED block are parsed strictly and recomputed live from `supabase/migrations/` and
      `supabase/functions/`
  F3  bidirectional coupling between the roadmap `[x]` tick, the legacy-readability and deny-by-default guards that
      justify it, the documented zero figures, and the three open sibling boxes (P04-010, P04-014, P04-015)
  F4  the 3-row schema table (§1), the 8-row gateway hop table (§2), and every file:line citation on the page
      (line-local inheritance only, in-bounds, non-blank, and pinned to source regexes)
  F5  structural contracts across the 3 additive tables, the 6 gateway functions, the 4 client RPC bindings, legacy
      `conversation_participants`/`conversations` policies/triggers/readers, Edge Functions, and the `20270118120000`
      dynamic drop loops
  F6  six negation-aware overreach patterns over page prose (code spans, tables, and MEASURED stripped)
  F7  dated select-only catalog read-back on `wflcfgmqwymgqnuuxwqc`, structural five-layer status verdicts pegged to
      `e2ee-owner-handoff.md`, `native/mls-core/src` `#[test]` census, and `static-verification-baseline.md`, plus the
      non-claims block

Usage:
    python3 tools/verify-mls-group-commit-log-and-welcome-tables.py [--report]
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = "docs/security/mls-group-commit-log-and-welcome-tables.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
GATE = "tools/verify-mls-group-commit-log-and-welcome-tables.py"
BOX = "P04-011"
PROJECT_REF = "wflcfgmqwymgqnuuxwqc"

DEMAND_VERBATIM = "Add additive server tables for the per-group ordered commit/proposal log and Welcome delivery."
ACCEPTANCE_VERBATIM = "**Acceptance:** legacy membership remains readable during expansion."
OPEN_SIBLINGS = ("P04-010", "P04-014", "P04-015")

MIG_DIR = "supabase/migrations"
FN_DIR = "supabase/functions"
NATIVE_DIR = "native/mls-core/src"

SQL_SOCIAL = f"{MIG_DIR}/20261008120000_social_graph_and_conversations.sql"
SQL_GROUPS = f"{MIG_DIR}/20261015120800_group_photos_and_membership_events.sql"
SQL_ARCHIVE = f"{MIG_DIR}/20261028120000_conversation_archive.sql"
SQL_RECEIPTS = f"{MIG_DIR}/20261107120000_group_member_read_receipts.sql"
SQL_SENDER_KEYS = f"{MIG_DIR}/20261112120000_e2ee_group_sessions.sql"
SQL_KP = f"{MIG_DIR}/20261114143539_mls_key_package_mailbox.sql"
SQL_LIFE = f"{MIG_DIR}/20261114143610_mls_group_lifecycle.sql"
SQL_ACK = f"{MIG_DIR}/20261114143626_mls_group_welcome_acknowledgements.sql"
SQL_HARD = f"{MIG_DIR}/20261114144144_mls_group_lifecycle_runtime_hardening.sql"
SQL_HANDOFF = f"{MIG_DIR}/20261114173908_mls_account_deletion_handoff.sql"
SQL_DM_LIST = f"{MIG_DIR}/20261116120000_e2ee_list_preview.sql"
SQL_GRP_SEARCH = f"{MIG_DIR}/20261119120000_group_search.sql"
SQL_GRP_KEY = f"{MIG_DIR}/20261121120000_group_key_delivery.sql"
SQL_GRP_STATE = f"{MIG_DIR}/20261123120000_group_e2ee_state.sql"
SQL_GRP_LIST_PREV = f"{MIG_DIR}/20261127120000_group_list_preview.sql"
SQL_RESTORE = f"{MIG_DIR}/20270118120000_restore_qr_e2ee.sql"
SQL_GRP_SEARCH_PREV = f"{MIG_DIR}/20270118120100_group_search_sealed_preview.sql"
SQL_CONFLICT = f"{MIG_DIR}/20270118125200_mls_message_conflict.sql"
SQL_PAGING = f"{MIG_DIR}/20270118130700_mls_group_commit_event_paging.sql"
SQL_REDACT = f"{MIG_DIR}/20270118130800_mls_group_commit_welcome_redaction.sql"
SQL_SEQUENCE = f"{MIG_DIR}/20270118131700_mls_group_commit_sequence.sql"
RESTORE_NAME = Path(SQL_RESTORE).name

KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
DIR_SRC = f"{KDATA}/device/MlsDeviceDirectorySource.kt"
COORD = f"{KDATA}/e2ee/MlsDeviceLifecycleCoordinator.kt"

KNET = "core/network/src/commonMain/kotlin/com/metoly/metochat/core/network"
CONV_NET = f"{KNET}/conversation/SupabaseConversationRemoteDataSource.kt"
GRP_NET = f"{KNET}/group/SupabaseGroupRemoteDataSource.kt"
GKEY_NET = f"{KNET}/e2ee/SupabaseGroupKeyRemoteDataSource.kt"

EF_EXPORT = f"{FN_DIR}/export-user-data/index.ts"
EF_PUSH = f"{FN_DIR}/send-push/index.ts"
EF_UNFURL = f"{FN_DIR}/unfurl-link/index.ts"

GROUP_TABLES = (
    "mls_conversation_groups",
    "mls_group_commit_events",
    "mls_group_commit_acknowledgements",
)
EXPECTED_COLS = {
    "mls_conversation_groups": ("conversation_id", "group_id", "created_by", "leaf_count", "created_at"),
    "mls_group_commit_events": (
        "id", "conversation_id", "group_id", "epoch", "commit", "commit_hash", "welcome",
        "sender_user_id", "sender_device_id", "key_packages", "recipient_device_ids", "accepted_at",
        # P04-014: the DS-assigned append order, the committer's untrusted prior-epoch claim, and the
        # supersede pointer. All three are additive; the table is the same log with an explicit order.
        "commit_seq", "claimed_prior_epoch", "supersedes_seq",
    ),
    "mls_group_commit_acknowledgements": (
        "receipt_id", "user_id", "device_id", "group_id", "epoch", "commit_hash", "acknowledged_at",
    ),
}
EXPECTED_CHECKS = {
    "mls_conversation_groups": 2,
    # P04-014 added `commit_seq > 0` and relaxed `welcome` from 1..6M chars to 0..6M chars
    # (`mls_group_commit_events_welcome_nonempty` -> `..._welcome_bounded`).
    "mls_group_commit_events": 6,
    "mls_group_commit_acknowledgements": 4,
}
GATEWAY_RPCS = (
    "get_or_create_mls_group",
    "accept_mls_group_commit",
    "get_mls_group_commit_events",
    "acknowledge_mls_group_commit",
    "commit_mls_message",
    # P04-058/059 echo RPCs: they read the three group-lifecycle tables under the same
    # security-definer envelope, so they are winning gateway functions of this schema too.
    "publish_mls_group_state_echo",
    "get_mls_group_state_echoes",
)
HANDOFF_FN = "handoff_mls_group_creator_before_profile_delete"
EXPECTED_GATEWAY = frozenset((*GATEWAY_RPCS, HANDOFF_FN))
CLIENT_GROUP_RPCS = (
    "get_or_create_mls_group",
    "accept_mls_group_commit",
    "get_mls_group_commit_events",
    "acknowledge_mls_group_commit",
)
CORE_LEGACY_READERS = (
    "is_conversation_participant",
    "is_group_participant",
    "get_my_conversations",
    "get_my_group_conversations",
    "search_my_conversations",
    "search_my_group_conversations",
    "get_group_key_snapshot",
    "get_group_key_deliveries",
    "get_group_e2ee_state",
)
LEGACY_MUTATORS = (
    "create_group_conversation",
    "add_group_members",
    "remove_group_member",
    "leave_group_conversation",
)
PARTICIPANT_EDGE_FNS = ("export-user-data", "send-push", "unfurl-link")

SECTIONS = (
    "## 1. The three additive tables and their deny-by-default envelope",
    "## 2. Ordered commit log, Welcome delivery, and the eight-function gateway",
    "## 3. Why legacy membership remains readable during expansion",
    "## 4. Three schema limits hidden behind the demand's wording",
    "## 5. The filename-order replay inversion between `20261114*` and `20270118120000`",
    "## 6. Deployed catalog read-back (2026-11-17, select-only, wflcfgmqwymgqnuuxwqc)",
    "## 7. Layer verdicts and what is deliberately not claimed",
)
AUTHORITIES = (
    "docs/adr/0068-mls-group-lifecycle-and-admin-authority.md",
    "tools/verify-group-lifecycle-adr.py",
    "docs/adr/0077-mls-as-ds-split-and-commit-ordering.md",
    "docs/qa/p04-012-admin-sql-authority.md",
    "tools/verify-admin-sql-authority.py",
    "tools/verify-mls-group-commit-paging.py",
    "docs/security/mls-rotation-on-removal-revocation-and-compromise.md",
    "docs/qa/p09-013-rollback-limits.md",
    "tools/verify-rollback-limits-doc.py",
    "P03-049",
    "P03-096",
    "P04-010",
    "P04-014",
    "P04-015",
)

MEASURED_KEYS = (
    "additive MLS group-lifecycle server tables",
    "total columns across the three group-lifecycle tables",
    "validated CHECK constraints across the three group-lifecycle tables",
    "RLS policies or client table grants on the three group-lifecycle tables",
    "server-side proposal tables columns or functions",
    "winning public functions referencing the three group-lifecycle tables",
    "legacy membership mutations across MLS migrations and group-lifecycle functions",
    "winning non-MLS public functions referencing conversation_participants",
    "winning non-MLS functions or Edge Functions referencing the three group-lifecycle tables",
    "post-20270118120000 CREATE TABLE statements for the three group-lifecycle tables",
)

RESOLVABLE_FILES: dict[str, str] = {}
for _rel in (
    ROADMAP, HANDOFF,
    SQL_SOCIAL, SQL_GROUPS, SQL_ARCHIVE, SQL_RECEIPTS, SQL_SENDER_KEYS,
    SQL_KP, SQL_LIFE, SQL_ACK, SQL_HARD, SQL_HANDOFF,
    SQL_DM_LIST, SQL_GRP_SEARCH, SQL_GRP_KEY, SQL_GRP_STATE, SQL_GRP_LIST_PREV,
    SQL_RESTORE, SQL_GRP_SEARCH_PREV, SQL_CONFLICT, SQL_PAGING, SQL_REDACT, SQL_SEQUENCE,
    DIR_SRC, COORD, CONV_NET, GRP_NET, GKEY_NET,
    EF_EXPORT, EF_PUSH, EF_UNFURL,
):
    RESOLVABLE_FILES[_rel] = _rel
    if not _rel.endswith("/index.ts"):
        RESOLVABLE_FILES[Path(_rel).name] = _rel

# F4 — every hop of §2, checked against both its table cell and the live source files.
HOPS: tuple[tuple[str, tuple[tuple[str, str], ...], tuple[str, ...]], ...] = (
    (
        "1",
        (
            (SQL_LIFE, r"create\s+or\s+replace\s+function\s+public\.get_or_create_mls_group\s*\("),
            (SQL_LIFE, r"from\s+public\.mls_conversation_groups\s+where\s+conversation_id\s*=\s*p_conversation_id\s+for\s+update"),
            (SQL_LIFE, r"insert\s+into\s+public\.mls_conversation_groups\s*\([^)]*\)\s*values\s*\([^)]*\)\s*on\s+conflict\s*\(\s*conversation_id\s*\)\s*do\s+nothing"),
        ),
        ("get_or_create_mls_group", "conversation_participants", "for update"),
    ),
    (
        "2",
        (
            (SQL_HARD, r"from\s+public\.mls_conversation_groups\s+as\s+g\s+where\s+g\.conversation_id\s*=\s*p_conversation_id\s+for\s+update"),
            (SQL_HARD, r"encode\(sha256\(decoded_commit\),\s*'hex'\)\s*<>\s*lower\(p_commit_hash\)"),
            (SQL_HARD, r"select\s+max\(e\.epoch\)\s*\+\s*1\s+from\s+public\.mls_group_commit_events"),
            (SQL_HARD, r"raise\s+exception\s+'mls_group_leaf_limit'\s+using\s+errcode\s*=\s*'EM024'"),
        ),
        ("accept_mls_group_commit", "EM018", "EM019", "EM020", "EM024"),
    ),
    (
        "3",
        (
            (SQL_HARD, r"update\s+public\.mls_key_packages\s+p\s+set\s+claimed_at\s*=\s*now\(\)"),
            (SQL_HARD, r"recipient_device_ids\s*:=\s*array_append\(recipient_device_ids,\s*claimed_device_id\)"),
            (SQL_HARD, r"insert\s+into\s+public\.mls_group_commit_events\s*\("),
            (SQL_HARD, r"update\s+public\.mls_conversation_groups\s+set\s+leaf_count\s*=\s*leaf_count\s*\+"),
        ),
        ("mls_key_packages", "EE024", "recipient_device_ids", "leaf_count"),
    ),
    (
        "4",
        (
            (SQL_PAGING, r"drop\s+function\s+if\s+exists\s+public\.get_mls_group_commit_events\s*\(\s*uuid\s*,\s*bigint\s*\)"),
            (SQL_REDACT, r"max_page\s+constant\s+integer\s*:=\s*64"),
            (SQL_REDACT, r"max_response_bytes\s+constant\s+bigint\s*:=\s*8388608"),
            (SQL_REDACT, r"case\s+when\s+o\.welcome_for_me\s+then\s+o\.welcome\s+end"),
            (SQL_REDACT, r"e\.recipient_device_ids\s*&&\s*my_devices"),
        ),
        ("get_mls_group_commit_events", "EE029", "recipient_device_ids && my_devices"),
    ),
    (
        "5",
        (
            (SQL_ACK, r"from\s+public\.mls_group_commit_events\s+e\s+where\s+e\.id\s*=\s*p_receipt_id\s+for\s+update"),
            (SQL_ACK, r"raise\s+exception\s+'mls_ack_not_recipient'\s+using\s+errcode\s*=\s*'EM026'"),
            (SQL_ACK, r"insert\s+into\s+public\.mls_group_commit_acknowledgements\s*\("),
            (SQL_ACK, r"on\s+conflict\s*\(\s*receipt_id\s*,\s*user_id\s*,\s*device_id\s*\)\s*do\s+update"),
        ),
        ("acknowledge_mls_group_commit", "EM022", "EM023", "EM026", "mls_group_commit_acknowledgements"),
    ),
    (
        "6",
        (
            (SQL_CONFLICT, r"from\s+public\.mls_conversation_groups\s+g\s+where\s+g\.conversation_id\s*=\s*p_conversation_id\s+for\s+update"),
            (SQL_CONFLICT, r"select\s+coalesce\(max\(e\.epoch\),\s*0\)\s+into\s+current_epoch\s+from\s+public\.mls_group_commit_events\s+e"),
            (SQL_CONFLICT, r"if\s+p_mls_epoch\s*<>\s*current_epoch\s+then\s+raise\s+exception\s+'mls_epoch_conflict'\s+using\s+errcode\s*=\s*'EM020'"),
        ),
        ("commit_mls_message", "coalesce(max(e.epoch), 0)", "EM020"),
    ),
    (
        "7",
        (
            (SQL_HANDOFF, r"create\s+or\s+replace\s+function\s+public\.handoff_mls_group_creator_before_profile_delete\(\)"),
            (SQL_HANDOFF, r"update\s+public\.mls_conversation_groups\s+set\s+created_by\s*=\s*v_replacement"),
            (SQL_HANDOFF, r"revoke\s+all\s+on\s+function\s+public\.handoff_mls_group_creator_before_profile_delete\(\)\s+from\s+public\s*,\s*anon\s*,\s*authenticated"),
        ),
        ("handoff_mls_group_creator_before_profile_delete", "created_by", "mls_conversation_groups"),
    ),
    (
        "8",
        (
            (DIR_SRC, r'"get_or_create_mls_group"'),
            (DIR_SRC, r'"accept_mls_group_commit"'),
            (DIR_SRC, r'"get_mls_group_commit_events"'),
            (DIR_SRC, r"welcome\s*=\s*row\.welcome\.orEmpty\(\)"),
            (DIR_SRC, r'"acknowledge_mls_group_commit"'),
            (COORD, r"source\.acknowledgeGroupCommit\("),
        ),
        ("get_or_create_mls_group", "accept_mls_group_commit", "get_mls_group_commit_events", "acknowledge_mls_group_commit"),
    ),
)

# F4 — pinned line ranges: every key citation must remain in-bounds and keep the exact symbol it cites.
PINS: dict[tuple[str, int, int], str] = {
    (ROADMAP, 1448, 1448): r"\*\*P04-014 \[IMPL\]\*\*",
    (ROADMAP, 1450, 1450): r"\*\*P04-015 \[IMPL\]\*\*",
    (SQL_LIFE, 7, 18): r"create table if not exists public\.mls_conversation_groups",
    (SQL_LIFE, 8, 12): r"leaf_count integer not null default 1",
    (SQL_LIFE, 8, 8): r"references public\.conversations \(id\) on delete cascade",
    (SQL_LIFE, 20, 50): r"create table if not exists public\.mls_group_commit_events",
    (SQL_LIFE, 21, 32): r"recipient_device_ids text\[\] not null default '\{\}'",
    (SQL_LIFE, 22, 22): r"references public\.conversations \(id\) on delete cascade",
    (SQL_LIFE, 24, 24): r"epoch bigint not null",
    (SQL_LIFE, 27, 27): r"welcome text not null",
    (SQL_LIFE, 31, 31): r"recipient_device_ids text\[\] not null default '\{\}'",
    (SQL_LIFE, 37, 37): r"mls_group_commit_events_welcome_nonempty",
    (SQL_LIFE, 41, 42): r"mls_group_commit_events_hash_unique",
    (SQL_LIFE, 41, 41): r"mls_group_commit_events_group_matches_conversation",
    (SQL_LIFE, 45, 46): r"add column if not exists recipient_device_ids",
    (SQL_LIFE, 58, 100): r"function public\.get_or_create_mls_group",
    (SQL_LIFE, 90, 90): r"encode\(uuid_send\(gen_random_uuid\(\)\), 'base64'\)",
    (SQL_ACK, 8, 30): r"create table if not exists public\.mls_group_commit_acknowledgements",
    (SQL_ACK, 8, 24): r"mls_group_commit_ack_group_nonempty",
    (SQL_ACK, 9, 15): r"acknowledged_at timestamptz not null default now\(\)",
    (SQL_ACK, 26, 27): r"mls_group_commit_ack_user_device_epoch_idx",
    (SQL_ACK, 32, 118): r"function public\.acknowledge_mls_group_commit",
    (SQL_ACK, 89, 92): r"mls_ack_not_recipient",
    (SQL_ACK, 106, 115): r"on conflict \(receipt_id, user_id, device_id\) do update",
    (SQL_HARD, 44, 50): r"p_welcome = ''",
    (SQL_HARD, 72, 123): r"mls_epoch_conflict",
    (SQL_HARD, 115, 119): r"select max\(e\.epoch\) \+ 1 from public\.mls_group_commit_events",
    (SQL_HARD, 130, 167): r"insert into public\.mls_group_commit_events",
    (SQL_HARD, 130, 150): r"key_package_unavailable",
    (SQL_HANDOFF, 24, 25): r"drop constraint if exists mls_group_commit_events_sender_user_id_fkey",
    (SQL_HANDOFF, 33, 82): r"handoff_mls_group_creator_before_profile_delete",
    (SQL_HANDOFF, 51, 71): r"set created_by = v_replacement",
    (SQL_HANDOFF, 83, 86): r"create trigger handoff_mls_group_creator_before_profile_delete",
    (SQL_PAGING, 56, 56): r"drop function if exists public\.get_mls_group_commit_events\(uuid, bigint\)",
    (SQL_PAGING, 58, 58): r"create or replace function public\.get_mls_group_commit_events",
    (SQL_REDACT, 41, 118): r"e\.recipient_device_ids && my_devices",
    (SQL_REDACT, 41, 41): r"create or replace function public\.get_mls_group_commit_events",
    (SQL_REDACT, 101, 101): r"cardinality\(e\.recipient_device_ids\) = 0",
    (SQL_REDACT, 106, 106): r"cardinality\(e\.recipient_device_ids\) = 0",
    (SQL_CONFLICT, 89, 98): r"from public\.mls_conversation_groups g",
    (SQL_CONFLICT, 322, 329): r"from public\.mls_group_commit_events e",
    (SQL_SOCIAL, 310, 333): r"create table public\.conversation_participants",
    (SQL_SOCIAL, 336, 352): r"create function public\.is_conversation_participant",
    (SQL_SOCIAL, 354, 357): r'create policy "Participants can read their conversations"',
    (SQL_SOCIAL, 359, 362): r'create policy "Participants can read the members of their conversations"',
    (SQL_GRP_KEY, 8, 9): r"add column group_key_membership_token",
    (SQL_GRP_KEY, 115, 126): r"create function public\.get_group_key_snapshot",
    (SQL_GRP_KEY, 200, 209): r"create function public\.get_group_key_deliveries",
    (SQL_RESTORE, 553, 593): r"drop table if exists public\.%I cascade",
    (SQL_RESTORE, 596, 599): r"drop column if exists mls_join_delivery_order",
    (SQL_DM_LIST, 22, 30): r"create function public\.get_my_conversations",
    (SQL_DM_LIST, 81, 84): r"from public\.conversation_participants mine",
    (SQL_ARCHIVE, 305, 312): r"create function public\.search_my_conversations",
    (SQL_ARCHIVE, 392, 396): r"from public\.conversation_participants mine",
    (SQL_RECEIPTS, 22, 27): r"function public\.get_my_group_conversations",
    (SQL_RECEIPTS, 72, 75): r"from public\.conversation_participants mine",
    (SQL_RECEIPTS, 183, 203): r"from public\.conversation_participants participant",
    (SQL_GRP_LIST_PREV, 17, 48): r"pg_get_functiondef\('public\.get_my_group_conversations",
    (SQL_GRP_SEARCH, 2, 8): r"function public\.search_my_group_conversations",
    (SQL_GRP_SEARCH, 53, 55): r"from public\.conversation_participants mine",
    (SQL_GRP_SEARCH, 182, 186): r"from public\.conversation_participants participant",
    (SQL_GRP_SEARCH_PREV, 10, 44): r"pg_get_functiondef",
    (SQL_SENDER_KEYS, 72, 80): r"create function public\.is_group_participant",
    (SQL_GRP_STATE, 8, 20): r"create function public\.get_group_e2ee_state",
    (SQL_GROUPS, 293, 293): r"function public\.create_group_conversation",
    (SQL_GROUPS, 369, 369): r"function public\.add_group_members",
    (SQL_GROUPS, 460, 460): r"function public\.remove_group_member",
    (SQL_GROUPS, 508, 508): r"function public\.leave_group_conversation",
    (SQL_KP, 7, 7): r"create table if not exists public\.mls_key_packages",
    (DIR_SRC, 679, 679): r'"acknowledge_mls_group_commit"',
    (DIR_SRC, 660, 660): r"welcome = row\.welcome\.orEmpty\(\)",
    (COORD, 702, 702): r"acknowledgeWelcome\(matching\)",
    (COORD, 1382, 1382): r"loadGroupCommitEventPage\(",
    (COORD, 2037, 2037): r"source\.acknowledgeGroupCommit\(",
    (CONV_NET, 30, 30): r'"get_my_conversations"',
    (CONV_NET, 49, 49): r'"search_my_conversations"',
    (CONV_NET, 63, 63): r'"get_my_conversations"',
    (GRP_NET, 23, 23): r'"get_my_group_conversations"',
    (GRP_NET, 35, 35): r'"search_my_group_conversations"',
    (GRP_NET, 47, 47): r'"get_my_group_conversations"',
    (GRP_NET, 95, 95): r'"add_group_members"',
    (GRP_NET, 105, 105): r'"remove_group_member"',
    (GRP_NET, 115, 115): r'"set_group_member_role"',
    (GRP_NET, 125, 125): r'"leave_group_conversation"',
    (GKEY_NET, 16, 16): r'"get_group_key_snapshot"',
    (GKEY_NET, 28, 28): r'"get_group_e2ee_state"',
    (GKEY_NET, 33, 33): r'"get_group_key_deliveries"',
    (EF_EXPORT, 343, 343): r'"conversation_participants"',
    (EF_PUSH, 139, 139): r'"conversation_participants"',
    (EF_PUSH, 370, 370): r'"conversation_participants"',
    (EF_UNFURL, 1908, 1908): r"conversation_participants",
    (HANDOFF, 16214, 16214): r"TOTAL 584 tests 0 failed 0 errors 0 skipped \(76 classes\)",
}

STATUS_MARKER = "**Layer status.**"
NONCLAIMS_MARKER = "**What is deliberately not claimed.**"
LAYERS = ("gradle", "cargo", "unit-test", "device", "probe")
GRADLE_QUOTE = "TOTAL 584 tests 0 failed 0 errors 0 skipped (76 classes)"

_NEG = re.compile(
    r"\b(?:no|not|never|neither|nor|none|nothing|without|zero|0|absent|lacks?|forbids?|refuses?|rejects?|cannot|can't|"
    r"rather\s+than|instead\s+of)\b",
    re.I,
)
_UNFINISHED = re.compile(r"\b(?:TODO|TBD|FIXME|XXX|placeholder)\b", re.I)

# F6 — six overreach shapes: (label, subject_re, predicate_re). A sentence triggers when both match and no negator
# sits in the sentence up to the end of the predicate match.
OVERREACH_RULES: tuple[tuple[str, re.Pattern[str], re.Pattern[str]], ...] = (
    (
        "server proposal storage/ordering",
        re.compile(r"\b(?:server|delivery service|\bds\b|schema|database|table|ledger|rpc)\b", re.I),
        re.compile(
            r"\b(?:stores?|queues?|orders?|deduplicates?|persists?|ingests?|aggregates?|stages?)\b"
            r"[^.;:]{0,45}\bproposals?\b",
            re.I,
        ),
    ),
    (
        "standalone or post-ack scrubbed Welcome storage",
        re.compile(r"\bwelcomes?\b", re.I),
        re.compile(
            r"\b(?:lives?\s+in\s+a\s+(?:separate|standalone|dedicated)\s+(?:\w+\s+)?table|"
            r"(?:is|are)\s+(?:stored\s+in\s+a\s+(?:separate|standalone)|scrubbed|erased|deleted|purged|cleared)\s+"
            r"(?:after|on|upon|when)\s+(?:ack|acknowledg))",
            re.I,
        ),
    ),
    (
        "welcomeless commit admission today",
        re.compile(r"\b(?:server|delivery service|\bds\b|commit\s+(?:table|log|ledger|rpc)|schema)\b", re.I),
        re.compile(
            r"\b(?:accepts?|admits?|permits?|allows?|supports?)\s+welcomeless\b",
            re.I,
        ),
    ),
    (
        "separate DS sequence / prior-epoch column",
        re.compile(r"\b(?:commit\s+(?:table|log|ledger)|server|schema|delivery service|\bds\b)\b", re.I),
        re.compile(
            r"\b(?:stores?|records?|carries|separates?|maintains?)\s+(?:a\s+|an\s+)?"
            r"(?:separate|independent|distinct)?\s*(?:ds\s+sequence|sequence\s+(?:number|column)|"
            r"claimed[- ]prior[- ]epoch)\b",
            re.I,
        ),
    ),
    (
        "metadata hiding from the Delivery Service",
        re.compile(r"\b(?:mls|commit\s+log|welcome|encryption|e2ee|protocol|tables?)\b", re.I),
        re.compile(
            r"\b(?:hides?|conceals?|masks?|obscures?)\b[^.;:]{0,45}"
            r"\b(?:membership|roster|participants?|timing|sender)\b[^.;:]{0,45}"
            r"\b(?:from|against)\b[^.;:]{0,35}\b(?:delivery service|\bds\b|server|supabase|backend)\b",
            re.I,
        ),
    ),
    (
        "clean filename-order replay installs the 20261114* tables",
        re.compile(r"\b(?:filename[- ]order\s+replay|fresh\s+(?:replay|project|bootstrap)|db\s+reset|clean\s+replay)\b", re.I),
        re.compile(
            r"\b(?:installs?|preserves?|keeps?|retains?|leaves?)\b[^.;:]{0,55}"
            r"\b(?:three\s+(?:[a-z0-9_*`-]+\s+)?tables|group[- ]lifecycle\s+tables|commit\s+tables)\b"
            r"(?:\s+in\s+place|\s+intact|\s+today)?",
            re.I,
        ),
    ),
)

_UNRUN = re.compile(r"\b(?:not\s+(?:re-)?run|no\s+run|blocked|unrun)\b", re.I)
_RAN = re.compile(r"\b(?:ran\s+on|passed|succeeded|executed)\b", re.I)
_ISO_DATE = re.compile(r"\b202\d-\d{2}-\d{2}\b")
_TEST_COUNT = re.compile(r"\bRan\s+(\d+)\s+tests\b")


def strip_sql_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.DOTALL)
    return re.sub(r"--[^\n]*", "", text)


def strip_rust_tests_and_comments(text: str) -> str:
    idx = text.find("#[cfg(test)]")
    if idx != -1:
        text = text[:idx]
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.DOTALL)
    return re.sub(r"//[^\n]*", "", text)


def squash(text: str) -> str:
    return " ".join(text.split())


def split_top_level_commas(body: str) -> list[str]:
    parts: list[str] = []
    cur: list[str] = []
    depth = 0
    in_str = False
    i = 0
    while i < len(body):
        ch = body[i]
        if ch == "'":
            cur.append(ch)
            if in_str and i + 1 < len(body) and body[i + 1] == "'":
                cur.append("'")
                i += 2
                continue
            in_str = not in_str
        elif not in_str:
            if ch == "(":
                depth += 1
                cur.append(ch)
            elif ch == ")":
                depth = max(0, depth - 1)
                cur.append(ch)
            elif ch == "," and depth == 0:
                if "".join(cur).strip():
                    parts.append("".join(cur).strip())
                cur = []
            else:
                cur.append(ch)
        else:
            cur.append(ch)
        i += 1
    if "".join(cur).strip():
        parts.append("".join(cur).strip())
    return parts


def find_matching_paren(text: str, open_pos: int) -> int:
    depth = 0
    in_str = False
    i = open_pos
    while i < len(text):
        ch = text[i]
        if ch == "'":
            if in_str and i + 1 < len(text) and text[i + 1] == "'":
                i += 2
                continue
            in_str = not in_str
        elif not in_str:
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    return i
        i += 1
    return -1


class SchemaFacts:
    def __init__(self) -> None:
        self.group_tables_found: list[str] = []
        self.cols: dict[str, list[str]] = {}
        self.not_null_cols: dict[str, set[str]] = {}
        self.checks: dict[str, dict[str, str]] = {}
        self.uniques: dict[str, dict[str, str]] = {}
        self.fks: dict[str, dict[str, tuple[str, str]]] = {}
        self.extra_indexes: dict[str, list[tuple[str, bool]]] = {}
        self.rls_enabled: set[str] = set()
        self.group_policies: dict[str, set[str]] = {t: set() for t in GROUP_TABLES}
        self.group_client_grants: dict[str, set[str]] = {t: set() for t in GROUP_TABLES}
        self.group_revoked_all: set[str] = set()
        self.proposal_tokens: list[tuple[str, str]] = []
        self.winning_fns: dict[str, tuple[str, str, str]] = {}
        self.fn_auth_exec: dict[str, bool] = {}
        self.fn_anon_exec: dict[str, bool] = {}
        self.mls_legacy_mutations: list[tuple[str, str]] = []
        self.post_restore_creates: list[tuple[str, str]] = []
        self.legacy_rls: set[str] = set()
        self.legacy_policies: dict[tuple[str, str], tuple[str, str, str]] = {}
        self.legacy_auth_select_revoked: set[str] = set()
        self.cp_cols: list[str] = []
        self.cp_fks: dict[str, tuple[str, str]] = {}
        self.cp_triggers: dict[str, str] = {}
        self.conv_triggers: dict[str, str] = {}
        self.profiles_triggers: dict[str, str] = {}
        self.edge_all: list[str] = []
        self.edge_cp: list[str] = []
        self.edge_touch_group: list[str] = []
        self.has_drop_2arg_events = False
        self.restore_drops_mls_fns = False
        self.restore_drops_mls_tables = False
        self.table_birth_file: dict[str, str] = {}


_CREATE_TBL_RE = re.compile(
    r"create\s+table\s+(?:if\s+not\s+exists\s+)?public\.([a-z0-9_]+)\s*\(",
    re.I,
)
_CREATE_FN_RE = re.compile(
    r"create\s+(?:or\s+replace\s+)?function\s+public\.([a-z0-9_]+)\s*\(",
    re.I,
)
# P04-011 owns the commit-log/Welcome triple; `mls_group_state_echoes` is P04-058/059's
# fork-detection table and is tracked by its own gate, so it stays out of this set.
_GROUP_TBL_SHAPE = re.compile(r"^mls_(?:conversation_groups|group_(?!state_echoes)[a-z0-9_]*|.*welcome[a-z0-9_]*)$", re.I)


def collect_schema_facts(root: Path) -> SchemaFacts:
    facts = SchemaFacts()
    mig_dir = root / MIG_DIR
    if not mig_dir.is_dir():
        return facts

    for path in sorted(mig_dir.glob("*.sql")):
        name = path.name
        clean = strip_sql_comments(path.read_text(encoding="utf-8"))

        # Proposal identifiers outside comments and string literals (strip single-quoted strings except DDL? keep idents)
        no_str = re.sub(r"'(?:''|[^'])*'", "''", clean)
        for pm in re.finditer(r"\b[a-z0-9_]*proposal[a-z0-9_]*\b", no_str, re.I):
            facts.proposal_tokens.append((name, pm.group(0)))

        # Tables
        for tm in _CREATE_TBL_RE.finditer(clean):
            tname = tm.group(1).lower()
            open_p = tm.end() - 1
            close_p = find_matching_paren(clean, open_p)
            if close_p == -1:
                continue
            body = clean[open_p + 1:close_p]
            if _GROUP_TBL_SHAPE.match(tname):
                if tname not in facts.group_tables_found:
                    facts.group_tables_found.append(tname)
                facts.table_birth_file.setdefault(tname, name)
                if name > RESTORE_NAME and tname in GROUP_TABLES:
                    facts.post_restore_creates.append((name, tname))
                _parse_table_body(facts, tname, body)
            elif tname == "conversation_participants":
                for item in split_top_level_commas(body):
                    flat = squash(item)
                    low = flat.lower()
                    if low.startswith(("constraint ", "primary key", "unique", "foreign key", "check")):
                        continue
                    col = flat.split()[0].lower()
                    if col not in facts.cp_cols:
                        facts.cp_cols.append(col)
                    rm = re.search(
                        r"references\s+public\.([a-z0-9_]+)\s*\([^)]+\)\s*on\s+delete\s+(cascade|restrict|set\s+null|no\s+action)",
                        low,
                    )
                    if rm:
                        facts.cp_fks[f"conversation_participants_{col}_fkey"] = (rm.group(1), rm.group(2))

        # ALTER TABLE on group tables
        for tname in list(facts.cols):
            for am in re.finditer(
                rf"alter\s+table\s+(?:if\s+exists\s+)?public\.{re.escape(tname)}\b([^;]+);",
                clean, re.I | re.S,
            ):
                clause = squash(am.group(1))
                low = clause.lower()
                if low == "enable row level security":
                    facts.rls_enabled.add(tname)
                elif low == "disable row level security":
                    facts.rls_enabled.discard(tname)
                for addm in re.finditer(
                    r"add\s+column\s+(?:if\s+not\s+exists\s+)?([a-z0-9_]+)\s+([^,]+)",
                    clause, re.I,
                ):
                    col = addm.group(1).lower()
                    if col not in facts.cols[tname]:
                        facts.cols[tname].append(col)
                    if "not null" in addm.group(2).lower():
                        facts.not_null_cols[tname].add(col)
                for dropc in re.finditer(
                    r"drop\s+column\s+(?:if\s+exists\s+)?([a-z0-9_]+)",
                    clause, re.I,
                ):
                    col = dropc.group(1).lower()
                    if col in facts.cols[tname]:
                        facts.cols[tname].remove(col)
                    facts.not_null_cols[tname].discard(col)
                for alt_nn in re.finditer(
                    r"alter\s+column\s+([a-z0-9_]+)\s+drop\s+not\s+null",
                    clause, re.I,
                ):
                    facts.not_null_cols[tname].discard(alt_nn.group(1).lower())
                # One ALTER TABLE may drop a constraint and immediately re-add it under the same name
                # (`20270118131700_mls_group_commit_sequence.sql:39-53` does exactly that for five constraints).
                # Applying every drop after every add erased those re-additions, so the surviving schema was
                # reported as if the constraints had simply disappeared. Walk the clause in source order instead.
                actions: list[tuple[int, str, re.Match[str]]] = []
                for pat, kind in (
                    (r"add\s+constraint\s+([a-z0-9_]+)\s+check\s*\((.+)\)", "add_check"),
                    (r"add\s+constraint\s+([a-z0-9_]+)\s+(unique\s*\([^)]*\))", "add_unique"),
                    (r"drop\s+constraint\s+(?:if\s+exists\s+)?([a-z0-9_]+)", "drop"),
                ):
                    for m in re.finditer(pat, clause, re.I):
                        actions.append((m.start(), kind, m))
                for _, kind, m in sorted(actions, key=lambda item: item[0]):
                    cname = m.group(1).lower()
                    if kind == "add_check":
                        facts.checks[tname][cname] = m.group(2)
                    elif kind == "add_unique":
                        facts.uniques[tname][cname] = squash(m.group(2))
                    else:
                        facts.checks[tname].pop(cname, None)
                        facts.uniques[tname].pop(cname, None)
                        facts.fks[tname].pop(cname, None)

            # Indexes, policies, grants on group tables
            for im in re.finditer(
                rf"create\s+(unique\s+)?index\s+(?:if\s+not\s+exists\s+)?([a-z0-9_]+)\s+on\s+public\.{re.escape(tname)}\b",
                clean, re.I,
            ):
                facts.extra_indexes.setdefault(tname, []).append((im.group(2).lower(), bool(im.group(1))))
            if tname in GROUP_TABLES:
                for polm in re.finditer(
                    rf'create\s+policy\s+"([^"]+)"\s+on\s+public\.{re.escape(tname)}\b',
                    clean, re.I,
                ):
                    facts.group_policies[tname].add(polm.group(1))
                for dpolm in re.finditer(
                    rf'drop\s+policy\s+(?:if\s+exists\s+)?"([^"]+)"\s+on\s+public\.{re.escape(tname)}\b',
                    clean, re.I,
                ):
                    facts.group_policies[tname].discard(dpolm.group(1))
                for revm in re.finditer(
                    rf"revoke\s+([^;]+?)\s+on\s+(?:table\s+)?public\.{re.escape(tname)}\s+from\s+([^;]+);",
                    clean, re.I,
                ):
                    priv = squash(revm.group(1)).lower()
                    roles = {r.strip().lower() for r in revm.group(2).split(",")}
                    if "all" in priv and {"anon", "authenticated"}.issubset(roles):
                        facts.group_revoked_all.add(tname)
                        facts.group_client_grants[tname].clear()
                    elif roles & {"anon", "authenticated", "public"}:
                        for role in roles & {"anon", "authenticated", "public"}:
                            facts.group_client_grants[tname].discard(f"{role}:{priv}")
                for grm in re.finditer(
                    rf"grant\s+([^;]+?)\s+on\s+(?:table\s+)?public\.{re.escape(tname)}\s+to\s+([^;]+);",
                    clean, re.I,
                ):
                    priv = squash(grm.group(1)).lower()
                    roles = {r.strip().lower() for r in grm.group(2).split(",")}
                    for role in roles & {"anon", "authenticated", "public"}:
                        facts.group_client_grants[tname].add(f"{role}:{priv}")

        # ALTER TABLE / policies / grants / triggers on legacy tables
        for am in re.finditer(
            r"alter\s+table\s+(?:if\s+exists\s+)?public\.(conversation_participants|conversations)\b([^;]+);",
            clean, re.I | re.S,
        ):
            ltbl = am.group(1).lower()
            clause = squash(am.group(2))
            low = clause.lower()
            if low == "enable row level security":
                facts.legacy_rls.add(ltbl)
            elif low == "disable row level security":
                facts.legacy_rls.discard(ltbl)
            if ltbl == "conversation_participants":
                for addm in re.finditer(
                    r"add\s+column\s+(?:if\s+not\s+exists\s+)?([a-z0-9_]+)\b",
                    clause, re.I,
                ):
                    col = addm.group(1).lower()
                    if col not in facts.cp_cols:
                        facts.cp_cols.append(col)
                for dropc in re.finditer(
                    r"drop\s+column\s+(?:if\s+exists\s+)?([a-z0-9_]+)\b",
                    clause, re.I,
                ):
                    col = dropc.group(1).lower()
                    if col in facts.cp_cols:
                        facts.cp_cols.remove(col)
                for addfk in re.finditer(
                    r"add\s+constraint\s+([a-z0-9_]+)\s+foreign\s+key\s*\([^)]+\)\s*references\s+public\.([a-z0-9_]+)\s*\([^)]+\)(?:\s*on\s+delete\s+(cascade|restrict|set\s+null|no\s+action))?",
                    clause, re.I,
                ):
                    facts.cp_fks[addfk.group(1).lower()] = (
                        addfk.group(2).lower(),
                        (addfk.group(3) or "no action").lower(),
                    )

        for dpol in re.finditer(
            r'drop\s+policy\s+(?:if\s+exists\s+)?"([^"]+)"\s+on\s+public\.(conversation_participants|conversations)\b',
            clean, re.I,
        ):
            facts.legacy_policies.pop((dpol.group(2).lower(), dpol.group(1)), None)
        for cpol in re.finditer(
            r'create\s+policy\s+"([^"]+)"\s+on\s+public\.(conversation_participants|conversations)\s+for\s+([a-z]+)\s+to\s+([a-z_,\s]+)\s+using\s*\(([^;]+)\)\s*;',
            clean, re.I | re.S,
        ):
            facts.legacy_policies[(cpol.group(2).lower(), cpol.group(1))] = (
                cpol.group(3).lower(),
                squash(cpol.group(4)).lower(),
                squash(cpol.group(5)),
            )
        for lrev in re.finditer(
            r"revoke\s+([^;]+?)\s+on\s+(?:table\s+)?public\.(conversation_participants|conversations)\s+from\s+([^;]+);",
            clean, re.I,
        ):
            priv = squash(lrev.group(1)).lower()
            ltbl = lrev.group(2).lower()
            roles = {r.strip().lower() for r in lrev.group(3).split(",")}
            if "authenticated" in roles and ("all" in priv or "select" in priv):
                facts.legacy_auth_select_revoked.add(ltbl)
        for lgr in re.finditer(
            r"grant\s+([^;]+?)\s+on\s+(?:table\s+)?public\.(conversation_participants|conversations)\s+to\s+([^;]+);",
            clean, re.I,
        ):
            priv = squash(lgr.group(1)).lower()
            ltbl = lgr.group(2).lower()
            roles = {r.strip().lower() for r in lgr.group(3).split(",")}
            if "authenticated" in roles and ("all" in priv or "select" in priv):
                facts.legacy_auth_select_revoked.discard(ltbl)

        # Triggers on conversation_participants, conversations, profiles
        for tgt_tbl, store in (
            ("conversation_participants", facts.cp_triggers),
            ("conversations", facts.conv_triggers),
            ("profiles", facts.profiles_triggers),
        ):
            for dt in re.finditer(
                rf"drop\s+trigger\s+(?:if\s+exists\s+)?([a-z0-9_]+)\s+on\s+public\.{tgt_tbl}\b",
                clean, re.I,
            ):
                store.pop(dt.group(1).lower(), None)
            for ct in re.finditer(
                rf"create\s+trigger\s+([a-z0-9_]+)\s+[^;]*?\bon\s+public\.{tgt_tbl}\b[^;]*?execute\s+function\s+public\.([a-z0-9_]+)\s*\(\s*\)",
                clean, re.I | re.S,
            ):
                store[ct.group(1).lower()] = ct.group(2).lower()

        # MLS migration zero-mutation check against legacy conversation_participants / conversations
        if "mls" in name.lower():
            for pat in (
                r"\b(?:alter|drop|truncate)\s+table\s+(?:if\s+exists\s+)?public\.(?:conversation_participants|conversations)\b",
                r"\b(?:insert\s+into|update|delete\s+from)\s+public\.(?:conversation_participants|conversations)\b",
                r"\b(?:create|drop|alter)\s+policy\s+[^;]*?\bon\s+public\.(?:conversation_participants|conversations)\b",
                r"\b(?:revoke|grant)\s+[^;]*?\bon\s+(?:table\s+)?public\.(?:conversation_participants|conversations)\b",
                r"\b(?:create|drop)\s+(?:or\s+replace\s+)?trigger\s+[^;]*?\bon\s+public\.(?:conversation_participants|conversations)\b",
            ):
                for lm in re.finditer(pat, clean, re.I | re.S):
                    facts.mls_legacy_mutations.append((name, squash(lm.group(0))[:90]))

        # Special migration checks
        if re.search(
            r"drop\s+function\s+if\s+exists\s+public\.get_mls_group_commit_events\s*\(\s*uuid\s*,\s*bigint\s*\)",
            clean, re.I,
        ):
            facts.has_drop_2arg_events = True
        if name == RESTORE_NAME:
            flat_restore = squash(clean)
            facts.restore_drops_mls_fns = bool(
                re.search(r"p\.proname\s+like\s+'%mls%'", flat_restore, re.I)
                and re.search(r"drop\s+function\s+if\s+exists\s+%s\s+cascade", flat_restore, re.I)
            )
            facts.restore_drops_mls_tables = bool(
                re.search(r"c\.relname\s+like\s+'mls_%'", flat_restore, re.I)
                and re.search(r"drop\s+table\s+if\s+exists\s+public\.%I\s+cascade", flat_restore, re.I)
            )

        # Functions (both RETURNS and OUT-parameter routines, dollar-quote aware)
        _parse_functions_in_file(facts, name, clean)

    # Edge Functions
    fn_dir = root / FN_DIR
    if fn_dir.is_dir():
        for idx in sorted(fn_dir.glob("*/index.ts")):
            ef_name = idx.parent.name
            txt = idx.read_text(encoding="utf-8")
            facts.edge_all.append(ef_name)
            if "conversation_participants" in txt:
                facts.edge_cp.append(ef_name)
            if any(t in txt for t in GROUP_TABLES):
                facts.edge_touch_group.append(ef_name)

    return facts


def _parse_table_body(facts: SchemaFacts, tname: str, body: str) -> None:
    cols = facts.cols.setdefault(tname, [])
    nn = facts.not_null_cols.setdefault(tname, set())
    chks = facts.checks.setdefault(tname, {})
    uniqs = facts.uniques.setdefault(tname, {})
    fks = facts.fks.setdefault(tname, {})
    for item in split_top_level_commas(body):
        flat = squash(item)
        low = flat.lower()
        if low.startswith("constraint "):
            toks = flat.split()
            cname = toks[1].lower()
            rest = " ".join(toks[2:])
            rlow = rest.lower()
            if rlow.startswith("check"):
                chks[cname] = rest
            elif rlow.startswith("unique"):
                uniqs[cname] = rest
            elif rlow.startswith("primary key"):
                uniqs[cname] = rest
            elif rlow.startswith("foreign key"):
                rm = re.search(
                    r"references\s+public\.([a-z0-9_]+)\s*\([^)]+\)(?:\s*on\s+delete\s+(cascade|restrict|set\s+null|no\s+action))?",
                    rlow,
                )
                if rm:
                    fks[cname] = (rm.group(1), (rm.group(2) or "no action"))
        elif low.startswith("primary key"):
            uniqs[f"{tname}_pkey"] = flat
        elif low.startswith("unique"):
            uniqs[f"{tname}_uniq_{len(uniqs)}"] = flat
        elif low.startswith("check"):
            chks[f"{tname}_chk_{len(chks)}"] = flat
        else:
            col = flat.split()[0].lower()
            if col not in cols:
                cols.append(col)
            if "not null" in low or "primary key" in low:
                nn.add(col)
            if "primary key" in low:
                uniqs[f"{tname}_pkey"] = f"PRIMARY KEY ({col})"
            if re.search(r"\bunique\b", low):
                uniqs[f"{tname}_{col}_key"] = f"UNIQUE ({col})"
            rm = re.search(
                r"references\s+public\.([a-z0-9_]+)\s*\([^)]+\)(?:\s*on\s+delete\s+(cascade|restrict|set\s+null|no\s+action))?",
                low,
            )
            if rm:
                fks[f"{tname}_{col}_fkey"] = (rm.group(1), (rm.group(2) or "no action"))


def _parse_functions_in_file(facts: SchemaFacts, mig_name: str, clean: str) -> None:
    pos = 0
    while True:
        m = _CREATE_FN_RE.search(clean, pos)
        if not m:
            break
        fname = m.group(1).lower()
        open_p = m.end() - 1
        close_p = find_matching_paren(clean, open_p)
        if close_p == -1:
            pos = m.end()
            continue
        as_m = re.search(r"\bas\s*(\$[a-z0-9_]*\$)", clean[close_p + 1:], re.I)
        if not as_m:
            pos = close_p + 1
            continue
        hdr = squash(clean[close_p + 1:close_p + 1 + as_m.start()])
        tag = as_m.group(1)
        body_start = close_p + 1 + as_m.end()
        body_end = clean.find(tag, body_start)
        if body_end == -1:
            pos = body_start
            continue
        body = clean[body_start:body_end]
        facts.winning_fns[fname] = (mig_name, hdr, body)
        # PostgreSQL default gives PUBLIC EXECUTE until revoked.
        facts.fn_auth_exec.setdefault(fname, True)
        facts.fn_anon_exec.setdefault(fname, True)
        pos = body_end + len(tag)

    # Dynamic pg_get_functiondef splice patches (e.g. 20261127120000, 20270118120100)
    for pm in re.finditer(r"pg_get_functiondef\(\s*'public\.([a-z0-9_]+)\s*\(", clean, re.I):
        fname = pm.group(1).lower()
        if fname in facts.winning_fns:
            prev_mig, prev_hdr, prev_body = facts.winning_fns[fname]
            facts.winning_fns[fname] = (f"{prev_mig}+{mig_name}", prev_hdr, prev_body + "\n" + clean)

    # Track function-level REVOKE / GRANT EXECUTE
    for rev in re.finditer(
        r"revoke\s+(?:all|execute)\s+on\s+function\s+public\.([a-z0-9_]+)\s*\([^;]*?\)\s+from\s+([^;]+);",
        clean, re.I,
    ):
        fname = rev.group(1).lower()
        roles = {r.strip().lower() for r in rev.group(2).split(",")}
        if "authenticated" in roles or "public" in roles:
            facts.fn_auth_exec[fname] = False
        if "anon" in roles or "public" in roles:
            facts.fn_anon_exec[fname] = False
    for gr in re.finditer(
        r"grant\s+(?:all|execute)\s+on\s+function\s+public\.([a-z0-9_]+)\s*\([^;]*?\)\s+to\s+([^;]+);",
        clean, re.I,
    ):
        fname = gr.group(1).lower()
        roles = {r.strip().lower() for r in gr.group(2).split(",")}
        if "authenticated" in roles or "public" in roles:
            facts.fn_auth_exec[fname] = True
        if "anon" in roles or "public" in roles:
            facts.fn_anon_exec[fname] = True


def touches_any_group_table(sql_body: str) -> bool:
    return any(re.search(rf"\b{re.escape(t)}\b", sql_body, re.I) for t in GROUP_TABLES)


def compute_measured(facts: SchemaFacts) -> dict[str, int]:
    total_cols = sum(len(facts.cols.get(t, ())) for t in GROUP_TABLES)
    total_checks = sum(len(facts.checks.get(t, {})) for t in GROUP_TABLES)
    exposure = 0
    for t in GROUP_TABLES:
        exposure += len(facts.group_policies.get(t, set()))
        exposure += len(facts.group_client_grants.get(t, set()))
        if t in facts.cols and t not in facts.rls_enabled:
            exposure += 1
        if t in facts.cols and t not in facts.group_revoked_all:
            exposure += 1

    gateway_fns = [fn for fn, (_, _, body) in sorted(facts.winning_fns.items()) if touches_any_group_table(body)]
    gw_legacy_writes = 0
    for fn in gateway_fns:
        body = facts.winning_fns[fn][2]
        gw_legacy_writes += len(
            re.findall(
                r"\b(?:insert\s+into|update|delete\s+from)\s+public\.(?:conversation_participants|conversations)\b",
                body, re.I,
            )
        )

    non_mls_cp = [
        fn for fn, (_, _, body) in sorted(facts.winning_fns.items())
        if "mls" not in fn and re.search(r"\bconversation_participants\b", body, re.I)
    ]
    non_mls_touch = [
        fn for fn, (_, _, body) in sorted(facts.winning_fns.items())
        if "mls" not in fn and touches_any_group_table(body)
    ]

    return {
        "additive MLS group-lifecycle server tables": len(facts.group_tables_found),
        "total columns across the three group-lifecycle tables": total_cols,
        "validated CHECK constraints across the three group-lifecycle tables": total_checks,
        "RLS policies or client table grants on the three group-lifecycle tables": exposure,
        "server-side proposal tables columns or functions": len(facts.proposal_tokens),
        "winning public functions referencing the three group-lifecycle tables": len(gateway_fns),
        "legacy membership mutations across MLS migrations and group-lifecycle functions": (
            len(facts.mls_legacy_mutations) + gw_legacy_writes
        ),
        "winning non-MLS public functions referencing conversation_participants": len(non_mls_cp),
        "winning non-MLS functions or Edge Functions referencing the three group-lifecycle tables": (
            len(non_mls_touch) + len(facts.edge_touch_group)
        ),
        "post-20270118120000 CREATE TABLE statements for the three group-lifecycle tables": (
            len(facts.post_restore_creates)
        ),
    }


def parse_measured_block(raw: str) -> tuple[dict[str, int] | None, list[str]]:
    lines = raw.split("\n")
    start = next((i for i, l in enumerate(lines) if l.startswith("MEASURED:")), None)
    if start is None:
        return None, [f"F2: {DOC} is missing its `MEASURED:` block"]
    block: list[str] = []
    i = start
    while i < len(lines) and lines[i] != "":
        line = lines[i]
        if i > start and not line.startswith("  "):
            return None, [f"F2: MEASURED continuation line {i + 1} must be indented by two spaces"]
        if len(line) > 104:
            return None, [f"F2: MEASURED line {i + 1} is {len(line)} columns (cap 104)"]
        block.append(line.strip())
        i += 1
    body = " ".join(block)[len("MEASURED:"):].strip()
    if not body or body.endswith(";"):
        return None, ["F2: malformed `MEASURED:` block (empty or trailing semicolon)"]
    parsed: dict[str, int] = {}
    for chunk in body.split(";"):
        item = chunk.strip()
        if "=" not in item:
            return None, [f"F2: malformed MEASURED entry `{item}` (expected `key=<int>`)"]
        key, val = item.split("=", 1)
        key = squash(key)
        val = val.strip()
        if not re.fullmatch(r"\d+", val):
            return None, [f"F2: MEASURED key `{key}` has non-integer value `{val}`"]
        if key in parsed:
            return None, [f"F2: duplicate MEASURED key `{key}`"]
        parsed[key] = int(val)
    return parsed, []


def f1_identity_and_layout(raw: str) -> list[str]:
    out: list[str] = []
    lines = raw.split("\n")
    for idx, line in enumerate(lines, 1):
        if "```" in line:
            out.append(f"F1: {DOC}:{idx} contains a fenced code block marker; keep evidence in prose and tables")
        if re.match(r"^[ \t]+`", line):
            out.append(f"F1: {DOC}:{idx} starts an indented continuation line with a backtick")
        if not line.lstrip().startswith("|") and len(line) > 118:
            out.append(f"F1: {DOC}:{idx} exceeds 118 columns ({len(line)} cols)")
        if _UNFINISHED.search(line):
            out.append(f"F1: {DOC}:{idx} carries an unfinished marker (`{_UNFINISHED.search(line).group(0)}`)")

    flat = squash(raw)
    for needle, label in (
        (f"**Box:** {BOX}", f"box header `{BOX}`"),
        ("closed by measurement on 2026-11-17 for its acceptance text", "dated closed-by-measurement stamp"),
        (DEMAND_VERBATIM, "verbatim roadmap demand"),
        (ACCEPTANCE_VERBATIM, "verbatim roadmap acceptance"),
        ("**Owned by:**", "`**Owned by:**` clause"),
        ("**Guarded by:**", "`**Guarded by:**` clause"),
        (GATE, f"self-citation `{GATE}`"),
    ):
        if needle not in flat:
            out.append(f"F1: {DOC} is missing its {label}")

    for sec in SECTIONS:
        if sec not in raw:
            out.append(f"F1: {DOC} is missing required section heading `{sec}`")
    for auth in AUTHORITIES:
        if auth not in raw:
            out.append(f"F1: {DOC} stops citing sibling authority `{auth}`")
    return out


def f2_measured(raw: str, truth: dict[str, int]) -> list[str]:
    parsed, errs = parse_measured_block(raw)
    if errs or parsed is None:
        return errs
    out: list[str] = []
    expected_set = set(MEASURED_KEYS)
    got_set = set(parsed)
    for extra in sorted(got_set - expected_set):
        out.append(f"F2: unknown MEASURED key `{extra}`")
    for missing in MEASURED_KEYS:
        if missing not in parsed:
            out.append(f"F2: missing MEASURED key `{missing}`")
        elif parsed[missing] != truth[missing]:
            out.append(
                f"F2: MEASURED `{missing}` says {parsed[missing]}, but the tree measures {truth[missing]}"
            )
    return out


def _box_state(roadmap_text: str, box_id: str) -> tuple[bool | None, int | None, str]:
    lines = roadmap_text.split("\n")
    for idx, line in enumerate(lines):
        m = re.match(rf"^- \[([ xX])\] \*\*{re.escape(box_id)}\b", line)
        if m:
            note = line
            j = idx + 1
            while j < len(lines) and (lines[j].startswith("  ") or lines[j].startswith("\t")):
                note += "\n" + lines[j]
                j += 1
            return (m.group(1).lower() == "x"), idx + 1, note
    return None, None, ""


def legacy_readability_intact(facts: SchemaFacts, truth: dict[str, int]) -> tuple[bool, list[str]]:
    reasons: list[str] = []
    if set(facts.group_tables_found) != set(GROUP_TABLES):
        reasons.append(f"group-lifecycle table set changed to {facts.group_tables_found}")
    if truth["RLS policies or client table grants on the three group-lifecycle tables"] != 0:
        reasons.append("at least one group-lifecycle table gained an RLS policy, client grant, or lost RLS/revoke")
    if truth["legacy membership mutations across MLS migrations and group-lifecycle functions"] != 0:
        reasons.append("an MLS migration or group-lifecycle function mutates legacy membership tables")
    if truth["winning non-MLS functions or Edge Functions referencing the three group-lifecycle tables"] != 0:
        reasons.append("a non-MLS function or Edge Function now depends on the MLS group-lifecycle tables")
    if truth["server-side proposal tables columns or functions"] != 0:
        reasons.append("a server-side proposal identifier landed while §4 still records zero")
    if truth["post-20270118120000 CREATE TABLE statements for the three group-lifecycle tables"] != 0:
        reasons.append("a post-20270118120000 CREATE TABLE landed while §5 still records zero")
    # §4's claim moved with P04-014: an empty welcome is now legal, a missing one is not. Both halves are checked,
    # in both directions, so neither the old mandatory-non-empty wording nor a silent relaxation of `not null`
    # can slip past this box.
    ev_checks = facts.checks.get("mls_group_commit_events", {})
    welcome_not_null = "welcome" in facts.not_null_cols.get("mls_group_commit_events", set())
    welcome_bounded = "mls_group_commit_events_welcome_bounded" in ev_checks
    welcome_nonempty = "mls_group_commit_events_welcome_nonempty" in ev_checks
    if not welcome_not_null or not welcome_bounded or welcome_nonempty:
        reasons.append(
            "mls_group_commit_events.welcome shape moved away from §4's `not null` + `..._welcome_bounded` "
            f"(not_null={welcome_not_null}, bounded={welcome_bounded}, nonempty={welcome_nonempty})"
        )
    for ltbl, pol_name, expected_using in (
        ("conversations", "Participants can read their conversations", "public.is_conversation_participant(id)"),
        (
            "conversation_participants",
            "Participants can read the members of their conversations",
            "public.is_conversation_participant(conversation_id)",
        ),
    ):
        if ltbl not in facts.legacy_rls:
            reasons.append(f"public.{ltbl} lost row level security")
        if ltbl in facts.legacy_auth_select_revoked:
            reasons.append(f"authenticated SELECT was revoked on public.{ltbl}")
        pol = facts.legacy_policies.get((ltbl, pol_name))
        if pol is None or pol[0] != "select" or "authenticated" not in pol[1] or pol[2].lower() != expected_using:
            reasons.append(f"public.{ltbl} lost its intact `{pol_name}` SELECT policy")
    icp = facts.winning_fns.get("is_conversation_participant")
    if icp is None or not re.search(r"\bpublic\.conversation_participants\b", icp[2], re.I) or touches_any_group_table(icp[2]):
        reasons.append("public.is_conversation_participant is missing or now depends on MLS group tables")
    for tg, fn in sorted(facts.cp_triggers.items()):
        body = facts.winning_fns.get(fn, ("", "", ""))[2]
        if re.search(r"\bmls_[a-z0-9_]+\b", body, re.I):
            reasons.append(f"conversation_participants trigger `{tg}` ({fn}) references an MLS object")
    for fk_name, (dst, _) in sorted(facts.cp_fks.items()):
        if dst.startswith("mls_"):
            reasons.append(f"conversation_participants FK `{fk_name}` points to MLS table `{dst}`")
    return (len(reasons) == 0), reasons


def f3_roadmap_coupling(root: Path, facts: SchemaFacts, truth: dict[str, int]) -> list[str]:
    rm_path = root / ROADMAP
    if not rm_path.is_file():
        return [f"F3: missing roadmap file `{ROADMAP}`"]
    rm_text = rm_path.read_text(encoding="utf-8")
    checked, _line, note = _box_state(rm_text, BOX)
    if checked is None:
        return [f"F3: cannot find task `{BOX}` in `{ROADMAP}`"]

    intact, reasons = legacy_readability_intact(facts, truth)
    out: list[str] = []
    if intact and not checked:
        out.append(f"F3: all P04-011 acceptance guards hold in the tree, but `{BOX}` is unchecked `[ ]` in `{ROADMAP}`")
    if not intact and checked:
        out.append(
            f"F3: `{BOX}` is checked `[x]` in `{ROADMAP}`, but a guard or documented zero shifted: "
            + "; ".join(reasons)
        )
    if not intact and not checked:
        out.append(
            f"F3: `{DOC}` still declares `{BOX}` closed while tree state shifted: " + "; ".join(reasons)
        )
    if checked:
        for req in (DOC, GATE, DEMAND_VERBATIM, ACCEPTANCE_VERBATIM, "MEASURED 2026-11-17"):
            if req not in note:
                out.append(f"F3: `{BOX}` roadmap entry is missing `{req}`")

    for sib in OPEN_SIBLINGS:
        s_checked, _, _ = _box_state(rm_text, sib)
        if s_checked is None:
            out.append(f"F3: referenced open sibling `{sib}` is missing from `{ROADMAP}`")
        elif s_checked:
            out.append(
                f"F3: sibling `{sib}` is now `[x]` in `{ROADMAP}`, so `{DOC}` must drop its open-box deferral to `{sib}`"
            )
    return out


_TABLE_ROW_SPLIT = re.compile(r"\s*\|\s*")
_CODE_SPAN = re.compile(r"`([^`\n]+)`")
_DIRECT_CITE = re.compile(
    r"(?P<file>(?:[A-Za-z0-9_./-]+/)?[A-Za-z0-9_-]+\.(?:sql|kt|rs|ts|md)):(?P<ranges>\d+(?:-\d+)?(?:\s*,\s*\d+(?:-\d+)?)*)"
)
_BARE_CITE = re.compile(r"(?<![A-Za-z0-9_./:-]):(?P<a>\d+)(?:-(?P<b>\d+))?\b")


def f4_tables_and_cites(root: Path, raw: str, facts: SchemaFacts) -> list[str]:
    out: list[str] = []
    lines = raw.split("\n")

    # §1 schema table — exact 3 table rows
    schema_rows: dict[str, list[str]] = {}
    hop_rows: dict[str, list[str]] = {}
    for line in lines:
        s = line.strip()
        if not (s.startswith("|") and s.endswith("|")):
            continue
        cells = [c.strip() for c in _TABLE_ROW_SPLIT.split(s.strip("|"))]
        if len(cells) == 7 and cells[0].startswith("`public.mls_"):
            schema_rows[cells[0].strip("`").removeprefix("public.")] = cells
        elif len(cells) == 4 and cells[0].isdigit():
            hop_rows[cells[0]] = cells

    if set(schema_rows) != set(GROUP_TABLES):
        out.append(f"F4: §1 schema table lists {sorted(schema_rows)}, expected {list(GROUP_TABLES)}")
    else:
        for t in GROUP_TABLES:
            cells = schema_rows[t]
            got_cols = len(facts.cols.get(t, ()))
            if cells[2] != str(got_cols):
                out.append(f"F4: §1 row `{t}` says cols={cells[2]}, tree has {got_cols}")
            got_chks = len(facts.checks.get(t, {}))
            if not cells[4].startswith(f"**{got_chks}**:"):
                out.append(f"F4: §1 row `{t}` CHECK cell must start with `**{got_chks}**:`")
            if "RLS on" not in cells[6] or "**0** policies" not in cells[6] or "revoke all" not in cells[6]:
                out.append(f"F4: §1 row `{t}` lost its `RLS on, **0** policies, revoke all` access cell")

    expected_hop_ids = [h[0] for h in HOPS]
    if sorted(hop_rows, key=int) != expected_hop_ids:
        out.append(f"F4: §2 hop table rows are {sorted(hop_rows)}, expected {expected_hop_ids}")
    else:
        for hid, src_checks, row_tokens in HOPS:
            row_text = " | ".join(hop_rows[hid])
            for tok in row_tokens:
                if tok not in row_text:
                    out.append(f"F4: §2 hop {hid} no longer mentions `{tok}`")
            for rel, pat in src_checks:
                fpath = root / rel
                if not fpath.is_file():
                    out.append(f"F4: §2 hop {hid} target `{rel}` is missing")
                    continue
                src = fpath.read_text(encoding="utf-8")
                cleaned = strip_sql_comments(src) if rel.endswith(".sql") else src
                if not re.search(pat, squash(cleaned), re.I):
                    out.append(f"F4: §2 hop {hid} source `{rel}` no longer matches `{pat}`")

    # Citations — line-local only!
    seen_ranges: set[tuple[str, int, int]] = set()
    file_cache: dict[str, list[str]] = {}

    def get_lines(rel: str) -> list[str] | None:
        if rel not in file_cache:
            fp = root / rel
            if not fp.is_file():
                return None
            file_cache[rel] = fp.read_text(encoding="utf-8").split("\n")
        return file_cache[rel]

    for line_no, line in enumerate(lines, 1):
        # Track direct cites and ensure no orphan bare `:123` appears without a file earlier on the SAME line.
        direct_spans: list[tuple[int, int, str]] = []
        for dm in _DIRECT_CITE.finditer(line):
            fname = dm.group("file")
            rel = RESOLVABLE_FILES.get(fname)
            if rel is None:
                out.append(f"F4: {DOC}:{line_no} cites unresolvable file `{fname}`")
                continue
            direct_spans.append((dm.start(), dm.end(), rel))
            flines = get_lines(rel)
            if flines is None:
                out.append(f"F4: {DOC}:{line_no} cites missing file `{rel}`")
                continue
            for part in dm.group("ranges").split(","):
                part = part.strip()
                if "-" in part:
                    a_s, b_s = part.split("-", 1)
                    a, b = int(a_s), int(b_s)
                else:
                    a = b = int(part)
                seen_ranges.add((rel, a, b))
                if a < 1 or b < a or b > len(flines):
                    out.append(f"F4: {DOC}:{line_no} cites `{fname}:{part}` outside 1..{len(flines)}")
                elif not "".join(flines[a - 1:b]).strip():
                    out.append(f"F4: {DOC}:{line_no} cites blank range `{fname}:{part}`")

        for bm in _BARE_CITE.finditer(line):
            if any(s <= bm.start() < e for s, e, _ in direct_spans):
                continue
            # Line-local inheritance: allowed only if a resolvable file appears earlier on THIS physical line.
            prior = [
                rel for s, _, rel in direct_spans if s < bm.start()
            ]
            if not prior:
                for fm in re.finditer(r"(?:[A-Za-z0-9_./-]+/)?[A-Za-z0-9_-]+\.(?:sql|kt|rs|ts|md)", line[:bm.start()]):
                    if fm.group(0) in RESOLVABLE_FILES:
                        prior.append(RESOLVABLE_FILES[fm.group(0)])
            if not prior:
                out.append(
                    f"F4: {DOC}:{line_no} carries bare citation `{bm.group(0)}` with no filename earlier on the same line"
                )
                continue
            rel = prior[-1]
            a = int(bm.group("a"))
            b = int(bm.group("b") or bm.group("a"))
            seen_ranges.add((rel, a, b))
            flines = get_lines(rel)
            if flines is None or a < 1 or b < a or b > len(flines):
                out.append(f"F4: {DOC}:{line_no} bare citation `{bm.group(0)}` out of bounds for `{rel}`")
            elif not "".join(flines[a - 1:b]).strip():
                out.append(f"F4: {DOC}:{line_no} bare citation `{bm.group(0)}` points at blank lines in `{rel}`")

    for (rel, a, b), needle in PINS.items():
        if (rel, a, b) not in seen_ranges:
            out.append(f"F4: {DOC} dropped pinned citation `{Path(rel).name}:{a}`" + (f"-{b}" if b != a else ""))
            continue
        flines = get_lines(rel)
        if flines is None or b > len(flines):
            out.append(f"F4: pinned range `{rel}:{a}-{b}` is missing or out of bounds")
            continue
        snippet = "\n".join(flines[a - 1:b])
        if not re.search(needle, snippet):
            out.append(f"F4: pinned range `{rel}:{a}-{b}` no longer matches `{needle}`")

    return out


def f5_structural_contracts(root: Path, facts: SchemaFacts) -> list[str]:
    out: list[str] = []

    # 1. Exact column lists, CHECK counts, unique keys, and surviving FKs on the 3 additive tables
    for t, exp_cols in EXPECTED_COLS.items():
        got = tuple(facts.cols.get(t, ()))
        if got != exp_cols:
            out.append(f"F5: `public.{t}` columns are {list(got)}, expected {list(exp_cols)}")
        got_chk = len(facts.checks.get(t, {}))
        if got_chk != EXPECTED_CHECKS[t]:
            out.append(f"F5: `public.{t}` has {got_chk} CHECK constraints, expected {EXPECTED_CHECKS[t]}")

    ev_uniqs = facts.uniques.get("mls_group_commit_events", {})
    # P04-014 replaces the epoch-unique rule with sequence-unique: two candidates may now claim the same prior
    # epoch, and the DS order — not the target epoch — is what cannot fork. Both rules still stop a distinct kind
    # of duplicate, so the page has to keep the sequence one and stop asserting the epoch one.
    for cname, cols_pat in (
        ("mls_group_commit_events_sequence_unique", r"unique\s*\(\s*conversation_id\s*,\s*group_id\s*,\s*commit_seq\s*\)"),
        ("mls_group_commit_events_hash_unique", r"unique\s*\(\s*conversation_id\s*,\s*group_id\s*,\s*commit_hash\s*\)"),
    ):
        if cname not in ev_uniqs or not re.search(cols_pat, ev_uniqs[cname], re.I):
            out.append(f"F5: `mls_group_commit_events` lost `{cname}` ({cols_pat})")

    ack_pk = facts.uniques.get("mls_group_commit_acknowledgements", {}).get("mls_group_commit_acknowledgements_pkey", "")
    if not re.search(r"primary\s+key\s*\(\s*receipt_id\s*,\s*user_id\s*,\s*device_id\s*\)", ack_pk, re.I):
        out.append("F5: `mls_group_commit_acknowledgements` lost composite PK `(receipt_id, user_id, device_id)`")
    ack_idxs = {n for n, _ in facts.extra_indexes.get("mls_group_commit_acknowledgements", ())}
    if "mls_group_commit_ack_user_device_epoch_idx" not in ack_idxs:
        out.append("F5: `mls_group_commit_acknowledgements` lost `mls_group_commit_ack_user_device_epoch_idx`")

    expected_fks = {
        "mls_conversation_groups": {
            "mls_conversation_groups_conversation_id_fkey": ("conversations", "cascade"),
            "mls_conversation_groups_created_by_fkey": ("profiles", "restrict"),
        },
        "mls_group_commit_events": {
            "mls_group_commit_events_conversation_id_fkey": ("conversations", "cascade"),
            "mls_group_commit_events_group_id_fkey": ("mls_conversation_groups", "cascade"),
        },
        "mls_group_commit_acknowledgements": {
            "mls_group_commit_acknowledgements_receipt_id_fkey": ("mls_group_commit_events", "cascade"),
            "mls_group_commit_acknowledgements_user_id_fkey": ("profiles", "cascade"),
        },
    }
    for t, efks in expected_fks.items():
        if facts.fks.get(t, {}) != efks:
            out.append(f"F5: surviving FKs on `public.{t}` are {facts.fks.get(t, {})}, expected {efks}")

    if "handoff_mls_group_creator_before_profile_delete" not in facts.profiles_triggers:
        out.append("F5: `public.profiles` lost trigger `handoff_mls_group_creator_before_profile_delete`")

    # 2. Exact 8 gateway functions + security definer + search_path + execute grants + non-scrubbing ack
    gateway = {fn for fn, (_, _, body) in facts.winning_fns.items() if touches_any_group_table(body)}
    if gateway != EXPECTED_GATEWAY:
        out.append(f"F5: winning gateway functions are {sorted(gateway)}, expected {sorted(EXPECTED_GATEWAY)}")
    for fn in sorted(EXPECTED_GATEWAY):
        entry = facts.winning_fns.get(fn)
        if entry is None:
            continue
        _, hdr, _ = entry
        if "security definer" not in hdr.lower() or "set search_path = ''" not in hdr.lower():
            out.append(f"F5: gateway function `public.{fn}` must remain `security definer set search_path = ''`")
        if facts.fn_anon_exec.get(fn, False):
            out.append(f"F5: gateway function `public.{fn}` must not grant EXECUTE to `anon`")
        want_auth = fn in GATEWAY_RPCS
        if facts.fn_auth_exec.get(fn, False) != want_auth:
            out.append(f"F5: `public.{fn}` authenticated EXECUTE is {facts.fn_auth_exec.get(fn)}, expected {want_auth}")

    if not facts.has_drop_2arg_events:
        out.append("F5: 2-arg `get_mls_group_commit_events(uuid, bigint)` drop statement is missing")

    ev_body = squash(facts.winning_fns.get("get_mls_group_commit_events", ("", "", ""))[2])
    for pat, desc in (
        (r"order\s+by\s+o\.commit_seq\s+asc", "commit_seq-ascending window ordering"),
        (r"e\.recipient_device_ids\s*&&\s*my_devices", "per-device Welcome redaction"),
        (r"cardinality\(e\.recipient_device_ids\)\s*=\s*0", "empty-recipient legacy Welcome fallback (§4)"),
    ):
        if not re.search(pat, ev_body, re.I):
            out.append(f"F5: winning `get_mls_group_commit_events` changed `{desc}`")

    ack_body = squash(facts.winning_fns.get("acknowledge_mls_group_commit", ("", "", ""))[2])
    if re.search(r"\b(?:update|delete\s+from)\s+public\.mls_group_commit_events\b", ack_body, re.I):
        out.append("F5: `acknowledge_mls_group_commit` now mutates `mls_group_commit_events`; update §4's non-scrubbing disclosure")

    # 3. Legacy readability witnesses across SQL, Kotlin core/network, core/data, and Edge Functions
    if len(facts.cp_cols) != 11 or "group_key_membership_token" not in facts.cp_cols:
        out.append(f"F5: `conversation_participants` columns shifted ({len(facts.cp_cols)}: {facts.cp_cols})")
    if len(facts.cp_triggers) != 9:
        out.append(f"F5: `conversation_participants` trigger count is {len(facts.cp_triggers)}, expected 9")
    if len(facts.conv_triggers) != 3:
        out.append(f"F5: `conversations` trigger count is {len(facts.conv_triggers)}, expected 3")
    for tg, fn in sorted(facts.conv_triggers.items()):
        if re.search(r"\bmls_[a-z0-9_]+\b", facts.winning_fns.get(fn, ("", "", ""))[2], re.I):
            out.append(f"F5: `conversations` trigger `{tg}` ({fn}) references an MLS object")

    for fn in (*CORE_LEGACY_READERS, *LEGACY_MUTATORS):
        entry = facts.winning_fns.get(fn)
        if entry is None:
            out.append(f"F5: legacy function `public.{fn}` is missing from migrations")
        elif touches_any_group_table(entry[2]):
            out.append(f"F5: legacy function `public.{fn}` now references an MLS group-lifecycle table")
        elif not facts.fn_auth_exec.get(fn, False):
            out.append(f"F5: legacy function `public.{fn}` lost `authenticated` EXECUTE")

    dir_path = root / DIR_SRC
    if dir_path.is_file():
        dsrc = dir_path.read_text(encoding="utf-8")
        for rpc in CLIENT_GROUP_RPCS:
            if f'"{rpc}"' not in dsrc:
                out.append(f"F5: `{DIR_SRC}` dropped `.rpc(\"{rpc}\")`")
        for t in GROUP_TABLES:
            if re.search(rf'\.from\(\s*"{re.escape(t)}"', dsrc):
                out.append(f"F5: `{DIR_SRC}` attempts direct PostgREST `.from(\"{t}\")` access")

    for net_rel in (CONV_NET, GRP_NET, GKEY_NET):
        np = root / net_rel
        if not np.is_file():
            out.append(f"F5: missing legacy network data source `{net_rel}`")
            continue
        ntxt = np.read_text(encoding="utf-8")
        for t in (*GROUP_TABLES, *CLIENT_GROUP_RPCS):
            if t in ntxt:
                out.append(f"F5: legacy data source `{net_rel}` now references `{t}`")

    if len(facts.edge_all) != 4:
        out.append(f"F5: Edge Function count is {len(facts.edge_all)}, expected 4")
    if tuple(facts.edge_cp) != PARTICIPANT_EDGE_FNS:
        out.append(f"F5: Edge Functions reading `conversation_participants` are {facts.edge_cp}, expected {list(PARTICIPANT_EDGE_FNS)}")

    # 4. §5 filename-order replay inversion witness
    for t in GROUP_TABLES:
        birth = facts.table_birth_file.get(t, "")
        if not birth or birth >= RESTORE_NAME:
            out.append(f"F5: `{t}` birth file `{birth}` no longer sorts before `{RESTORE_NAME}`; revisit §5")
    if not facts.restore_drops_mls_fns or not facts.restore_drops_mls_tables:
        out.append(f"F5: `{RESTORE_NAME}` no longer carries both dynamic MLS function/table drop loops described in §5")

    return out


def strip_non_prose(raw: str) -> str:
    kept: list[str] = []
    in_meas = False
    for line in raw.split("\n"):
        if line.startswith("MEASURED:"):
            in_meas = True
            continue
        if in_meas:
            if line == "":
                in_meas = False
            continue
        if line.lstrip().startswith(("|", "#")) or line.strip() == "---":
            continue
        kept.append(line)
    joined = "\n".join(kept)
    return re.sub(r"`[^`\n]*`", " ", joined)


def f6_overreach(raw: str) -> list[str]:
    out: list[str] = []
    text = strip_non_prose(raw)
    for para in re.split(r"\n\s*\n", text):
        flat = squash(para)
        if not flat:
            continue
        for sent in re.split(r"(?<=[.!?])\s+|;\s+", flat):
            for label, sub_re, pred_re in OVERREACH_RULES:
                pm = pred_re.search(sent)
                if not pm:
                    continue
                if not sub_re.search(sent):
                    continue
                # Accept honest denials carrying a negator anywhere before the end of the predicate.
                if _NEG.search(sent[:pm.end()]):
                    continue
                out.append(f"F6: overreach ({label}) in sentence: \"{sent[:120]}\"")
    return out


def count_rust_tests(root: Path) -> int:
    ndir = root / NATIVE_DIR
    if not ndir.is_dir():
        return 0
    total = 0
    for rs in sorted(ndir.glob("*.rs")):
        txt = re.sub(r"/\*.*?\*/", " ", rs.read_text(encoding="utf-8"), flags=re.DOTALL)
        txt = re.sub(r"//[^\n]*", "", txt)
        total += len(re.findall(r"#\[\s*test\s*\]", txt))
    return total


def baseline_tools_counts(root: Path) -> set[int]:
    bp = root / BASELINE
    if not bp.is_file():
        return set()
    for line in bp.read_text(encoding="utf-8").split("\n"):
        if "discover -s tools" in line and line.lstrip().startswith("|"):
            head = line.split(").", 1)[0]
            return {int(n) for n in re.findall(r"\b(\d{2,5})\b", head) if not n.startswith("202")}
    return set()


def f7_live_read_and_layers(root: Path, raw: str, facts: SchemaFacts, truth: dict[str, int]) -> list[str]:
    out: list[str] = []
    direct_n = truth["winning non-MLS public functions referencing conversation_participants"]
    helper_n = sum(
        1 for fn, (_, _, body) in facts.winning_fns.items()
        if "mls" not in fn
        and not re.search(r"\bconversation_participants\b", body, re.I)
        and "conversation_participants" in body.lower()
    )

    # §6 deployed catalog read-back
    if "## 6." in raw and "## 7." in raw:
        sec6 = squash(raw.split("## 6.", 1)[1].split("## 7.", 1)[0])
        for req in (
            "2026-11-17",
            "select-only",
            PROJECT_REF,
            "pg_get_constraintdef",
            "pg_policy",
            "pg_trigger",
            "pg_proc",
            "role_table_grants",
            "supabase_migrations.schema_migrations",
            "mls_group_commit_events_group_matches_conversation UNIQUE (conversation_id, group_id, epoch)",
            "mls_group_commit_events_hash_unique UNIQUE (conversation_id, group_id, commit_hash)",
            "proposal_relations = 0",
            "proposal_columns = 0",
            "proposal_functions = 0",
            "legacy_funcs_touching_mls_group_tables = 0",
            f"**{direct_n}** non-MLS",
            f"direct_table_refs = {direct_n}",
            f"signal_helper_only = {helper_n}",
            f"ilike_total = {direct_n + helper_n}",
            "20270118131600",
        ):
            if req not in sec6:
                out.append(f"F7: §6 deployed catalog read-back is missing `{req}`")
        if re.search(r"\bno\s+(?:live|deployed|catalog)\s+read\b", sec6, re.I):
            out.append("F7: §6 simultaneously reports a live read-back and denies that one ran")

    flat = squash(raw)
    if STATUS_MARKER not in flat:
        return out + [f"F7: {DOC} is missing `{STATUS_MARKER}`"]
    if NONCLAIMS_MARKER not in flat:
        return out + [f"F7: {DOC} is missing `{NONCLAIMS_MARKER}`"]

    tail = flat.split(STATUS_MARKER, 1)[1]
    layer_zone, nonclaims = tail.split(NONCLAIMS_MARKER, 1)

    positions = sorted((layer_zone.find(f"`{lay}`:"), lay) for lay in LAYERS if f"`{lay}`:" in layer_zone)
    present = {lay for _, lay in positions}
    for lay in LAYERS:
        if lay not in present:
            out.append(f"F7: `{STATUS_MARKER}` is missing a verdict for `{lay}`")

    slices: dict[str, str] = {}
    for idx, (pos, lay) in enumerate(positions):
        end = positions[idx + 1][0] if idx + 1 < len(positions) else len(layer_zone)
        slices[lay] = layer_zone[pos + len(f"`{lay}`:"):end].strip()

    for lay, txt in slices.items():
        u_m = _UNRUN.search(txt)
        r_m = _RAN.search(txt)
        if u_m and (not r_m or u_m.start() <= r_m.start()):
            continue
        if r_m:
            if not (_ISO_DATE.search(txt) and _TEST_COUNT.search(txt)):
                out.append(f"F7: `{lay}` reads as executed without both an ISO date and `Ran N tests` count")
            continue
        out.append(f"F7: `{lay}` verdict is neither a clear non-run admission nor a dated run with counts")

    # Specific cross-file pegs
    if "gradle" in slices:
        if not _UNRUN.search(slices["gradle"]):
            out.append("F7: `gradle` must admit no fresh run in this sandbox")
        hp = root / HANDOFF
        if GRADLE_QUOTE not in slices["gradle"] or (hp.is_file() and GRADLE_QUOTE not in hp.read_text(encoding="utf-8")):
            out.append("F7: `gradle` verdict lost its verbatim AUDIT-398 count quote from `e2ee-owner-handoff.md`")

    if "cargo" in slices:
        if not _UNRUN.search(slices["cargo"]):
            out.append("F7: `cargo` must admit not re-run in this sandbox")
        rust_n = count_rust_tests(root)
        cm = re.search(r"\*\*(\d+)\*\*\s+`#\[test\]`", slices["cargo"])
        if not cm or int(cm.group(1)) != rust_n:
            out.append(f"F7: `cargo` `#[test]` count disagrees with `{NATIVE_DIR}` (expected **{rust_n}**)")

    if "unit-test" in slices:
        um = _TEST_COUNT.search(slices["unit-test"])
        known = baseline_tools_counts(root)
        if not um or not _ISO_DATE.search(slices["unit-test"]):
            out.append("F7: `unit-test` must cite a dated `Ran N tests` result")
        elif known and int(um.group(1)) not in known:
            out.append(
                f"F7: `unit-test` cites `Ran {um.group(1)} tests`, which is not recorded in `{BASELINE}`'s discover row"
            )

    for lay in ("device", "probe"):
        if lay in slices and not _UNRUN.search(slices[lay]):
            out.append(f"F7: `{lay}` must admit not run / blocked")

    for req in (
        "proposals",
        "welcomeless",
        "acknowledge_mls_group_commit",
        "P04-014",
        "P04-015",
        "20270118120000_restore_qr_e2ee.sql",
        "gradle",
        "cargo",
        "device",
        "probe",
    ):
        if req not in nonclaims:
            out.append(f"F7: `{NONCLAIMS_MARKER}` dropped required disclosure token `{req}`")

    return out


def evaluate(root: Path = ROOT) -> tuple[list[str], dict[str, int]]:
    doc_path = root / DOC
    facts = collect_schema_facts(root)
    truth = compute_measured(facts)
    if not doc_path.is_file():
        return [f"F1: missing evidence page `{DOC}`"], truth
    raw = doc_path.read_text(encoding="utf-8")
    findings: list[str] = []
    findings.extend(f1_identity_and_layout(raw))
    findings.extend(f2_measured(raw, truth))
    findings.extend(f3_roadmap_coupling(root, facts, truth))
    findings.extend(f4_tables_and_cites(root, raw, facts))
    findings.extend(f5_structural_contracts(root, facts))
    findings.extend(f6_overreach(raw))
    findings.extend(f7_live_read_and_layers(root, raw, facts, truth))
    return findings, truth


def main(argv: list[str]) -> int:
    report = "--report" in argv[1:]
    extra = [a for a in argv[1:] if a != "--report"]
    if extra:
        print(f"usage: python3 {GATE} [--report]", file=sys.stderr)
        return 2
    findings, truth = evaluate(ROOT)
    if report:
        for k in MEASURED_KEYS:
            print(f"  {k}={truth[k]}")
    if findings:
        for f in findings:
            print(f"FAIL: {f}", file=sys.stderr)
        print(f"FAIL: {BOX} gate failed with {len(findings)} finding(s)", file=sys.stderr)
        return 1
    print(
        f"PASS: {BOX} ({DOC}) — {len(MEASURED_KEYS)} figures, {len(PINS)} pins, "
        f"{len(HOPS)} hops, {len(OVERREACH_RULES)} overreach rules verified"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
