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
