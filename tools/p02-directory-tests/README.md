# P02 device-directory tests

Runs `supabase/migrations/20270118123800_mls_device_directory.sql` and `20270118123900_mls_device_registration.sql` against a **real Postgres** (PGlite, the same engine pattern
`tools/group-e2ee-tests` uses) and asserts the invariants the migration claims: one identity per account/device/key-version, one active row per device,
one open row per signing key, the identifier and ciphersuite checks, the state/timestamp agreement, read-only grants for clients, that the legacy
`public.device_keys` directory is untouched, and — for the RPC migration — that a challenge is single-use and account-scoped, that a registration without a proof
is refused, that a duplicate identity is a typed conflict, that a signed-in client cannot write the table directly, that the active-only view hides pending rows,
and that revocation is refused across accounts, retires the owner's row, removes it from the active fan-out view, and appends an observable revoked-generation history entry.

```
npm install
npm test
```

**What this is not.** A green run here says the SQL executes and the constraints behave on a fresh database. It does **not** say the migration is
deployed, and it does not replace the probe against the live project: P02-009/P02-010 stay open until the owner pushes and the deployed shape is read.
