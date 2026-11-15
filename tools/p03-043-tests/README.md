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
