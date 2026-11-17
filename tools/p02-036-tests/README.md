# P02-036 device-registration quota tests

Replays `20270118123800` → `123900` → `124000` → `130400` → `20270118131200` into **PGlite** (the same engine
pattern `tools/p02-directory-tests` uses), sets `role authenticated` with an `auth.uid()` shim, and calls the
enrollment RPCs the way the app does. What it pins is the ceiling itself: eight new device identities land in a
rolling 24-hour window and the ninth is refused as `EE032 device_registration_quota_exceeded`; the refusal leaves
no directory row, no `mls_device_key_history` append, and an unconsumed challenge; a second `key_version` on a
known device is not a new device and still registers at the ceiling; deleting a row reopens the slot immediately
using the still-open challenge; backdating registrations reopens the window without deleting anything; one
account's ceiling is not another's; the older refusals (`EE015`/`EE016`/`EE019`/`EE020`) still fire in the same
order; and a signed-in client still cannot `insert` into `mls_devices` directly (`42501`).

```
npm install
npm test
```

`node_modules/` is gitignored, so the checkout carries `package.json` + the lockfile and nothing else. The
device ids are generated as real lowercase UUID v4s on purpose: `request_mls_device_challenge` enforces the
device-id shape (`EE015`, P02-002), and an id that fails there never reaches the gate under test — the harness
would then be proving nothing about the ceiling while still printing a green line.

**What this is not.** A green run says the SQL behaves on a fresh database. It does not say the migration is
deployed, it does not measure the ceiling's *value* (8 per 24h is a judgement recorded as such in the migration
header), and it cannot demonstrate the concurrency caveat: with no serialisation, `k` simultaneous registrations
can land `8 + k − 1`. That gap is stated in the SQL comment rather than tested, because closing it would mean
locking `profiles` and the roadmap does not ask for a billing quota.

## Replayed chain — what this directory can and cannot measure

Every migration this witness replays, per file, with full timestamps. The list is the boundary of the claim:
a number quoted in a roadmap or handoff that depends on a file **not** named here was measured on a tree that
does not contain it — which is how AUDIT-374's `mls_devices_user_triggers = 0` was produced against a
three-file fixture and then contradicted by the live database. `tools/verify-witness-hygiene.py` reads both
sides of this table, so a chain that drifts without it goes red.

| file | count | migrations replayed, in the order the file lists them | run by |
|---|---|---|---|
| `registration-quota.test.mjs` | 5 | `20270118123800_mls_device_directory.sql`, `20270118123900_mls_device_registration.sql`, `20270118124000_mls_device_key_history.sql`, `20270118130400_mls_refusal_errcodes.sql`, `20270118131200_mls_device_registration_quota.sql` | `npm test` |
