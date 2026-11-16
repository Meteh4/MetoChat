# P02-028 push-registration cleanup tests

Replays the shipped `device_tokens` section of `20261016120000_notifications.sql` and the session half of
`20261101120000_device_sessions.sql` into **PGlite**, applies **`20270118131500_push_registration_session_binding.sql`**
whole on top, and drives the two RPC families the way the app does. 10 assertion groups:

1. a registration binds the row to the session named by the caller's own token — the value is derived, not passed;
2. a token with no `session_id` claim still registers (writes NULL) and an anonymous call is still refused `MC401`;
3. `unregister_device_token` answers `1` / `0` / `0` — removed, already gone, malformed — so "nothing matched" is no
   longer indistinguishable from silence;
4. a token that changed hands rebinds to the new owner's session, and the previous owner's unregister removes
   nothing (`0`);
5. **the box:** signing a device out from another phone removes *that* device's push row, returns `1`, and leaves the
   credential kill (refresh family, GoTrue session, mirror row) exactly as ADR 0038 defines it;
6. the residual, measured: a row with no binding survives a session revocation and the count says `0`;
7. another account revoking one of my sessions answers `MC029` and removes nothing;
8. the bulk path: `revoke_other_device_sessions`' integer still counts **sessions ended** (1) while **two**
   registrations went away — the fixture registers a second row for the same session precisely so a function that
   returned a row count could not pass this group;
9. the new column did not widen the client surface: own rows readable, a forged insert for another account refused, a
   cross-account delete matching nothing, `truncate` denied;
10. deleting the account still cascades its registrations.

## What it does not prove

That anyone *shows* the count. `SupabaseNotificationRemoteDataSource.unregisterDevice` and
`SupabaseDeviceSessionRemoteDataSource.revokeDeviceSession` both discard the response body — measured, and the
reason no Kotlin had to change — so the numbers are for the server, this file, and whoever investigates. Turning
them into UI state is a product decision with its own acceptance, not a rename.

## Concessions, all of them in the file

- `auth.uid()` / `auth.role()` / `auth.jwt()` are the platform's own definitions (PGlite ships no `auth` schema).
- `auth.sessions` and `auth.refresh_tokens` are **stubs** with only the columns the shipped functions read, so group
  8 derives its expectation from those stubs rather than claiming to have tested GoTrue. Reads of them run as the
  owner: in the deployment, `auth.*` is not a client surface at all.
- `public.reconcile_device_sessions()` is a no-op stub (the shipped version backfills mirror rows from `auth.sessions`).
- `current_auth_session_id()`, `require_auth_session()`, `create table public.device_sessions` and the whole
  `device_tokens` section are sliced **verbatim** out of their migrations.

Run:

```bash
cd tools/p02-028-tests && npm install && npm test
```

## Replayed chain — what this directory can and cannot measure

Every migration this witness replays, per file, with full timestamps. The list is the boundary of the claim:
a number quoted in a roadmap or handoff that depends on a file **not** named here was measured on a tree that
does not contain it — which is how AUDIT-374's `mls_devices_user_triggers = 0` was produced against a
three-file fixture and then contradicted by the live database. `tools/verify-witness-hygiene.py` reads both
sides of this table, so a chain that drifts without it goes red.

| file | count | migrations replayed, in the order the file lists them | run by |
|---|---|---|---|
| `push-cleanup.test.mjs` | 3 | `20261016120000_notifications.sql`, `20261101120000_device_sessions.sql`, `20270118131500_push_registration_session_binding.sql` | `npm test` |
