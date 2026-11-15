# P03-042 MLS message-commit idempotency SQL test

`message-commit-idempotency.test.mjs` applies the additive P03-040 ledger, the validated P03-041
commit RPC, and the P03-042 replacement function to a fresh PGlite PostgreSQL database. It proves
that an exact retry returns the original canonical row and leaves the ledger row count unchanged;
the existing membership, suite, envelope-binding, epoch, digest, and API-role checks remain in the
fixture as regression coverage.

A same-client different-payload request remains a unique-violation refusal. P03-043 owns any richer
conflict response and is not claimed here.

```bash
npm ci
npm test
```
