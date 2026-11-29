# P09-013 — what a migration rollback can and cannot undo

Owner: Counter platform. Read this **before** deciding how a migration gets undone, not after.
Enforced by `python3 tools/verify-rollback-limits-doc.py` (see §5).

## 1. The rule

This project has two kinds of destructive history and neither is a rollback lever. So the standing rule is:
**no procedure drops the migration ledger or conversation history to simulate rollback** — not
`truncate`/`delete` against `supabase_migrations.schema_migrations`, not against `mls_device_key_history`,
`storage_deletion_journal` or `mls_device_revocation_audit`, and not `drop schema public`. An evidence table that was
emptied to make a migration re-runnable proves the migration ran twice; it does not prove the schema can go back.

## 2. Why "replay the previous migration" is usually not available

Counted from the 93 expansion migrations on and after `20261114143539` (148 files in `supabase/migrations/` total):

CENSUS: files=93 replaces=124 orphans=102 coldrops=4 tabledrops=0 fndrops=12 idxadds=16 idxdrops=0 applydml=9 trigadds=30 trigdrops=20 histfiles=7 histstmts=11 histhidden=7

* **`orphans=102` of `replaces=124`.** One hundred two of the redefinitions in the expansion window define a function for
  the first time *in the repository* — there is no earlier `create function` anywhere in the tree to restore. For
  those, "roll back" has exactly one meaning: `drop function`, returning the database to a state where the feature did
  not exist. A redefinition whose previous body is not in the repo cannot be undone by replaying a file.
* **`applydml=9`.** Nine migrations write rows when they are applied (`insert into` / `update` / `delete from` at
  top level, function bodies excluded). Their effects live in data, not in DDL, so no later DDL undoes them; `20261117120000`
  (`update public.messages set ciphertext = null, nonce = null, header = null`) destroyed message content by design
  and no migration in the tree can bring it back.
* **`coldrops=4`, `tabledrops=0`.** Four migrations drop columns; none drops a table, because the project's convention
  is to keep history behind a drop. A dropped column's contents are gone: the rollback for a drop is a restore from a
  PITR snapshot, not a migration.
* **`histfiles=7`, `histstmts=11`, `histhidden=7`.** Seven migrations in the window contain eleven statements that
  delete conversation or message rows — and **all seven files hide them from a top-level scan: every one of the eleven
  sits inside a function body or a dynamic `execute '…'` string**, not in the SQL the CLI runs when it applies the
  file. That is the distinction this document lives on. A migration with a top-level `delete from public.messages`
  loses data the moment it is applied and no later migration puts it back; a delete inside `retention_mark_expired…`
  or `delete_account()` is a routine that the database itself gates per row, and turning it off is a `revoke`, not a
  rollback. Reading only the first form would report "the migrations never delete history" — true of the top level,
  false of the tree, and the kind of sentence that gets repeated after the file that disproves it changes.

* **`idxadds=16`, `idxdrops=0`.** Indexes are the one class here that is genuinely reversible by hand — dropping an
  index loses no data — and the repo has never needed to.

So the honest classification of a change is not "reversible / irreversible" but **what kind of undo exists**:

| change class | undo that actually works | cost |
|---|---|---|
| `create table`, `add column`, `create policy`, `create index` | `drop table` / `drop column` / `drop policy` / `drop index` written as a new migration | loses rows written since; never used here — additive changes are left in place |
| `create or replace function` with an earlier `create function` in the tree | a new migration re-applying the old body verbatim | the only class with a true rollback |
| `create or replace function` with no earlier body (`orphans`) | `drop function`, or edit forward | the old behaviour is unrecoverable from git |
| `revoke`/`grant` | re-grant | grants are re-declarable; both directions are one statement |
| `create trigger` guard | `drop trigger` | drops the protection while the data written under it remains |
| apply-time `insert`/`update`/`delete` | a data fix forward | the pre-change row values are not stored anywhere |
| `drop column` / `drop table` | PITR restore of the project | no migration can do it |
| a migration already in the ledger | `supabase migration repair`, or an operator-issued revert of the SQL | the ledger row is the record, not the undo |

## 3. Per-migration classes (generated — do not type over)

`class` is the highest-severity bucket that file falls in: **A** every redefinition has a prior body in the repo, so
restore is possible; **B** a replacement that is a birth — `drop` is the only rollback; **C** writes rows at apply
time, forward fix only; **D** drops a table, column or function, so objects or data go and only PITR remains.

<!-- generated by tools/verify-rollback-limits-doc.py --emit-table; do not hand-edit -->
| migration | +tbl | +col | −col | fn new | fn replaced (no prior body) | −fn | idx | apply-time DML | trig +/− | class |
|---|---|---|---|---|---|---|---|---|---|---|
| `20261114143539 mls_key_package_mailbox` | 1 | 0 | 0 | 0 | 3 (3) | 0 | 0 | 0 | 0/0 | **B** |
| `20261114143610 mls_group_lifecycle` | 2 | 1 | 0 | 0 | 3 (3) | 0 | 0 | 0 | 0/0 | **B** |
| `20261114143626 mls_group_welcome_acknowledgements` | 1 | 0 | 0 | 0 | 1 (1) | 0 | 1 | 0 | 0/0 | **B** |
| `20261114144144 mls_group_lifecycle_runtime_hardening` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20261114173908 mls_account_deletion_handoff` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 1/1 | **B** |
| `20261115120000 e2ee_details_ciphertext` | 0 | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20261116120000 e2ee_list_preview` | 0 | 0 | 0 | 1 | 0 (0) | 1 | 0 | 0 | 0/0 | **D** |
| `20261117120000 e2ee_delete_and_kind` | 0 | 0 | 0 | 0 | 2 (0) | 0 | 0 | 1 | 0/0 | **C** |
| `20261118120000 e2ee_device_link` | 1 | 0 | 0 | 3 | 0 (0) | 0 | 1 | 0 | 0/0 | **B** |
| `20261119120000 group_search` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20261120120000 encrypted_polls` | 1 | 0 | 0 | 3 | 1 (0) | 0 | 0 | 0 | 1/0 | **A** |
| `20261121120000 group_key_delivery` | 1 | 1 | 0 | 5 | 0 (0) | 0 | 0 | 0 | 3/0 | **B** |
| `20261122120000 group_message_acceptance` | 0 | 3 | 0 | 2 | 0 (0) | 0 | 0 | 0 | 1/0 | **B** |
| `20261123120000 group_e2ee_state` | 0 | 0 | 0 | 1 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20261124120000 group_e2ee_rollout` | 0 | 0 | 0 | 1 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20261125120000 group_e2ee_details_and_edit` | 0 | 0 | 0 | 1 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20261126120000 group_e2ee_system_rows` | 0 | 0 | 0 | 0 | 1 (0) | 0 | 0 | 0 | 0/0 | **A** |
| `20261127120000 group_list_preview` | 0 | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20261128120000 group_polls` | 0 | 2 | 0 | 2 | 0 (0) | 2 | 0 | 0 | 0/0 | **D** |
| `20261129120000 preserve_message_hidden` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 1 | 1 | 0/0 | **C** |
| `20261130120000 message_security_write_guard` | 0 | 0 | 0 | 1 | 1 (0) | 0 | 0 | 0 | 1/0 | **A** |
| `20261201120000 encrypted_location_shape` | 0 | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20261214120000 starred_message_keyset` | 0 | 0 | 0 | 1 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118120000 restore_qr_e2ee` | 0 | 0 | 4 | 1 | 7 (1) | 0 | 0 | 1 | 1/0 | **D** |
| `20270118120100 group_search_sealed_preview` | 0 | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118120200 encrypted_message_replies` | 0 | 0 | 0 | 2 | 0 (0) | 2 | 0 | 0 | 0/0 | **D** |
| `20270118120300 retention_storage_safety_guard` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 2 | 0/0 | **C** |
| `20270118120400 storage_deletion_journal` | 1 | 0 | 0 | 0 | 1 (1) | 0 | 2 | 0 | 1/1 | **B** |
| `20270118120500 attachment_object_registry` | 1 | 0 | 0 | 0 | 0 (0) | 0 | 3 | 0 | 0/0 | **B** |
| `20270118120600 attachment_object_references` | 1 | 0 | 0 | 0 | 0 (0) | 0 | 2 | 0 | 0/0 | **B** |
| `20270118120700 attachment_reference_capture` | 1 | 0 | 0 | 0 | 5 (5) | 0 | 0 | 1 | 1/2 | **C** |
| `20270118120800 attachment_registry_backfill` | 0 | 2 | 0 | 0 | 2 (2) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118120900 group_photo_registration` | 0 | 0 | 0 | 0 | 3 (3) | 0 | 0 | 0 | 1/1 | **B** |
| `20270118121000 remaining_media_class_registration` | 0 | 0 | 0 | 0 | 8 (8) | 0 | 0 | 0 | 5/5 | **B** |
| `20270118121100 upload_reservation` | 0 | 1 | 0 | 0 | 7 (7) | 0 | 1 | 0 | 1/0 | **B** |
| `20270118121200 promote_reserved_uploads` | 0 | 0 | 0 | 0 | 4 (4) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118121300 message_attachment_capture` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 1/1 | **B** |
| `20270118121400 attachment_deletion_candidates` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118121500 retention_mark_deletion_candidates` | 0 | 0 | 0 | 0 | 2 (2) | 0 | 0 | 1 | 0/0 | **C** |
| `20270118121600 retention_run_log_lifecycle_counts` | 0 | 7 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118121700 attachment_deletion_dry_run_report` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118121800 attachment_deletion_worker` | 0 | 0 | 0 | 0 | 3 (3) | 0 | 0 | 1 | 0/0 | **C** |
| `20270118121900 retention_config_least_privilege` | 0 | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118122000 attachment_orphan_candidate_inventory` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118122100 account_deletion_registry_queue` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118122200 dsar_export_cleanup_registry_queue` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118122300 link_preview_cleanup_registry_queue` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118122400 attachment_deletion_worker_schedule` | 0 | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118122500 conventional_media_reference_backfill` | 0 | 0 | 0 | 0 | 3 (3) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118122600 attachment_deletion_retry` | 0 | 3 | 0 | 0 | 2 (2) | 0 | 1 | 0 | 0/0 | **B** |
| `20270118122700 registry_physical_state_reconciliation` | 0 | 0 | 0 | 0 | 2 (2) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118122800 dangling_reference_repair` | 0 | 0 | 0 | 0 | 2 (2) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118122900 journal_append_only` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 1/1 | **B** |
| `20270118123000 catalog_removal_physical_state` | 0 | 0 | 0 | 0 | 2 (2) | 0 | 0 | 0 | 1/1 | **B** |
| `20270118123100 registered_objects_undeletable_by_client` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118123200 attachment_guard_error_codes` | 0 | 0 | 0 | 0 | 2 (2) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118123300 idempotent_upload_reservation` | 0 | 1 | 0 | 0 | 1 (1) | 0 | 1 | 0 | 0/0 | **B** |
| `20270118123400 reconcile_stale_export_references` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118123500 held_path_error_code` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118123600 sticker_tombstone_release` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 1 | 1/1 | **C** |
| `20270118123700 avatar_and_sticker_client_delete_guard` | 0 | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118123800 mls_device_directory` | 1 | 0 | 0 | 0 | 0 (0) | 0 | 2 | 0 | 0/0 | **B** |
| `20270118123900 mls_device_registration` | 1 | 0 | 0 | 3 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118124000 mls_device_key_history` | 1 | 0 | 0 | 2 | 0 (0) | 0 | 1 | 0 | 2/0 | **B** |
| `20270118124100 mls_incoming_transport` | 0 | 1 | 0 | 0 | 2 (0) | 0 | 0 | 0 | 0/0 | **A** |
| `20270118124200 mls_outgoing_transport` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118124700 mls_conversation_device_checkpoint` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118124800 mls_message_attempt_binding` | 0 | 3 | 0 | 1 | 2 (1) | 1 | 0 | 0 | 1/1 | **D** |
| `20270118124900 mls_canonical_messages` | 1 | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118125000 mls_message_commit` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118125100 mls_message_commit_idempotency` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118125200 mls_message_conflict` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118125300 mls_message_confirmation` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118130000 mls_key_package_lifetime_expiry` | 0 | 1 | 0 | 0 | 2 (2) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118130100 mls_key_package_publish_quota` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118130200 mls_key_package_pruning` | 0 | 1 | 0 | 0 | 2 (2) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118130300 mls_key_package_stock_count` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118130400 mls_refusal_errcodes` | 0 | 0 | 0 | 0 | 4 (0) | 0 | 0 | 0 | 0/0 | **A** |
| `20270118130500 mls_key_package_claim_floor` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118130600 mls_conversation_write_budget` | 1 | 0 | 0 | 0 | 2 (2) | 0 | 0 | 0 | 1/0 | **B** |
| `20270118130700 mls_group_commit_event_paging` | 0 | 0 | 0 | 0 | 1 (1) | 1 | 0 | 0 | 0/0 | **D** |
| `20270118130800 mls_group_commit_welcome_redaction` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118130900 mls_projection_ledger_requirement` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 1/1 | **B** |
| `20270118131000 ledger_truncate_guard` | 0 | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 2/2 | **B** |
| `20270118131100 key_history_no_worker_delete` | 0 | 0 | 0 | 0 | 0 (0) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118131200 mls_device_registration_quota` | 0 | 0 | 0 | 0 | 1 (0) | 0 | 0 | 0 | 0/0 | **A** |
| `20270118131300 mls_device_key_update_quota` | 0 | 0 | 0 | 0 | 1 (0) | 0 | 0 | 0 | 0/0 | **A** |
| `20270118131400 mls_revocation_audit` | 1 | 0 | 0 | 1 | 1 (0) | 0 | 0 | 0 | 2/2 | **A** |
| `20270118131500 push_registration_session_binding` | 0 | 1 | 0 | 2 | 2 (1) | 2 | 0 | 0 | 0/0 | **D** |
| `20270118131600 mls_directory_fetch_bound` | 0 | 0 | 0 | 0 | 2 (2) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118131700 mls_group_commit_sequence` | 0 | 3 | 0 | 0 | 3 (3) | 3 | 0 | 1 | 0/0 | **D** |
| `20270118131800 mls_group_state_echoes` | 1 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
| `20270118131900 mls_group_state_echo_reads` | 0 | 0 | 0 | 0 | 1 (1) | 0 | 0 | 0 | 0/0 | **B** |
<!-- end generated table -->

## 4. The one sanctioned ledger edit, and why it is not a precedent

`20270118120000_restore_qr_e2ee.sql:700` runs

```sql
delete from supabase_migrations.schema_migrations
where version between '20261202120000' and '20270117120000'
  and (name like 'mls_%' or name = 'account_deletion_mls_group_exit');
```

It is tolerated because it is *scoped* and it is the migration **being** the rollback: the MLS experiment's 46 files
were deleted from the repository, so the ledger had to stop naming files that no longer exist or every later
`db push` compares Git against a ghost. It names a version range and a name pattern; it never truncates; on a fresh
project it deletes zero rows. **A new migration must not copy it.** If a migration needs the ledger to agree with
Git, the fix is `supabase migration repair` run by the owner or removing the file *and* its row together, with the
reason written into the roadmap — not a `delete` inside applied SQL.

## 5. Live state behind §1 (read this turn, `select` only, `wflcfgmqwymgqnuuxwqc`)

The tables §1 protects are already protected, which is why the rule can be absolute instead of aspirational:

- ledger_rows = 145
- ledger_head = 20270118131600
- mls_columns_dropped = 0
- evidence_triggers = 6
- svc_truncate_evidence = false
- svc_delete_evidence = false
- history_rows = 2
- journal_rows = 32

`has_table_privilege('service_role', …, 'truncate')` is **false** on all three evidence tables, each carries a
statement-level `*_no_truncate` trigger plus its row-level append-only guard, and the row counts (2 / 32 / 0) are
small enough that an emptied ledger would have been invisible to a count check — which is exactly why the guard is a
privilege and a trigger rather than a habit. `mls_devices` and `mls_messages` still answer `true` for truncate and
delete, correctly: they are live state, not evidence. `mls_columns_dropped = 0` is the QR rollback's column drops
still being absent, i.e. the irreversible class in §2 stays irreversible.

## 6. Limits of this document

The census and the table are derived from migration text by the same script that gates them, so they cannot drift
into fiction; the guard is
`python3 tools/verify-rollback-limits-doc.py` (`--report` prints the derivation, `--emit-table` reprints §3). The
live values in §5 were read from the project with `select` statements only and cannot be re-checked locally without
credentials, which is why they are written as data with their source rather than as prose. What no local check can
prove is the thing §1 exists for: **the rollback path for a class-D change is a PITR restore of the whole project, and
nothing in this repository provides it.** No build and no device run is claimed by this document, and no Gradle result
underlies any number in it — every figure here is either migration text, a SQL read, or a live `select`.
