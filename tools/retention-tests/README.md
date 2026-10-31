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
