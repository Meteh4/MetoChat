<!--suppress SpellCheckingInspection -->
# ADR 0038: Signed-in devices and remote sign-out — GoTrue session inventory, mirror table, RPC-only revocation, and Profile › Devices

- **Status:** Accepted
- **Date:** 2026-10-21

## Context

A signed-in account could not see where it was signed in, and therefore could not end a session it
no longer controlled. Losing or selling a phone, or leaving a session open on a shared laptop, left
the refresh-token chain of that installation valid for as long as nobody signed it out **from that
installation**. Logging out everywhere was only possible by changing the password, which also
invalidates the sessions the user still wants, and only where that flow exists.

Four expertises shaped the decisions:

1. **Identity & access (`engineering-identity-access-engineer`):** The authoritative inventory of
   sessions already exists inside Supabase Auth (GoTrue): `auth.sessions` holds one row per
   signed-in device, each access token carries the `session_id` claim, and `auth.refresh_tokens`
   links every refresh token to that session. Revoking a session must revoke the **whole
   refresh-token family** and delete the session — otherwise a client that still holds a rotated
   refresh token could mint a new one. GoTrue's own logout (`DELETE FROM auth.sessions WHERE id =
   ?`, `internal/models/sessions.go`) ends at the same state; revoking the family first (GoTrue's
   `RevokeTokenFamily`, `internal/models/refresh_token.go:91`) makes the tokens unusable whether or
   not the schema's cascade fires. The `auth` schema is not exposed to clients and must never be.
2. **Device fleet (`engineering-iot-fleet-engineer`):** A fleet view is only useful if it is
   *complete* and *current*: devices that signed in before this feature existed (or through a
   browser OAuth flow) must appear, a device that has not reported for weeks must be visibly
   inactive rather than silently "online", and a device that was signed out remotely must learn
   that on its next call instead of showing a list it must not trust.
3. **Product/UX:** A destructive action performed on a device the user cannot see needs a clear
   list (what device, which platform, when last used), an explicit confirmation naming the device
   (or the count), and a single one-tap recovery for "my phone was stolen".
4. **Compose Multiplatform & Kotlin:** Everything must live in `commonMain` with a single UI state,
   no new dependencies, and platform identity (device name, OS version, app version, stable
   installation id) only in narrow `expect`/`actual`-style source sets.

## Decisions

### 1. Two sources of truth, one list

`auth.sessions` stays authoritative. `public.device_sessions` mirrors it with what only the app
knows: a stable installation id (generated once and kept in the device's own preferences), a human
device name, the platform, and the OS/app versions.

`public.list_device_sessions()` reads **both**:

1. `reconcile_device_sessions()` closes mirror rows whose GoTrue session no longer exists (reason
   `session_expired`) and deletes rows revoked more than 30 days ago;
2. sessions present in `auth.sessions` without a mirror row are **backfilled** from the user agent:
   the platform is inferred (`android`/`ios`/`unknown`) and the **name stays `null`**. A phone that
   signed in before this migration is therefore listed — and revocable — from the first open of the
   screen. The database never invents display text: an unnamed session gets a localized neutral
   label from the app (`profile_devices_name_unknown`), because a stored "Apple device" would be
   English on every device whatever language the app runs in;
3. the current device's `last_seen_at` is bumped, then every live row is returned with
   `is_current` computed from the JWT's `session_id` claim, current first, then most recently seen.

A mirror row is unique per `auth_session_id`. An account switch on the same installation creates a
new GoTrue session and therefore a new row.

### 2. Revocation is a database RPC, never a client-side token dance

`public.revoke_device_session(p_device_session_id uuid)`:

1. re-checks the caller's own session (`require_auth_session()`);
2. takes the target row with `for update`, scoped to `user_id = auth.uid()` and `revoked_at is null`
   (otherwise `MC029`, already ended);
3. revokes every live `auth.refresh_tokens` row of that `session_id`;
4. deletes the `auth.sessions` row;
5. marks the mirror row `revoked_at = now(), revoked_reason = 'user_revoked'`.

`public.revoke_other_device_sessions()` performs the same revocation (steps 3–5, set-wise) for
**every GoTrue session of the account except the caller's own** — not merely the mirrored rows, so a
device that never opened the list or a browser session is ended too — and returns how many sessions
were ended: the lost-phone one-tap path. The mirror rows follow in the same transaction.

**Latency.** The session is ended immediately **where a session is consulted**: Auth's own
endpoints reject the token (`session_not_found` — GoTrue validates the `session_id` claim against
`auth.sessions`, `internal/api/auth.go` and `internal/api/middleware.go`), this feature's RPCs
reject it via `require_auth_session()`, and the refresh chain is dead, so the installation can never
obtain a new access token.

PostgREST, Storage and an already-open Realtime socket, however, validate the access token
statically: nothing in them reads `auth.sessions`, so a revoked device can keep using them until
that token expires — at most `jwt_expiry = 3600`, one hour, exactly the ceiling GoTrue's own logout
has. The app narrows that window itself: registration, heartbeat and the Realtime-driven refresh all
go through the session-checked RPCs, so the revoked installation receives `MC028` on its next call
(returning to the foreground, or the next signal — normally seconds) and signs out locally, which
clears the session and its cached data (R-OFF-6). The RPCs of the rest of the app are deliberately
**not** wrapped in `require_auth_session()`: that would add a session lookup to every message send,
for a window already bounded by one hour.

### 3. Security model of the migration

- RLS on `public.device_sessions`; **no** insert/update/delete policies. Clients may only `select`
  their own rows.
- All writes go through `security definer` functions with `set search_path = ''`, owner-scoped
  predicates, and `grant execute` only to `authenticated`. RPCs are the *only* writers, so a client
  cannot forge a device name for another account or un-revoke a session.
- Every RPC re-checks the caller's GoTrue session and raises `MC028`
  (`device_session_ended`) when the token names a session that no longer exists; a device signed
  out elsewhere finds out on its next call.
- Device names, OS and app versions are sanitized server-side (length limits, control characters
  stripped); the client's values are never trusted.
- The `device_id` is an installation identifier, not an account or user identifier, and is never
  exported or logged.

### 4. Registration, heartbeat and staleness

The app registers itself (`register_device_session`) at startup and after every account switch, and
sends a heartbeat (`touch_device_session`):

- when the app returns to the foreground, throttled client-side to once per five minutes
  (`touchInterval`),
- **every 15 minutes while it stays there** (`heartbeatInterval`), so a phone left open overnight
  does not look abandoned to the other devices, and
- on every `device_sessions_changed` Realtime signal, which also triggers a quiet refresh.

The ticker is a `delay` loop inside the foreground collector, so leaving the app cancels it; an
interval of `null` disables it (tests, and any platform that would rather save the battery). The
database throttles the write again (60 seconds). `DeviceSession.isStaleAt(now)` (30 days) lets the
screen show "Inactive" instead of a misleading "Active 34 days ago".

### 5. Client layering (PROJECT_RULES §3)

- `core:model`: `DeviceSession`, `LocalDeviceInfo`, `DevicePlatform`, `DeviceSessionError`.
- `core:network`: `DeviceSessionDto` (PostgREST row), `DeviceSessionRemoteDataSource` and its
  Supabase implementation — a **separate** remote data source, so `UserRemoteDataSource` does not
  grow a second concern. RPC names live in one `companion object`.
- `core:domain`: `DeviceSessionRepository` (`StateFlow<List<DeviceSession>?>` plus `refresh`,
  `revoke`, `revokeOthers`) and four use cases. Revoking needs no knowledge of *which* device it is:
  only the server knows the GoTrue session behind the access token, so the repository re-reads the
  list after a successful revoke, and an answer of `MC028` ends the local session. A client-side
  "is this the current device?" flag would be a guess over a list that may already be stale.
- `core:data`: `SupabaseDeviceSessionRepository` (owner-scoped flow, registration, heartbeat,
  Realtime, error mapping), `DeviceIdentity` with `androidMain`/`iosMain`/`jvmMain` implementations,
  and `DeviceSessionMapper`. Registered **eagerly** in `DataModule` (`createdAtStart = true`) so a
  device registers and hears about remote sign-outs from launch, even if the Devices screen is never
  opened.
- `feature:profile:impl`: `DevicesRoute` → `DevicesScreen` with its own `DevicesViewModel`. The list
  is online-only: opening the screen refreshes it, and a failure is shown as a failure (R-OFF-10),
  never as a cached list.

### 6. The screen

Profile › **Security** › Devices shows the count on the row ("This device and 2 others"), then:

- a "THIS DEVICE" section with the current device and a "This device" badge (signing it out remains
  the Profile tab's Log out button);
- an "OTHER DEVICES" section: one tile per device (platform glyph, name, platform + OS version,
  app version, last-used line, "Inactive" when stale) with a destructive **Sign out** text button
  that names the device to accessibility services;
- **Sign out all other devices**, enabled only when there are others;
- every sign-out passes through `MetoAlertDialog` with a destructive confirm naming the device, or
  the count for the bulk action; the copy states that a signed-out device must sign in again and
  that messages it has not sent cannot be recovered (its local data is erased, R-OFF-6);
- the count is a polite live region, because the list changes under the user when another device
  signs in or out;
- a failed first load is a state of the screen (error-tinted `MetoEmptyState` with a retry), not a
  dismissible banner over nothing: dismissing an error must never turn "unknown" into "none";
- a failed refresh over an existing list is a dismissible banner plus its retry, and a failed bulk
  sign-out has its own wording (`OthersSignOutFailed`) rather than the single-device message;
- dismissing that banner does not make the list look current: a quiet "Not up to date" line with
  its retry replaces the banner until a refresh succeeds (a dismissed error must never turn
  "unknown" into "fine");
- the bulk toast reports **how many sessions the server ended**, which can exceed the number the
  confirmation named: a device that signed in between the list and the tap is ended too, and that is
  the wanted end state, so the number is stated rather than quietly capped.
- an unnamed device (a browser sign-in, or one that predates this feature) reads "Unknown device"
  in the app's language, never a noun chosen by SQL.

A full destination (like Storage, ADR 0014) rather than a sheet: the list is potentially long, the
actions are destructive, and it must survive a mis-tap outside the surface.

### 7. Realtime

Two triggers broadcast `device_sessions_changed` on the private `inbox:<user_id>` topic (the same
topic used by `conversations_changed` and `data_export_changed`): an `after insert` one, and an
`after update of device_name, platform, os_version, app_version, revoked_at` one whose `WHEN` clause
compares the old and new values.

Two, rather than one `after insert or update of …`: a row-level `WHEN` clause may not reference
`OLD` on `INSERT`, and `update of` fires whenever a listed column *appears in the `SET` list* — which
the registration upsert always does. Without the comparison every launch would wake every other
device of the account for nothing. No polling, no dedicated channel.

### 8. Privacy, export and deletion

- `device_sessions` are included in the DSAR export (`profile.json.signed_in_devices`), without
  `auth_session_id` or `device_id`. **Decision:** those two columns are the only fields left out;
  they are opaque handles to a security session (like a password hash), not content the user
  authored or would recognise, and exporting `auth_session_id` would let a reader correlate the
  archive with a live session. Device name, platform, versions, `created_at`, `last_seen_at` and the
  revocation tombstone are all included, and `export_manifest.json` counts both device sections
  (`registered_devices`, `signed_in_devices`) so the manifest matches the archive it describes.
- Retention: `reconcile_device_sessions()` forgets closed rows older than 30 days for the account
  that calls it; the migration also schedules a daily `pg_cron` sweep for accounts that never come
  back, and degrades to a notice when the extension is absent (storage limitation, GDPR art. 5).
- Account deletion needs no purge change: `device_sessions` cascades from `profiles`, and the GoTrue
  rows disappear with `auth.users`.
- Signing out on this device erases the local database, outbox, media and exports through
  `SessionLocalDataOwner` (R-OFF-6); the mirror row is closed by `reconcile_device_sessions()` on the
  next read.

### 9. Rejected alternatives

- **Local-only list.** Cannot see another installation, a browser session, or a device that never
  updates; fails the stolen-device requirement.
- **Calling GoTrue's admin logout endpoint from the client.** Requires the service-role key, which
  must never ship in a client; it also cannot revoke the refresh-token family *and* the session in
  one owner-scoped transaction the way the RPC does.
- **A new table as the only source of truth.** Sessions created by GoTrue (browser OAuth, older
  installs, admin-created users) would be invisible and unrevocable.
- **Revoking a device by deleting only its refresh tokens.** The access token would keep working
  until expiry; deleting the session rejects it on the next request.
- **Polling the list.** Realtime already carries the user's inbox topic.

## Consequences

**Positive**

- A stolen device can be signed out from any other signed-in device, in one tap. Every call that
  checks the session (Auth, the device RPCs, the refresh) stops at once; the app signs itself out
  as soon as it hears `MC028`, which is normally the next time it returns to the foreground.
- The list is complete: pre-migration and browser sessions are backfilled and revocable.
- No new dependencies, no service-role key in the app, no client write access to the mirror table.
- The screen degrades honestly: loading, empty, error with retry, and "session ended" are distinct.

**Negative / accepted trade-offs**

- The migration writes directly into `auth.refresh_tokens` and `auth.sessions`, which are GoTrue's
  internal tables. The session delete is what GoTrue's logout does and the token update is its
  `RevokeTokenFamily`; a future GoTrue major version could still rename a column. `supabase/README.md`
  records the dependency, and the staging runbook (§ review, 10.3) must be re-run after every
  Supabase Auth upgrade.
- Static JWT consumers — PostgREST calls, Storage, an already-open Realtime socket — may keep
  accepting a revoked session's access token for up to one hour (JWT expiry). This is GoTrue's own
  logout behaviour; the client-side `MC028` handling closes it for this app in practice.
- An unnamed session shows "Unknown device" in the app's language, and only the platform glyph
  tells the user what it is until that device reports a name (opening the app on it does). This is
  the price of never storing user-facing text in the database.
- Two sign-ins from the same installation (sign out, sign in again) can briefly appear as two rows
  until `reconcile_device_sessions()` closes the older one on the next read.
- `last_seen_at` is only as fresh as the last heartbeat: registration, foreground return, the
  15-minute ticker, and any list or signal. The ticker costs one RPC per device per 15 minutes of
  active use; the trigger deliberately does not fire on `last_seen_at`, so heartbeats never fan
  out to the account's other devices.
- The retention sweep needs `pg_cron`. Without it, tombstones of accounts that never return stay
  until somebody signs in again; the migration says so with a notice rather than failing.

**Verification status (this environment)**

- The SQL in `supabase/migrations/20261101120000_device_sessions.sql` was **not executed**: no
  Postgres or Supabase CLI is available here. Three things were checked mechanically instead of by
  eye: (1) the file parses with `libpg_query` (PostgreSQL 17 grammar) — 40 statements, with all ten
  `plpgsql` bodies and the retention `DO` block parsed by the PL/pgSQL parser as well; (2) every
  `d.`/`new.`/`old.` column reference resolves to a column the migration creates, and the
  `on conflict on constraint device_sessions_auth_session_key` name matches the declared
  constraint; (3) the `auth` columns it touches — `sessions.id/user_id/created_at/updated_at/
  not_after/refreshed_at/user_agent` and `refresh_tokens.session_id/revoked/updated_at` — exist in
  GoTrue's own migrations, where `refresh_tokens.session_id` also carries `on delete cascade`
  (hence step 3 of §2 is a belt over that schema's braces, not the only mechanism).
- What none of that proves is **privilege**: GoTrue's migrations enable RLS on `auth.sessions` and
  `auth.refresh_tokens` and grant `postgres` only `SELECT`. This project's `delete_account()`
  already deletes from `auth.users` as a security-definer function, so the same mechanism is
  expected to work here — but it is an expectation from precedent, not a measurement. The staging
  run (review, §10.3) confirms it, and the fallback if it fails is an Edge Function calling GoTrue's
  admin logout with the service key.
- The Kotlin was **not compiled**: no JDK/Gradle is installed here. Signatures were checked by
  inspection against the files they call.
- 31 unit tests were written but not run: `DeviceSessionRepositoryTest` (11),
  `DeviceSessionMapperTest` (6) and `DevicesViewModelTest` (14). The repository's error mapping is
  injectable (`mapError`) precisely because a Supabase exception cannot be built without an
  `HttpResponse`, so the `MC028` → local sign-out path is testable at all.

> **Correction (ADR 0087, 2026-12-27):** the "Revoke a device's keys" operation below described
> the MLS device directory, which the plaintext migration dropped (`mls_devices` and friends no
> longer exist server-side, and there are no device keys to revoke). Signing a session out is now
> the only device operation: it ends that installation's access to the account. The session rows
> and schema-reading paragraphs below that name MLS tables are historical.

## The three operations the Devices screen offers (P02-054)

These are three different acts with three different effects, and the screen must never let them read as one
button. Recorded here because the distinction is the acceptance condition of P02-054, and because a reader who
only sees the word "device" will otherwise conclude all three revoke the same thing.

| Operation | What it ends | What it does not end | Where it lives |
| --- | --- | --- | --- |
| **Sign out on this device** (logout) | This installation's local session: `auth.signOut(SignOutScope.LOCAL)` with the local clear happening whatever the server answers | Any other session, and the server's own record of this one — the app does not claim either | `SupabaseAuthRepository.signOut()`; scope is pinned by `tools/verify-signout-separation.py` |
| **Sign out a listed session** | One `public.device_sessions` row, by its own id: `revoke_device_session`, or `revoke_other_device_sessions` for the rest | Key material. A signed-out device keeps its MLS leaf and can be re-added by signing in again | `SupabaseDeviceSessionRemoteDataSource.kt`, `DeviceSessionRepository` |
| **Revoke a device's keys** | `mls_devices` eligibility: no new KeyPackages are issued for that leaf and new messages stop being encrypted to it, recorded in the account's key history | Membership in conversations it already joined, and the history it already received — the screen says so in `profile_devices_security_revoke_body`; the group leaf moves only at that group's next commit, which this app does not perform yet | `DefaultDeviceSecurityCenter.revoke`, `revoke_mls_device`, `MlsDeviceDirectorySource.kt` |
| **Delete local data** | What this installation can wipe by itself | Anything the server or another device holds. Offered nowhere as a side effect of the three above, and no copy above may imply it | `LocalTransactions.eraseAll` (clears the local database; the push target in `metochat.push` is deliberately installation state, see AUDIT-363) |

Two properties keep the table honest rather than aspirational:

- **The verbs do not cross.** The cryptographic family never says "signed out", "session" or "password", and the
  session family never says "key", "recipient", "revoked" or "fingerprint". `tools/verify-session-device-copy.py`
  reads both families out of the shipped resource files and fails on a crossover, so the wording cannot rot into
  one operation while the tables stay separate.
- **The RPC families do not cross either.** `revoke_device_session` and `revoke_other_device_sessions` appear only
  in the device-session data source; `revoke_mls_device` only in the security center and the MLS directory source.
  No call site reaches across, which is what makes the two rows above real operations rather than two names for
  one act.

Schema state read from the deployed project on 2026-11-16, catalog-only and read-only through the owner's
connected Supabase access: `device_sessions` — RLS on, 1 policy, 3 triggers; `mls_devices` — RLS on, 2 policies,
1 trigger; `mls_device_key_history` — RLS on, 2 policies, 2 triggers (ADR 0075's table); the session family of
functions (`list_device_sessions`, `register_device_session`, `revoke_device_session`,
`revoke_other_device_sessions`, `reconcile_device_sessions`, `touch_device_session`) and `revoke_mls_device` all
present. No row content was read, and this is not an audit of grants beyond that.

## References

- `supabase/migrations/20261101120000_device_sessions.sql`
- `supabase/functions/export-user-data/index.ts` (`profile.json.signed_in_devices`)
- `core/model/.../user/DeviceSession.kt`, `core/network/.../user/DeviceSessionRemoteDataSource.kt`,
  `core/domain/.../user/repository/DeviceSessionRepository.kt`,
  `core/data/.../user/SupabaseDeviceSessionRepository.kt`,
  `feature/profile/impl/.../ui/devices/DevicesScreen.kt`
- GoTrue: `internal/api/auth.go` (session claim check), `internal/api/middleware.go`,
  `internal/api/logout.go`, `internal/models/sessions.go`, `internal/models/refresh_token.go`
- ADR 0014 (Storage screen), ADR 0035 (theme preference), ADR 0036 (account deletion),
  ADR 0037 (DSAR data export)
