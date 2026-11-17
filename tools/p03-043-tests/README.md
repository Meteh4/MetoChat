# P03-043 MLS message-commit conflict SQL test

`message-commit-conflict.test.mjs` applies the additive P03-040 ledger, the validated P03-041
commit RPC, the P03-042 idempotent retry function, and the P03-043 conflict function to a fresh
PGlite PostgreSQL database. It proves that a valid re-encryption with an already-used canonical
client ID is refused with the stable `EM027` conflict SQLSTATE and does not create another ledger
row. Exact retries still return the original row, and the existing membership, suite,
envelope-binding, epoch, digest, and API-role checks remain in the fixture as regression coverage.

This is local PostgreSQL execution evidence. The live deployment check is recorded in the roadmap
when the migration is applied to the connected Supabase project.

```bash
npm ci
npm test
```

## Replayed chain — what this directory can and cannot measure

Every migration this witness replays, per file, with full timestamps. The list is the boundary of the claim:
a number quoted in a roadmap or handoff that depends on a file **not** named here was measured on a tree that
does not contain it — which is how AUDIT-374's `mls_devices_user_triggers = 0` was produced against a
three-file fixture and then contradicted by the live database. `tools/verify-witness-hygiene.py` reads both
sides of this table, so a chain that drifts without it goes red.

| file | count | migrations replayed, in the order the file lists them | run by |
|---|---|---|---|
| `message-commit-conflict.test.mjs` | 4 | `20270118124900_mls_canonical_messages.sql`, `20270118125000_mls_message_commit.sql`, `20270118125100_mls_message_commit_idempotency.sql`, `20270118125200_mls_message_conflict.sql` | `npm test` |
