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

`mls-atomic-initial-claims.test.mjs` loads the real initial-Welcome batch RPC and checks
complete, canonical recipient sets, installation authorization, all-or-nothing claims on
last-target package depletion, refill and exact bootstrap-ID retry. The existing
`mls-group-batch-addition.test.mjs` also loads the real epoch-Commit batch claim RPC and checks
that a depleted final device cannot consume an earlier device's package before a subsequent
exact Commit-ID retry. These SQL fixtures use placeholder public MLS wires; they cannot
validate native cryptography, live PostgreSQL concurrency or real device behavior.

`mls-opaque-export.test.mjs` runs the service-role-only DSAR wire RPC in isolated PostgreSQL:
revoked membership, join/clear/rejoin order, wrong conversation, pagination and role denial.
The Edge worker's separate `supabase/functions/export-user-data/{mls-export,export-worker}.test.mjs`
fixtures exercise page validation and the real ZIP generator with fake network/Storage responses;
no native keys or live user data are involved.

`mls-encrypted-media.test.mjs` loads the ciphertext-only bucket migration into isolated
PostgreSQL and checks authenticated Storage RLS for pending/active/legacy chats, sender-folder
spoofing, extra/traversal paths, non-opaque extensions, removal, and the old `chat-media`
downgrade guard. The bucket
accepts only the declared `application/octet-stream` MIME, but a database cannot inspect opaque
bytes to prove a malicious uploader actually encrypted them; native/cross-device tests remain
required. No live Storage objects are created, changed or deleted by this test.

`mls-device-key-packages.test.mjs` exercises the real ADR 0058 per-device directory and
single-use KeyPackage migration against a minimal PostgreSQL session fixture: distinct device
keys, revision pinning, missing devices, owner/participant authorization, expiry, package replay,
revocation, RLS, quota, rollback and account-deletion behavior. The matching KMP RPC client is in
`core/network/e2ee`; it is transport, not an MLS engine. Package signatures, credential identity,
reference hashes, native key lifecycle, complete roster validation at send time, multi-connection
races and staging integration are not proved here. The migration has not been applied to the live
database and does not enable MLS messaging.
