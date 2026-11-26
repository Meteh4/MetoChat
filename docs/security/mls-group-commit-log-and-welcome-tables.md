# Additive MLS group commit-log and Welcome delivery tables — and why legacy membership stays untouched

**Box:** P04-011 — **closed by measurement on 2026-11-17 for its acceptance text, with the absent proposal lane, the
inline Welcome trade-offs, and the filename-order replay inversion written down.** Add additive server tables for
the per-group ordered commit/proposal log and Welcome delivery. **Acceptance:** legacy membership remains readable
during expansion. The acceptance holds unconditionally in both the migration tree and the deployed project
`wflcfgmqwymgqnuuxwqc`: three additive, deny-by-default server tables carry the opaque per-conversation `GroupId`,
the epoch-ordered commit log with its inline Welcome envelope and recipient-device list, and the post-merge Welcome
acknowledgement ledger (§1, §2), while `public.conversation_participants` and `public.conversations` keep their
original `SELECT` policies, privileges, columns, triggers, and all **48** winning non-MLS functions querying
`public.conversation_participants` directly (plus **8** `handle_*` callers of `signal_conversation_participants`,
**56** routines total) with **0** dependencies on the new tables (§3). What the demand names beyond the acceptance is
written
down honestly rather than smoothed over: the server stores **0** proposal tables, columns, or functions; Welcome
bytes live inline on a `not null` commit column rather than in a disposable per-device mailbox; order is keyed on
`epoch` rather than on a separate DS sequence column (§4); and the `20261114*` creation files sort before
`20270118120000_restore_qr_e2ee.sql`, leaving **0** post-restore `CREATE TABLE` statements for a clean
filename-order replay (§5). **Owned by:** `supabase/migrations/20261114143610_mls_group_lifecycle.sql`,
`supabase/migrations/20261114143626_mls_group_welcome_acknowledgements.sql`,
`supabase/migrations/20261114144144_mls_group_lifecycle_runtime_hardening.sql`,
`supabase/migrations/20261114173908_mls_account_deletion_handoff.sql`,
`supabase/migrations/20270118130700_mls_group_commit_event_paging.sql`, and
`supabase/migrations/20270118130800_mls_group_commit_welcome_redaction.sql`, paired on the client with
`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt` and
`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt`, while legacy
membership stays on `supabase/migrations/20261008120000_social_graph_and_conversations.sql`, `core/network`, and
`supabase/functions`. **Guarded by:** `tools/verify-mls-group-commit-log-and-welcome-tables.py`, citing rather than
re-owning `docs/adr/0068-mls-group-lifecycle-and-admin-authority.md` (`tools/verify-group-lifecycle-adr.py`),
`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md`, `docs/qa/p04-012-admin-sql-authority.md`
(`tools/verify-admin-sql-authority.py`), `tools/verify-mls-group-commit-paging.py` (`P03-049` and `P03-096`),
`docs/security/mls-rotation-on-removal-revocation-and-compromise.md` (`P04-010` and `P04-068`),
`docs/qa/p09-013-rollback-limits.md` (`tools/verify-rollback-limits-doc.py`), and open siblings `P04-014`
(`MetoChat_E2EE_Remediation_Roadmap.md:1448`) and `P04-015` (`MetoChat_E2EE_Remediation_Roadmap.md:1450`).

MEASURED: additive MLS group-lifecycle server tables=3; total columns across the three
  group-lifecycle tables=27; validated CHECK constraints across the three group-lifecycle
  tables=12; RLS policies or client table grants on the three group-lifecycle tables=0;
  server-side proposal tables columns or functions=0; winning public functions referencing
  the three group-lifecycle tables=8; legacy membership mutations across MLS migrations and
  group-lifecycle functions=0; winning non-MLS public functions referencing
  conversation_participants=48; winning non-MLS functions or Edge Functions referencing the
  three group-lifecycle tables=0; post-20270118120000 CREATE TABLE statements for the three
  group-lifecycle tables=0

---

## 1. The three additive tables and their deny-by-default envelope

The Delivery Service installs **3** additive `public` tables for MLS group state (**27** columns, **12** validated
`CHECK` constraints, **7** indexes of which **6** are unique, and **6** surviving outbound foreign keys).
P04-014 grew the commit log by three columns — `commit_seq`, `claimed_prior_epoch`, and `supersedes_seq` —
and replaced the epoch-unique rule with `UNIQUE (conversation_id, group_id, commit_seq)`, so two candidates
may now claim the same prior epoch while the Delivery Service's own append order still cannot fork. None of
the three grants direct PostgREST access: every table runs `enable row level security` and
`revoke all ... from anon, authenticated`, leaving **0** RLS policies and **0** client table privileges so all reads
and writes pass through `SECURITY DEFINER` routines with `set search_path = ''`.

| table | birth site | cols | primary and unique keys | CHECK constraints | surviving outbound foreign keys | access posture |
| --- | --- | --- | --- | --- | --- | --- |
| `public.mls_conversation_groups` | `20261114143610_mls_group_lifecycle.sql:7-18` | 5 | `PRIMARY KEY (conversation_id)`; `UNIQUE (group_id)` | **2**: `group_id <> '' and char_length(group_id) <= 512`; `leaf_count between 1 and 150` | `conversations(id) ON DELETE CASCADE`; `profiles(id) ON DELETE RESTRICT` | RLS on, **0** policies, `revoke all` from `anon, authenticated` |
| `public.mls_group_commit_events` | `20261114143610_mls_group_lifecycle.sql:20-50`, resized by `20270118131700_mls_group_commit_sequence.sql:9-53` | 15 | `PRIMARY KEY (id)`; `UNIQUE (conversation_id, group_id, commit_seq)`; `UNIQUE (conversation_id, group_id, commit_hash)` | **6**: `epoch >= 1`; `commit` 1..6,000,000 chars; `commit_hash` 64 lowercase hex; `welcome` 0..6,000,000 chars; UUIDv4 `sender_device_id`; `commit_seq > 0` | `conversations(id) ON DELETE CASCADE`; `mls_conversation_groups(group_id) ON DELETE CASCADE` | RLS on, **0** policies, `revoke all` from `anon, authenticated` |
| `public.mls_group_commit_acknowledgements` | `20261114143626_mls_group_welcome_acknowledgements.sql:8-30` | 7 | `PRIMARY KEY (receipt_id, user_id, device_id)`; plus btree `(user_id, device_id, acknowledged_at)` | **4**: UUIDv4 `device_id`; `epoch >= 1`; `commit_hash` 64 lowercase hex; `group_id <> ''` | `mls_group_commit_events(id) ON DELETE CASCADE`; `profiles(id) ON DELETE CASCADE` | RLS on, **0** policies, `revoke all` from `anon, authenticated` |

Three column-level details explain how the schema divides directory metadata, commit order, and Welcome delivery:

- **One-to-one opaque group directory (`mls_conversation_groups`).** Its 5 columns are `conversation_id`,
`group_id`, `created_by`, `leaf_count` (`default 1`), and `created_at`
(`20261114143610_mls_group_lifecycle.sql:8-12`). Primary key `conversation_id` and `unique` `group_id` bind at most
one MLS group to one conversation, and `get_or_create_mls_group` generates `group_id` as
`encode(uuid_send(gen_random_uuid()), 'base64')` rather than deriving it from the conversation UUID
(`20261114143610_mls_group_lifecycle.sql:90`).
- **Ordered commit and inline Welcome log (`mls_group_commit_events`).** Its 12 columns are `id`, `conversation_id`,
`group_id`, `epoch`, `commit`, `commit_hash`, `welcome`, `sender_user_id`, `sender_device_id`, `key_packages`
(`default '{}'`), `recipient_device_ids` (`default '{}'`, restated idempotently at
`20261114143610_mls_group_lifecycle.sql:45-46`), and `accepted_at` (`20261114143610_mls_group_lifecycle.sql:21-32`).
The two composite unique constraints `mls_group_commit_events_group_matches_conversation` on
`(conversation_id, group_id, epoch)` and `mls_group_commit_events_hash_unique` on
`(conversation_id, group_id, commit_hash)` (`20261114143610_mls_group_lifecycle.sql:41-42`) prevent both forked
epochs and re-admission of identical commit bytes under a later epoch.
- **Erasure-safe foreign keys (`20261114173908_mls_account_deletion_handoff.sql`).** Only one post-creation DDL
statement amends the three tables: `20261114173908_mls_account_deletion_handoff.sql:24-25` drops
`mls_group_commit_events_sender_user_id_fkey` so an accepted commit keeps its original sender UUID after profile
erasure without failing deletion or forging attribution, while the `before delete on public.profiles` trigger
`handoff_mls_group_creator_before_profile_delete` (`20261114173908_mls_account_deletion_handoff.sql:83-86`) moves
`mls_conversation_groups.created_by` to the earliest surviving participant
(`order by cp.joined_at asc, cp.user_id asc`) or deletes an empty group binding before
`mls_conversation_groups_created_by_fkey` (`on delete restrict`) can abort erasure
(`20261114173908_mls_account_deletion_handoff.sql:51-71`). Meanwhile, `mls_group_commit_acknowledgements` carries 7
columns — `receipt_id`, `user_id`, `device_id`, `group_id`, `epoch`, `commit_hash`, and `acknowledged_at`
(`20261114143626_mls_group_welcome_acknowledgements.sql:9-15`) — plus its non-unique index
`mls_group_commit_ack_user_device_epoch_idx` (`20261114143626_mls_group_welcome_acknowledgements.sql:26-27`), and
cascades cleanly on both event and profile deletion.

## 2. Ordered commit log, Welcome delivery, and the eight-function gateway

Exactly **6** winning `public` functions touch any of the three tables — four client-callable group-lifecycle RPCs,
one application-message RPC that reads the latest committed epoch, and one non-callable erasure trigger helper —
matched on the client by four RPC bindings in `MlsDeviceDirectorySource.kt`.

| # | hop | site | what touches the additive tables |
| --- | --- | --- | --- |
| 1 | bind group id | `20261114143610_mls_group_lifecycle.sql:58-100` | `get_or_create_mls_group` gates on `conversation_participants` and `group_e2ee_enabled`, locks `mls_conversation_groups` `for update`, inserts `on conflict (conversation_id) do nothing`, and returns the opaque `group_id` |
| 2 | order commit | `20261114144144_mls_group_lifecycle_runtime_hardening.sql:72-123` | `accept_mls_group_commit` locks `mls_conversation_groups` `for update`, recomputes `sha256(decode(p_commit, 'base64'))` (`EM018`), replays exact matches or raises `EM019`, enforces `p_epoch = coalesce(max(e.epoch) + 1, 1)` (`EM020`), and checks the `150`-leaf ceiling (`EM024`) |
| 3 | record Welcome and recipients | `20261114144144_mls_group_lifecycle_runtime_hardening.sql:130-167` | claims each listed peer package in `mls_key_packages` (`EE024`), collects `recipient_device_ids`, inserts `commit`, `welcome`, `key_packages`, and `recipient_device_ids` into `mls_group_commit_events`, and advances `leaf_count` |
| 4 | deliver ordered page and redact Welcome | `20270118130800_mls_group_commit_welcome_redaction.sql:41-118` | `get_mls_group_commit_events` (2-arg overload dropped at `20270118130700_mls_group_commit_event_paging.sql:56`) streams `e.epoch > greatest(coalesce(p_after_epoch, 0), 0)` in `order by e.epoch asc` (`max_page := 64`, `max_response_bytes := 8388608`, `EE029`) and nulls `welcome` unless `e.sender_user_id = me`, `cardinality(e.recipient_device_ids) = 0`, or `e.recipient_device_ids && my_devices` |
| 5 | confirm Welcome join | `20261114143626_mls_group_welcome_acknowledgements.sql:32-118` | `acknowledge_mls_group_commit` locks `mls_group_commit_events` by `p_receipt_id` (`EM022`), verifies `(group_id, epoch, commit_hash)` (`EM023`) and `p_device_id = any(event_recipient_devices)` when non-empty (`EM026`), verifies caller membership (`EE007`), and upserts `mls_group_commit_acknowledgements` |
| 6 | fence message epoch | `20270118125200_mls_message_conflict.sql:89-98, 322-329` | `commit_mls_message` locks `mls_conversation_groups` `for update`, normalises `group_id` to unpadded base64url, and refuses any fresh canonical row whose `p_mls_epoch` differs from `coalesce(max(e.epoch), 0)` in `mls_group_commit_events` (`EM020`) |
| 7 | hand off creator on account delete | `20261114173908_mls_account_deletion_handoff.sql:33-82` | `handoff_mls_group_creator_before_profile_delete` (revoked from `public, anon, authenticated`) reassigns `created_by` to a deterministic survivor or removes an unpopulated row in `mls_conversation_groups` |
| 8 | client RPC bridge | `MlsDeviceDirectorySource.kt:679` | calls `get_or_create_mls_group`, `accept_mls_group_commit`, `get_mls_group_commit_events`, and `acknowledge_mls_group_commit` only via `.rpc(...)` — turning server `NULL` `welcome` into `""` for non-recipients (`MlsDeviceDirectorySource.kt:660`) and driving join receipts from `MlsDeviceLifecycleCoordinator.kt:705, 1395, 2086` |

Authority checks inside hop 2 are owned by `docs/qa/p04-012-admin-sql-authority.md` and
`tools/verify-admin-sql-authority.py`; paging bounds, byte-budget accounting, and client cursor rules inside hop 4
are owned by `tools/verify-mls-group-commit-paging.py`; and the three-track writer census across hops 1–5 and 7 is
owned by `docs/adr/0068-mls-group-lifecycle-and-admin-authority.md` and `tools/verify-group-lifecycle-adr.py`. None
of the **6** functions in the gateway executes `insert`, `update`, or `delete` against
`public.conversation_participants` or `public.conversations`: the dependency arrow runs strictly from MLS into
legacy membership, never back.

## 3. Why legacy membership remains readable during expansion

The acceptance clause requires that legacy membership stay readable while the additive MLS group schema coexists
with it. Five independent checks establish that property across schema, privileges, triggers, SQL functions, and
callers:

1. **Original membership tables, grants, and `SELECT` policies are untouched.** `public.conversations` and
`public.conversation_participants` (`20261008120000_social_graph_and_conversations.sql:310-333`) remain enabled for
RLS, grant `SELECT` to `authenticated`, and retain their exact birth policies —
`"Participants can read their conversations"` (`20261008120000_social_graph_and_conversations.sql:354-357`) and
`"Participants can read the members of their conversations"`
(`20261008120000_social_graph_and_conversations.sql:359-362`) — both delegating solely to
`public.is_conversation_participant(uuid)` (`20261008120000_social_graph_and_conversations.sql:336-352`), which
checks `conversation_participants` and has never been redefined or dropped.
2. **Zero legacy-membership mutations across every MLS migration.** Across all `*mls*.sql` migrations in
`supabase/migrations/`, comment-stripped, there are **0** `alter table`, `drop table`, `truncate`, `insert`,
`update`, `delete`, `create/drop/alter policy`, `grant/revoke`, or `create/drop trigger` statements targeting
`public.conversation_participants` or `public.conversations`. Across the entire post-`20261114143539` expansion
window, only two non-MLS files alter `public.conversation_participants`: `20261121120000_group_key_delivery.sql:8-9`
additively appends `group_key_membership_token uuid not null default gen_random_uuid()` (bringing
`conversation_participants` to its current **11** columns), and `20270118120000_restore_qr_e2ee.sql:596-599` runs
`drop column if exists` on three abandoned `mls_*_delivery_order` columns while leaving every legacy membership
column intact.
3. **Zero blocking foreign keys or MLS-coupled triggers.** `public.conversation_participants` holds only its two
original foreign keys (`conversations(id) on delete cascade` and `profiles(id) on delete cascade`), zero foreign
keys point to or from `conversation_participants` on any `mls_*` table, both group-lifecycle foreign keys into
`public.conversations(id)` use `on delete cascade` rather than `restrict`
(`20261114143610_mls_group_lifecycle.sql:8, 22`), and all **9** surviving non-internal triggers on
`public.conversation_participants` contain **0** references to any `mls_*` relation.
4. **All 48 winning non-MLS SQL functions over `conversation_participants` are independent of the new tables.**
Every one of the **48** winning non-MLS `public` functions whose body queries `public.conversation_participants`
directly — plus the **8** `handle_*` trigger helpers invoking `signal_conversation_participants` (**56** routines
total) — has **0** references to `mls_conversation_groups`, `mls_group_commit_events`, or
`mls_group_commit_acknowledgements`.
That set includes the direct and group roster readers `get_my_conversations`
(`20261116120000_e2ee_list_preview.sql:22-30, 81-84`), `search_my_conversations`
(`20261028120000_conversation_archive.sql:305-312, 392-396`), `get_my_group_conversations`
(`20261107120000_group_member_read_receipts.sql:22-27, 72-75, 183-203`, return-widened for sealed previews without
changing its membership join by `20261127120000_group_list_preview.sql:17-48`), and `search_my_group_conversations`
(`20261119120000_group_search.sql:2-8, 53-55, 182-186`, similarly widened by
`20270118120100_group_search_sealed_preview.sql:10-44`); the legacy group-key readers `is_group_participant`
(`20261112120000_e2ee_group_sessions.sql:72-80`), `get_group_key_snapshot` and `get_group_key_deliveries`
(`20261121120000_group_key_delivery.sql:115-126, 200-209`), and `get_group_e2ee_state`
(`20261123120000_group_e2ee_state.sql:8-20`); and the four legacy group-membership writers
`create_group_conversation`, `add_group_members`, `remove_group_member`, and `leave_group_conversation`
(`20261015120800_group_photos_and_membership_events.sql:293, 369, 460, 508`). A group conversation with zero rows in
`mls_conversation_groups` returns the same participant array, roles, join timestamps, and read cursors as one with a
populated MLS commit log.
5. **Client and Edge Function callers keep the two planes separate.**
`SupabaseConversationRemoteDataSource.kt:30, 49, 63`,
`SupabaseGroupRemoteDataSource.kt:23, 35, 47, 95, 105, 115, 125`, and
`SupabaseGroupKeyRemoteDataSource.kt:16, 28, 33` read and mutate legacy membership through the non-MLS RPCs above
with **0** references to the three MLS group tables, and all **3** Edge Functions that query
`conversation_participants` — `supabase/functions/export-user-data/index.ts:343`,
`supabase/functions/send-push/index.ts:139, 370`, and `supabase/functions/unfurl-link/index.ts:1908` (out of **4**
Edge Functions total) — carry **0** references to any of the three tables.

## 4. Three schema limits hidden behind the demand's wording

Closing P04-011 for its acceptance text does not turn the rest of its title into something the schema never built:

- **No server-side proposal log (`0`).** Comment-stripped across all 145 files in `supabase/migrations/`, **0**
tables, columns, functions, or parameters contain `proposal`. As
`docs/adr/0068-mls-group-lifecycle-and-admin-authority.md` §2 and
`docs/security/mls-duplicate-delivery-before-second-mutation.md` §4 record, the DS admits only finished per-epoch
Commits; concurrent committers do not pool proposals on the server and instead meet `EM019` or `EM020`.
- **Inline, non-scrubbed Welcome storage, now boundable to empty.** The tree adds no separate `mls_welcomes`
mailbox table: Welcome ciphertext sits inline in `mls_group_commit_events.welcome`
(`20261114143610_mls_group_lifecycle.sql:27`), paired with `recipient_device_ids`
(`20261114143610_mls_group_lifecycle.sql:31, 45-46`) and the separate receipt ledger
`mls_group_commit_acknowledgements` (`20261114143626_mls_group_welcome_acknowledgements.sql:8-24`). Three concrete
limits follow: (1) `welcome` is still `text not null`, but P04-014 dropped
`mls_group_commit_events_welcome_nonempty` (`20261114143610_mls_group_lifecycle.sql:37`) and the `p_welcome = ''`
`EM016` guard (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:44-50`), replacing the constraint with
the length-only `mls_group_commit_events_welcome_bounded` and the refusal of a merely missing value
(`20270118131700_mls_group_commit_sequence.sql:32-37, 106-115`), so an empty Welcome is now storable and only the
`not null` column and `P04-010`'s additive-only `leaf_count` still shape `Remove` and `SelfUpdate` commits; (2)
both `get_mls_group_commit_events`
(`20270118130800_mls_group_commit_welcome_redaction.sql:101, 106`) and `acknowledge_mls_group_commit`
(`20261114143626_mls_group_welcome_acknowledgements.sql:89-92`) retain a legacy fallback when `recipient_device_ids`
is empty (`cardinality = 0`), leaving pre-recipient rows unredacted; and (3) `acknowledge_mls_group_commit`
(`20261114143626_mls_group_welcome_acknowledgements.sql:106-115`) records a join receipt without clearing or
deleting `mls_group_commit_events.welcome`, so Welcome ciphertext persists with the commit row until conversation or
group cascade deletion (its one-time secrecy rests on atomic `mls_key_packages` consumption at
`20261114144144_mls_group_lifecycle_runtime_hardening.sql:130-150`, not on server-side Welcome erasure after ack).
End-to-end join semantics for post-acceptance Welcome consumption remain open under `P04-015`
(`MetoChat_E2EE_Remediation_Roadmap.md:1450`).
- **Order now keyed on a DS sequence, with the epoch kept as a claim.** This began as an epoch-ordered log
(`20261114143610_mls_group_lifecycle.sql:24, 41`; the old
`select max(e.epoch) + 1 from public.mls_group_commit_events` assignment at
`20261114144144_mls_group_lifecycle_runtime_hardening.sql:115-119` is the shape it replaced) and P04-014 has
since added `commit_seq`,
`claimed_prior_epoch`, and `supersedes_seq`, replaced `UNIQUE (conversation_id, group_id, epoch)` with
`UNIQUE (conversation_id, group_id, commit_seq)`, and re-pointed the paging window at
`order by o.commit_seq asc` (`20270118131700_mls_group_commit_sequence.sql:9-53, 280-361`). The epoch a committer
names is now an untrusted claim; the append order is the Delivery Service's. Reconciling this page's older
epoch-ordered reading with ADR 0077's sequence-versus-epoch split is recorded in
`docs/security/mls-group-commit-sequence-and-prior-epoch-ordering.md` (`P04-014`) and is not claimed here.

## 5. The filename-order replay inversion between `20261114*` and `20270118120000`

Reading the full migration directory alongside `supabase_migrations.schema_migrations` surfaces an ordering hazard
no top-level `DROP TABLE` grep sees. The three group-lifecycle tables and their sibling `mls_key_packages`
(`20261114143539_mls_key_package_mailbox.sql:7`) live in real-calendar `20261114*` files —
`20261114143610_mls_group_lifecycle.sql`, `20261114143626_mls_group_welcome_acknowledgements.sql`,
`20261114144144_mls_group_lifecycle_runtime_hardening.sql`, and `20261114173908_mls_account_deletion_handoff.sql` —
that sort lexicographically *before* future-stamped `20270118120000_restore_qr_e2ee.sql`. Inside
`20270118120000_restore_qr_e2ee.sql:553-593`, two dynamic `do $$` loops drop every `public` function matching
`p.proname like '%mls%'` (`execute format('drop function if exists %s cascade', signature)`) and every base table
matching `c.relname like 'mls_%'` (`execute format('drop table if exists public.%I cascade', item.table_name)`).
After `20270118120000_restore_qr_e2ee.sql`, later `20270118123800`..`20270118131600` migrations create
`mls_devices`, `mls_device_challenges`, `mls_device_key_history`, `mls_messages`, `mls_conversation_write_budget`,
and `mls_device_revocation_audit`, and redefine `get_mls_group_commit_events`
(`20270118130700_mls_group_commit_event_paging.sql:58`; `20270118130800_mls_group_commit_welcome_redaction.sql:41`),
but contain **0** `create table` statements for `mls_conversation_groups`, `mls_group_commit_events`, or
`mls_group_commit_acknowledgements` (and do not redefine `get_or_create_mls_group`, `accept_mls_group_commit`,
`acknowledge_mls_group_commit`, or `handoff_mls_group_creator_before_profile_delete`).

On the deployed project `wflcfgmqwymgqnuuxwqc`, all three tables and all eight functions are present and validated
(§6) because `supabase db push` had already recorded `20270118120000` in `supabase_migrations.schema_migrations`
before the `20261114*` files were pushed and never re-ran `20270118120000`. Likewise,
`docs/qa/p09-013-rollback-limits.md` reports top-level `tabledrops=0` truthfully because the drop sits inside
dynamic `execute format(...)`. On a brand-new project or `supabase db reset` that replays `supabase/migrations/`
strictly in filename order, however, `20270118120000` drops all three tables and never restores them — even though
legacy `conversation_participants` remains readable in both orders. A fresh environment bootstrap therefore requires
an additive idempotent forward migration after the ledger head before any client calls `get_mls_group_commit_events`
or `commit_mls_message`, and this page refuses to claim that a clean filename-order replay installs the three tables
today.

## 6. Deployed catalog read-back (2026-11-17, select-only, wflcfgmqwymgqnuuxwqc)

Six read-only `select` queries against `pg_class`, `pg_attribute`, `pg_index`, `pg_constraint`
(`pg_get_constraintdef`), `pg_policy`, `pg_trigger`, `pg_proc`, `information_schema.role_table_grants`, and
`supabase_migrations.schema_migrations` on project `wflcfgmqwymgqnuuxwqc` on 2026-11-17 matched the tree on every
figure above:

- **Additive group-lifecycle tables (`3`):** `mls_conversation_groups` (**5** cols, **2** unique indexes, **2**
validated `CHECK`s, **2** FKs), `mls_group_commit_events` (**12** cols, **3** unique indexes including
`mls_group_commit_events_group_matches_conversation UNIQUE (conversation_id, group_id, epoch)` and
`mls_group_commit_events_hash_unique UNIQUE (conversation_id, group_id, commit_hash)`, **5** validated `CHECK`s,
**2** FKs with `mls_group_commit_events_sender_user_id_fkey` absent), and `mls_group_commit_acknowledgements` (**7**
cols, **2** indexes of which **1** is unique, **4** validated `CHECK`s, **2** FKs) — **24** columns and **11**
validated `CHECK`s total, each with `relrowsecurity = true`, `policy_count = 0`, empty `anon` and `authenticated`
`role_table_grants`, and `has_table_privilege(..., 'SELECT') = false` for both `authenticated` and `anon`.
- **Legacy membership tables (`2`):** `conversation_participants` (**11** cols including
`group_key_membership_token`, **4** indexes including `conversation_participants_pkey`, **1** validated `role`
`CHECK`, **2** `ON DELETE CASCADE` FKs to `conversations` and `profiles`, **0** FKs to or from any `mls_*` table,
**9** non-internal triggers with `fn_mentions_mls = false` on all **9**) and `conversations` (**10** cols, **2**
unique indexes, **3** non-internal triggers with `fn_mentions_mls = false` on all **3**); both have
`relrowsecurity = true`, `has_table_privilege('authenticated', ..., 'SELECT') = true`, and their exact single
`FOR SELECT TO authenticated` policy calling `is_conversation_participant(...)`. On `profiles`, the single MLS
trigger `handoff_mls_group_creator_before_profile_delete` is installed and non-internal.
- **Proposal absence and function partitioning:** `proposal_relations = 0`, `proposal_columns = 0`, and
`proposal_functions = 0`. Exactly **6** `public` functions reference any of the three group-lifecycle tables —
`get_or_create_mls_group(uuid)`, `accept_mls_group_commit(uuid,text,bigint,text,text,text,text,text[])`,
`get_mls_group_commit_events(uuid,bigint,integer)`, `acknowledge_mls_group_commit(uuid,text,bigint,text,text)`,
`commit_mls_message(uuid,uuid,text,text,bigint,text)` (all `prosecdef = true`, `authenticated` `EXECUTE = true`,
`anon` `EXECUTE = false`), and `handoff_mls_group_creator_before_profile_delete()` (`prosecdef = true`,
`authenticated` and `anon` `EXECUTE = false`). Exactly **48** non-MLS `public` functions query
`public.conversation_participants` directly plus **8** `handle_*` callers of `signal_conversation_participants`
(`direct_table_refs = 48`, `signal_helper_only = 8`, `ilike_total = 56`), and
`legacy_funcs_touching_mls_group_tables = 0`; all **9** core legacy membership and
group-key read RPCs (`is_conversation_participant`, `is_group_participant`, `get_my_conversations`,
`get_my_group_conversations`, `search_my_conversations`, `search_my_group_conversations`, `get_group_key_snapshot`,
`get_group_key_deliveries`, `get_group_e2ee_state`) hold `authenticated` `EXECUTE = true` and `anon`
`EXECUTE = false`. All `20261114*` group-lifecycle versions plus `20270118120000`, `20270118130700`,
`20270118130800`, and head `20270118131600` are present in `supabase_migrations.schema_migrations`.

## 7. Layer verdicts and what is deliberately not claimed

**Layer status.** `gradle`: not re-run in this session (no JDK/Gradle toolchain in this environment); the last
recorded owner JVM suite in `docs/qa/e2ee-owner-handoff.md:16214` (`AUDIT-398`, 2026-11-17) reported
`TOTAL 584 tests 0 failed 0 errors 0 skipped (76 classes)`, and no fresh Kotlin test result is claimed for this
box. `cargo`: not re-run here (no Rust toolchain on `PATH`); the checked-in `native/mls-core/src` tree holds **55**
`#[test]` functions behind the owner's last recorded `validate.sh` run on 2026-11-17. `unit-test`: ran on 2026-11-17
— `python3 -m unittest discover -s tools -p 'test_*.py'` → `Ran 1189 tests`, OK, including this gate's **64**
mutation cases in `tools/test_verify_mls_group_commit_log_and_welcome_tables.py`. `device`: not run, and blocked on
the owner's last recorded 2026-11-17 environment state (`adb: no devices/emulators found` /
`com.android.builder.testing.api.DeviceException: No connected devices!`). `probe`: not run; §6 is a `select`-only
catalog reconciliation against `wflcfgmqwymgqnuuxwqc`, neither an authenticated two-client runtime read/write probe
nor an executed `supabase db reset` replay.

**What is deliberately not claimed.** No claim that the server stores, orders, or deduplicates standalone MLS
proposals — §4 measures **0** proposal tables, columns, and functions. No claim that Welcome ciphertext lives in a
separate table. The DS stores opaque commit events; the client has a welcomeless `SelfUpdate` path (P04-068), but
no production `Remove` path exists (P04-010). It does not claim that this separate table redacts pre-recipient rows
whose `recipient_device_ids` is empty, or that Welcome data is scrubbed from `mls_group_commit_events` when
`acknowledge_mls_group_commit` runs, nor that end-to-end join transition proofs under `P04-015` are closed here. No
claim that `mls_group_commit_events` separates a DS sequence number from the committer's claimed prior epoch
(`P04-014`, ADR 0077), or that server commit ordering hides group membership or timing from the Delivery Service
(ADR 0068). No claim that replaying `supabase/migrations/` from scratch in filename order leaves the three
`20261114*` tables in place after `20270118120000_restore_qr_e2ee.sql` (§5). No claim of any fresh `gradle`,
`cargo`, `device`, or live SQL DML/RLS runtime probe result, or that §6's `select`-only catalog read remains current
past 2026-11-17.
