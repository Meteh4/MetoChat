# P03-041 MLS message-commit SQL test

`message-commit.test.mjs` applies the P03-040 table migration and the P03-041 RPC migration to a
fresh PGlite PostgreSQL database. It exercises participant membership, enabled group binding, the
selected MTCM v2 suite, envelope/client/GroupId/epoch/digest binding, opaque-row insertion, and
client-role access restrictions.

This is local PostgreSQL execution evidence. It does not deploy Supabase and it does not implement
P03-042 duplicate idempotency or P03-043 conflict handling.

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
| `message-commit.test.mjs` | 2 | `20270118124900_mls_canonical_messages.sql`, `20270118125000_mls_message_commit.sql` | `npm test` |
