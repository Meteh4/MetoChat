# Group key delivery database tests

Run `npm ci && npm test` in this directory. PGlite runs PostgreSQL locally in-process with a minimal
schema and auth fixture; these tests do not connect to Supabase or modify real data. They exercise
membership epochs, identity-key changes, idempotence, authorization and leave/rejoin behavior.
The message-acceptance fixture also reproduces pre-migration plaintext UPDATE, direct-to-group
row moves and mixed-content INSERT gaps, loads `20261130120000_message_security_write_guard.sql`,
and checks refusal, encrypted
edits, legacy quote scrubbing, tombstones, server-owned system events, and still-dual-mode chats.
It uses production-shaped message constraints but not the full schema or RPC suite. These tests are
not a substitute for Supabase integration, RLS, concurrent-writer tests, load tests or a security
review. The migration is not a complete or enabled group-encryption implementation.
