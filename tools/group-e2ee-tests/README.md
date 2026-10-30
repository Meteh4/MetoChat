# Group key delivery database tests

Run `npm ci && npm test` in this directory. PGlite runs PostgreSQL locally in-process with a minimal
schema and auth fixture; these tests do not connect to Supabase or modify real data. They exercise
membership epochs, identity-key changes, idempotence, authorization and leave/rejoin behavior.
They are not a substitute for Supabase integration, concurrent-writer tests, load tests or a
security review. The migration is not a complete or enabled group-encryption implementation.
