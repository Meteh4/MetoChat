# p03-100-tests — PGlite witness

Run `npm ci && npm test` in this directory. PGlite runs a real Postgres in-process
against a minimal fixture; nothing here connects to Supabase or touches real data. The result is the
process's exit status, not only the printed summary.

## Replayed chain — what this directory can and cannot measure

Every migration this witness replays, per file, with full timestamps. The list is the boundary of the claim:
a number quoted in a roadmap or handoff that depends on a file **not** named here was measured on a tree that
does not contain it — which is how AUDIT-374's `mls_devices_user_triggers = 0` was produced against a
three-file fixture and then contradicted by the live database. `tools/verify-witness-hygiene.py` reads both
sides of this table, so a chain that drifts without it goes red.

| file | count | migrations replayed, in the order the file lists them | run by |
|---|---|---|---|
| `ledger-truncate-guard.test.mjs` | 4 | `20270118122900_journal_append_only.sql`, `20270118130400_mls_refusal_errcodes.sql`, `20270118131000_ledger_truncate_guard.sql`, `20270118131100_key_history_no_worker_delete.sql` | `npm test` |
