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
