# P03-044 MLS message confirmation SQL test

`message-commit-confirmation.test.mjs` applies the additive P03-040 ledger, the validated P03-041
commit RPC, the P03-042 retry function, the P03-043 conflict function, and the P03-044 confirmation
RPC to a fresh PGlite PostgreSQL database. It proves that a confirmation is returned only when the
authenticated sender, conversation, canonical client ID, GroupId, epoch, opaque transport, and
message digest all match. An unknown client ID returns no row; a known ID with different bytes or
bindings fails with `EM027` and cannot falsely confirm the pending attempt.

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
| `message-commit-confirmation.test.mjs` | 5 | `20270118124900_mls_canonical_messages.sql`, `20270118125000_mls_message_commit.sql`, `20270118125100_mls_message_commit_idempotency.sql`, `20270118125200_mls_message_conflict.sql`, `20270118125300_mls_message_confirmation.sql` | `npm test` |
