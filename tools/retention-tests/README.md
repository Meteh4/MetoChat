# Retention migration regression tests

Run `npm ci && npm test` in this directory. PGlite executes the original retention migration,
the authorization restriction, and `20261129120000_preserve_message_hidden.sql` against a
minimal local PostgreSQL fixture. The test reproduces the old 90-day message reappearance,
checks that the new job preserves old and recent delete-for-me markers, and verifies tombstone
and account-deletion cascades, configuration removal, job counters, index coverage, and
owner-only execution.

The tests do not connect to a real Supabase project, run its complete schema/RLS, exercise
`pg_cron` scheduling or `storage.objects` triggers, or verify device-side caches. A migration
review and an integration test on a staging Supabase project are required before deployment.
The change cannot restore markers already deleted by an earlier retention job; inspect
historical `retention_run_log.hidden_deleted` and involve privacy/product owners when it is
nonzero.

## `retention-lifecycle-counts.test.mjs` (P06-033)

Applies the real migration chain — the retention job, its restriction, the hidden-marker
preservation, the P00-032 containment, the attachment registry, references, capture, upload
reservation, the P06-022 candidate predicate, the P06-023 marking step and the P06-033 run-log
counters — and then **executes** `retention_run()` for real, 69 assertions:

* the log has 15 columns, all seven P06-033 counters `NOT NULL` with a constant default (so
  PostgreSQL records them in the catalog without rewriting existing audit rows), and every
  column carries a comment;
* with the marking knob closed — the shipped state — a run persists `marking_enabled false` and
  zeros everywhere, and marks nothing;
* with the knob open, a run records `examined 1 / marked 1 / skipped 0` while
  `attachments_queued_for_worker`, `attachments_physically_deleted`, `attachments_deletion_failed`
  and the legacy `storage_orphans_deleted` all stay **0**. That is the point of the box: a marked
  count can never be read as an erased object, because they are different columns written from
  different sources;
* only the unreferenced uploaded object becomes `deletion_eligible`; the referenced, `unknown` and
  `reserved` fixtures do not; `storage.objects` is untouched, no row is deleted and
  `deletion_confirmed_at` is never set;
* a second run marks nothing new and the per-run history `[0, 1, 0]` is not rewritten;
* the tombstone TTL behaviour is unchanged (`tombstones_deleted 1`), and `anon`/`authenticated`
  can call neither `retention_run()` nor the marking function.

`20270118120800` is skipped on purpose: it is a one-time data backfill over the real
`message_attachments` shape and adds no column this test reads.

**This is local evidence, not production evidence.** PGlite is not the deployed project; it proves
the SQL compiles and behaves, and nothing more. Acceptance for P06-033 is verified against the live
project by probe L in `docs/qa/p06-isolated-verification-runbook.md` §6h, and no test here erases
anything — there is no Storage API, no worker and no byte deletion in the chain.

## `rehearse-probe-l.mjs` (probe L dry run, 56 checks)

Probe L's SQL is written in the runbook before it is ever executed, so this lifts the blocks
**verbatim out of `docs/qa/p06-isolated-verification-runbook.md`** — §6h.0 through §6h.3 plus §7h.1
and §7h.2, with no copy-paste drift — applies the real twelve-file chain to PGlite and runs them,
asserting the structural expectations and printing the live-data values it cannot know.

It exists because pre-registered probes are where wrong expected values hide. Its first run caught
three defects that would otherwise have been discovered against production, the important one being
that `raise exception` formats a boolean as `t`/`f`, so §6h.3's payload read `enabled=t` and did not
match the documented `enabled=true` — the probe would have passed and looked like a failure. See
runbook §6h.6 for all three.

It does **not** validate the ACL string (PGlite resolves grants against locally created roles), any
production row count, or pg_cron. Rehearsal is not acceptance; it only means the first time these
statements touch the live project, the remaining surprises are about the data.

## Replayed chain — what this directory can and cannot measure

Every migration this witness replays, per file, with full timestamps. The list is the boundary of the claim:
a number quoted in a roadmap or handoff that depends on a file **not** named here was measured on a tree that
does not contain it — which is how AUDIT-374's `mls_devices_user_triggers = 0` was produced against a
three-file fixture and then contradicted by the live database. `tools/verify-witness-hygiene.py` reads both
sides of this table, so a chain that drifts without it goes red.

| file | count | migrations replayed, in the order the file lists them | run by |
|---|---|---|---|
| `account-deletion-queue.test.mjs` | 2 | `20270118120000_restore_qr_e2ee.sql`, `20270118122100_account_deletion_registry_queue.sql` | `npm test` |
| `attachment-deletion-retry.test.mjs` | 1 | `20270118122600_attachment_deletion_retry.sql` | `npm test` |
| `attachment-guard-error-codes.test.mjs` | 4 | `20270118121100_upload_reservation.sql`, `20270118121200_promote_reserved_uploads.sql`, `20270118123200_attachment_guard_error_codes.sql`, `20270118123500_held_path_error_code.sql` | `npm test` |
| `avatar-sticker-client-delete.test.mjs` | 2 | `20270118123100_registered_objects_undeletable_by_client.sql`, `20270118123700_avatar_and_sticker_client_delete_guard.sql` | `npm test` |
| `catalog-removal-physical-state.test.mjs` | 1 | `20270118123000_catalog_removal_physical_state.sql` | `npm test` |
| `conventional-media-backfill.test.mjs` | 1 | `20270118122500_conventional_media_reference_backfill.sql` | `npm test` |
| `dangling-reference-repair.test.mjs` | 2 | `20270118122500_conventional_media_reference_backfill.sql`, `20270118122800_dangling_reference_repair.sql` | `npm test` |
| `dry-run-report.test.mjs` | 13 | `20261108120000_retention_job.sql`, `20261110120000_restrict_retention_job.sql`, `20261129120000_preserve_message_hidden.sql`, `20270118120300_retention_storage_safety_guard.sql`, `20270118120400_storage_deletion_journal.sql`, `20270118120500_attachment_object_registry.sql`, `20270118120600_attachment_object_references.sql`, `20270118120700_attachment_reference_capture.sql`, `20270118121100_upload_reservation.sql`, `20270118121400_attachment_deletion_candidates.sql`, `20270118121500_retention_mark_deletion_candidates.sql`, `20270118121600_retention_run_log_lifecycle_counts.sql`, `20270118121700_attachment_deletion_dry_run_report.sql` | `npm test` |
| `dsar-export-cleanup.test.mjs` | 2 | `20261031120000_dsar_data_export.sql`, `20270118122200_dsar_export_cleanup_registry_queue.sql` | `npm test` |
| `group-photo-reference-transition.test.mjs` | 3 | `20261015120800_group_photos_and_membership_events.sql`, `20261020120000_group_photo_removal.sql`, `20270118120900_group_photo_registration.sql` | `npm test` |
| `idempotent-upload-reservation.test.mjs` | 1 | `20270118123300_idempotent_upload_reservation.sql` | `npm test` |
| `journal-append-only.test.mjs` | 1 | `20270118122900_journal_append_only.sql` | `npm test` |
| `link-preview-cleanup.test.mjs` | 3 | `20261106120100_link_preview_hardening.sql`, `20270118121000_remaining_media_class_registration.sql`, `20270118122300_link_preview_cleanup_registry_queue.sql` | `npm test` |
| `orphan-inventory.test.mjs` | 3 | `20270118120400_storage_deletion_journal.sql`, `20270118120500_attachment_object_registry.sql`, `20270118122000_attachment_orphan_candidate_inventory.sql` | `npm test` |
| `registered-objects-client-delete.test.mjs` | 1 | `20270118123100_registered_objects_undeletable_by_client.sql` | `npm test` |
| `registry-invariant-sweep.test.mjs` | 0 | *(none — schema built inline)* | `npm test` |
| `registry-physical-reconciliation.test.mjs` | 1 | `20270118122700_registry_physical_state_reconciliation.sql` | `npm test` |
| `retention-hidden.test.mjs` | 3 | `20261108120000_retention_job.sql`, `20261110120000_restrict_retention_job.sql`, `20261129120000_preserve_message_hidden.sql` | `npm test` |
| `retention-lifecycle-counts.test.mjs` | 11 | `20261108120000_retention_job.sql`, `20261110120000_restrict_retention_job.sql`, `20261129120000_preserve_message_hidden.sql`, `20270118120300_retention_storage_safety_guard.sql`, `20270118120500_attachment_object_registry.sql`, `20270118120600_attachment_object_references.sql`, `20270118120700_attachment_reference_capture.sql`, `20270118121100_upload_reservation.sql`, `20270118121400_attachment_deletion_candidates.sql`, `20270118121500_retention_mark_deletion_candidates.sql`, `20270118121600_retention_run_log_lifecycle_counts.sql` | `npm test` |
| `stale-export-references.test.mjs` | 1 | `20270118123400_reconcile_stale_export_references.sql` | `npm test` |
| `sticker-tombstone-release.test.mjs` | 1 | `20270118123600_sticker_tombstone_release.sql` | `npm test` |
| `worker-schedule.test.mjs` | 1 | `20270118122400_attachment_deletion_worker_schedule.sql` | `npm test` |
