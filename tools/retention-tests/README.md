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


