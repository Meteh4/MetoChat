# P03-040 canonical MLS message SQL test

`canonical-message.test.mjs` runs `20270118124900_mls_canonical_messages.sql` against a fresh
PGlite PostgreSQL database. It verifies the additive table shape, both canonical uniqueness
boundaries, malformed binding checks, foreign keys, and the absence of direct API-role table
privileges. It does not run the future P03-041 commit RPC or deploy Supabase.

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
| `canonical-message.test.mjs` | 1 | `20270118124900_mls_canonical_messages.sql` | `npm test` |
