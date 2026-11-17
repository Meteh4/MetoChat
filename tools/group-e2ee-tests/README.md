# Group key delivery database tests

Run `npm ci && npm test` in this directory. PGlite runs PostgreSQL locally in-process with a minimal
schema and auth fixture; these tests do not connect to Supabase or modify real data. They exercise
membership epochs, identity-key changes, idempotence, authorization and leave/rejoin behavior.
The message-acceptance fixture also reproduces pre-migration plaintext UPDATE, direct-to-group
row moves and mixed-content INSERT gaps, loads `20261130120000_message_security_write_guard.sql`,
and checks refusal, encrypted
edits, legacy quote scrubbing, tombstones, server-owned system events, and still-dual-mode chats.
The same fixture proves sealed `location` INSERTs fail under the old shape, a pre-existing sealed
row with public coordinates blocks `20261201120000_encrypted_location_shape.sql`, and after
migration both the current direct and group send RPCs write ciphertext-only location rows. It
uses production-shaped message constraints and the current direct send RPC body, but not the
full schema or RPC suite. These tests are
not a substitute for Supabase integration, RLS, concurrent-writer tests, load tests or a security
review. The migration is not a complete or enabled group-encryption implementation.

## Replayed chain — what this directory can and cannot measure

Every migration this witness replays, per file, with full timestamps. The list is the boundary of the claim:
a number quoted in a roadmap or handoff that depends on a file **not** named here was measured on a tree that
does not contain it — which is how AUDIT-374's `mls_devices_user_triggers = 0` was produced against a
three-file fixture and then contradicted by the live database. `tools/verify-witness-hygiene.py` reads both
sides of this table, so a chain that drifts without it goes red.

| file | count | migrations replayed, in the order the file lists them | run by |
|---|---|---|---|
| `group-key-delivery.test.mjs` | 1 | `20261121120000_group_key_delivery.sql` | `npm test` |
| `group-message-acceptance.test.mjs` | 8 | `20261120120000_encrypted_polls.sql`, `20261121120000_group_key_delivery.sql`, `20261122120000_group_message_acceptance.sql`, `20261123120000_group_e2ee_state.sql`, `20261124120000_group_e2ee_rollout.sql`, `20261126120000_group_e2ee_system_rows.sql`, `20261130120000_message_security_write_guard.sql`, `20261201120000_encrypted_location_shape.sql` | `npm test` |
| `group-poll-ballots.test.mjs` | 1 | `20261128120000_group_polls.sql` | `npm test` |
