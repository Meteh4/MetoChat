# P02-037 key-update quota tests

Replays `20270118123800` → `123900` → `124000` → `130400` → `131200` → **`20270118131300`** into **PGlite**,
sets `role authenticated` with an `auth.uid()` shim, and drives `register_mls_device` the way the app does. What
it pins is the per-device ceiling: a device the account already has may register **4 new key versions per 24
hours**, and the fifth is refused as `EE033 key_update_quota_exceeded`. Alongside the ceiling: a refusal creates no
directory row **and** appends nothing to `mls_device_key_history` (asserted as a delta, because the recorder
trigger also appends on UPDATE and the harness backdates rows to move windows), leaves the challenge it never
reached unconsumed and usable for the next attempt, is charged by row order rather than `key_version` order
(descending churn spends the budget identically), stays per device rather than per account, leaves
`EE015`/`EE019`/`EE020`/`EE021` answering their own cases — a duplicate identity at a full window is still
`EE021`, not a quota — and keeps the direct `insert` path closed with `42501`.

```
npm install
npm test
```

`node_modules/` is gitignored and is not kept between sessions, so `npm install` is part of the run, not an
optional step. Device ids are generated as real lowercase UUID v4s (P02-002's shape rule fires first and would
otherwise test nothing), and bob's row in group 9 uses a distinct `key_version` because
`mls_devices_one_open_row_per_key` is unique on `signing_key_fingerprint` **across accounts**.

**What this is not.** A green run says the SQL behaves on a fresh database. It does not say the migration is
deployed, and it does not measure the value 4 — that is a judgement recorded as one in the migration header.
It also does not prove the ceiling is exact under concurrency: like `P02-036`, the count is not serialised.

## Replayed chain — what this directory can and cannot measure

Every migration this witness replays, per file, with full timestamps. The list is the boundary of the claim:
a number quoted in a roadmap or handoff that depends on a file **not** named here was measured on a tree that
does not contain it — which is how AUDIT-374's `mls_devices_user_triggers = 0` was produced against a
three-file fixture and then contradicted by the live database. `tools/verify-witness-hygiene.py` reads both
sides of this table, so a chain that drifts without it goes red.

| file | count | migrations replayed, in the order the file lists them | run by |
|---|---|---|---|
| `key-update-quota.test.mjs` | 6 | `20270118123800_mls_device_directory.sql`, `20270118123900_mls_device_registration.sql`, `20270118124000_mls_device_key_history.sql`, `20270118130400_mls_refusal_errcodes.sql`, `20270118131200_mls_device_registration_quota.sql`, `20270118131300_mls_device_key_update_quota.sql` | `npm test` |
