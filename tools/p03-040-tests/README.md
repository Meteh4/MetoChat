# P03-040 canonical MLS message SQL test

`canonical-message.test.mjs` runs `20270118124900_mls_canonical_messages.sql` against a fresh
PGlite PostgreSQL database. It verifies the additive table shape, both canonical uniqueness
boundaries, malformed binding checks, foreign keys, and the absence of direct API-role table
privileges. It does not run the future P03-041 commit RPC or deploy Supabase.

```bash
npm ci
npm test
```
