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

## Replayed chain — what this directory can and cannot measure

Every migration this witness replays, per file, with full timestamps. The list is the boundary of the claim:
a number quoted in a roadmap or handoff that depends on a file **not** named here was measured on a tree that
does not contain it — which is how AUDIT-374's `mls_devices_user_triggers = 0` was produced against a
three-file fixture and then contradicted by the live database. `tools/verify-witness-hygiene.py` reads both
sides of this table, so a chain that drifts without it goes red.

| file | count | migrations replayed, in the order the file lists them | run by |
|---|---|---|---|
| `message-commit-idempotency.test.mjs` | 3 | `20270118124900_mls_canonical_messages.sql`, `20270118125000_mls_message_commit.sql`, `20270118125100_mls_message_commit_idempotency.sql` | `npm test` |
