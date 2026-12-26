<!--suppress SpellCheckingInspection -->
# Architectural, Design & Implementation Review: Signed-in devices and remote sign-out (ADR 0038)

- **Date:** 2026-10-21
- **Scope:** End-to-end review of the session/device inventory and remote sign-out feature:
  `docs/adr/0038-device-sessions.md`, `supabase/migrations/20261101120000_device_sessions.sql`,
  `supabase/functions/export-user-data/index.ts`, `core:model`, `core:network`, `core:domain`,
  `core:data`, `core:designsystem`, `feature:profile:api`, and `feature:profile:impl`.
- **Reviewers (four explicit roles):** Senior UI designer · Senior UX designer · Senior Compose
  Multiplatform developer · Senior Kotlin developer.
- **Verdict:** **CONDITIONAL PASS** — design, layering and copy are approved; the analyst register
  (§10) is closed except for the two items that *are* the execution. Two verification gates remain
  open (see §7): the migration has **never been executed against Postgres**, and the Kotlin has
  **never been compiled or run**, because this environment has no JDK/Gradle and no Postgres.
  Nothing below claims a green build.

---

## 1. Executive summary

The feature answers a concrete security failure: a stolen phone could not be signed out remotely.
It reads the account's sessions from Supabase Auth (`auth.sessions`) through a mirror table that
only adds what the app knows (installation id, device name, platform, versions), and it ends a
session by revoking its refresh-token family and deleting the GoTrue session — the state GoTrue's
own logout leaves behind, reached without depending on the schema's cascade. Clients never touch
the `auth` schema and never hold a service key.

On the client, the list is a `StateFlow` in `core:data`, fed by an eager repository registered at
process start, refreshed when the screen opens and on a Realtime `device_sessions_changed` signal,
and shown on a dedicated Profile › Security › Devices destination with per-device confirmation and
a one-tap "sign out all other devices".

The four reviews below cover visual language, interaction and copy, Compose Multiplatform
correctness, and Kotlin/architecture correctness. Findings that were fixed during the review are
listed in §2; residual risks are in §8.

---

## 2. Findings & remediations

| ID | Severity | Area | Finding | Resolution |
| --- | --- | --- | --- | --- |
| **P1-1** | High (Verification) | SQL | The migration was authored without a database: `insert … select … on conflict on constraint … where d.user_id = excluded.user_id`, the `auth.refresh_tokens`/`auth.sessions` writes, and `MC028`/`MC029` raise paths are **unexecuted**. | Reviewed line by line against GoTrue's `LogoutSession`/`RevokeTokenFamily` and the neighbouring migrations; the failure mode is documented in ADR 0038 and in §7 of this review. Must be run on a staging project before merge. |
| **P1-2** | High (Verification) | Kotlin | No JDK/Gradle exists in this environment: none of the new Kotlin has been compiled. | Signatures were checked by inspection against the exact declarations they call (`rpc(function =, parameters =)`, `decodeList`, `MetoDialogAction`, `MetoLoadingIndicator`, `keepListening`, `APPLICATION_SCOPE`). §7 lists every assumed API. |
| **P1-3** | High (Security) | SQL / Client | Backfilling a session from `auth.sessions` would let a row exist without the current device's own row, and a pre-migration session must still be revocable. | `list_device_sessions()` reconciles, backfills from `auth.sessions` (neutral name from the user agent), then returns every live row with `is_current` from the token's `session_id`. The client also tolerates a missing current row (only renders what it receives). |
| **P1-4** | Medium-High (Data integrity) | SQL | The first draft of `register_device_session()` used `default now()` for `created_at`, so an old session would look like it was created when the app was updated. | The insert now reads the row's real `created_at` from `auth.sessions` (`insert … select`), and a `device_id` shorter than 8 characters is stored as `null` instead of failing the `check` constraint. |
| **P2-1** | Medium (Type safety) | UI previews | `previewDevices().take(1)` returned `List<DeviceUi>` where `ImmutableList<DeviceUi>` was required — a compile error the review caught by reading types. | `previewState(devices = persistentListOf(previewDevices().first()))`. |
| **P2-2** | Medium (Accessibility) | UI | Per-row "Sign out" buttons would be announced as a bare verb repeated N times. | Each button carries `contentDescription = "Sign out Pixel 8"` (`profile_devices_sign_out_description`); rows are not merged, so the device name is still read once. |
| **P2-3** | Low (Accessibility) | UI | The device count changes under a screen-reader user when another device signs in or out. | The "OTHER DEVICES" caption is a polite live region. |
| **P2-4** | Low (Copy) | UI | "Devices" row under the Account group mixed identity and security. | Own **SECURITY** group with a count line ("Only this device is signed in" / "This device and 2 others"). |
| **P2-5** | Low (Test coverage) | Tests | Without a compiler, tests are the only executable proof of the mapping. | 31 tests: `DeviceSessionRepositoryTest` (11 — registration, list, Realtime refresh, revoke, revoke-others, sign-out clearing the flow, heartbeat throttle, `MC028`/`MC029` mapping through the `mapError` seam, a network failure that must *not* sign out, foreground ticker entry and cadence), `DeviceSessionMapperTest` (6 — full row, backfilled row, unknown platform, blank versions, trimming, unnamed session), `DevicesViewModelTest` (14 — guards, confirmations, effects, every relative-time bucket, staleness, session-ended, bulk failure, dismissal and its retry). |
| **P2-6** | Low (DSAR) | Edge Function | The data export listed push devices but not signed-in sessions. | `profile.json.signed_in_devices` added (without `auth_session_id`/`device_id`), plus the archive README line. |
| **P2-7** | Medium (UX) | UI state | With no list, the load failure was a dismissible banner: dismissing it fell through to "No devices yet", which says the account has no devices when the truth is that the app does not know. | A failed first load is a state of its own (`MetoEmptyState`, error tint, retry in the action slot); the banner with its dismiss exists only above a list that is still worth reading. |
| **P2-8** | Low (Copy) | UI | The bulk sign-out failure reused the single-device toast ("That device could not be signed out"). | `DevicesEffect.OthersSignOutFailed` with its own message ("The other devices could not be signed out…"), covered by a ViewModel test. |
| **P2-9** | Low (Copy) | Confirmation | The one-device confirmation claimed unsent messages "stay on it undelivered"; a revoked session is ended locally on that device and its database and outbox are erased (R-OFF-6). | Reworded: "Messages it has not sent yet cannot be recovered." |
| **P2-10** | High (Correctness) | Domain/UI | `RevokeDeviceSessionUseCase` took an `isCurrentDevice` flag that the screen filled from `DeviceUi.isCurrent`. That flag is server-computed **for the token that asked**, so over a list that may be minutes old it is a guess — and the screen's own guard makes the argument always `false`, i.e. dead code with a misleading KDoc. | The flag is removed. The repository re-reads the list after every successful revoke: if the revoked session was this device's own, the server answers `MC028` and the existing branch clears the local session. Server-authoritative, no guess, one fewer parameter. |
| **P2-11** | Low (Consistency) | UI | The new group caption was `SECURITY`, while its siblings on the same page are `Account` and `Settings` (`ProfileGroupCaption`, `titleSmall`): one screen, two casing systems. | `profile_group_security` → "Security". The uppercase `MetoSectionCaption` on the Devices screen stays: that is the convention of the feature's own sheets (ADR 0037). |
| **P2-12** | Medium (Test coverage) | Tests | The relative-time buckets — the part of the screen a user reads most — had no test, and neither did the DTO → domain fallbacks; only staleness was covered. | `DevicesViewModelTest` now asserts every bucket (now / minutes / hours / yesterday / days / weeks) and the 30-day override; new `DeviceSessionMapperTest` (5) covers an empty backfilled row, an unknown platform, blank versions and name trimming. |

---

## 3. Senior UI designer

**Verdict: approved.**

- **Visual language:** the screen reuses the established atoms — `MetoSettingTile` in a stack of
  glass rows, `MetoSectionCaption` with a badge, `MetoBackTopBar`, `MetoSecondaryButton`. Nothing
  new is invented for the feature; the only new tokens are one icon family
  (`ic_devices`, `ic_phone_android`, `ic_phone_iphone`, `ic_laptop`) and one setting color
  (`MetoSettingColors.Sessions`, slate `#64748B`), both following `ic_storage.xml` and the existing
  color table.
- **Hierarchy:** "THIS DEVICE" then "OTHER DEVICES" reads in the order the threat model matters
  (what am I, what else is me). The current device is not a button, which is exactly right: its
  sign-out already exists as the page-level Log out.
- **Destructive treatment:** sign-out is the error color on a quiet `TextButton` inside the row, and
  the confirmation is a `MetoAlertDialog` with `isDestructive = true`. The bulk action is a
  secondary button with an error-tinted icon rather than a filled red bar — a destructive action
  that should not be the loudest thing on a security screen.
- **Density:** the platform/version/last-used line is a single `bodySmall` line at most two lines
  long (the tile enforces it), with `·` separators. Long names ellipsize; the badge never wraps.
- **Platform glyphs:** Android/iOS/desktop/unknown map to distinct 24 dp vectors so the list is
  scannable at a glance without reading.
- **Previews:** the list in both themes, the loading state, the failed first load, the
  single-device state, and both confirmations (the dialog itself does not render in a preview, so
  what the previews prove is the screen behind it, R-COMP-40).

**Resolved (R-09):** the first draft let the database name a backfilled row ("Apple device"). That
put an English noun on a localized screen. The name is now nullable end to end and the screen owns
the fallback (`profile_devices_name_unknown` — "Unknown device"), so the only thing SQL contributes
to what the user reads is the platform, which is rendered as an icon and a localized label.

---

## 4. Senior UX designer

**Verdict: approved.**

- **Discoverability:** the row lives where users look for this (Profile › Security), carries a live
  count, and reads as one of the page's existing rows, not a new surface type.
- **Undo-ability:** every destructive action asks first, and the question names the device
  ("Sign out MacBook Pro?") or the count ("Sign out 2 other devices?"). The body states the
  consequence in plain words: the device needs the password to sign in again, and messages it has
  not sent cannot be recovered (its local database and outbox are erased on the next call, R-OFF-6).
- **The lost-phone path is one tap from the list** and needs no per-row hunting: "Sign out all other
  devices" is disabled when there is nothing to end, so it never lies about what it will do.
- **Honest states:** loading (the app's morphing indicator, not a spinner), empty, and two distinct
  failures: a failed first load is its own error state with a retry (it can never decay into "no
  devices"), while a failed refresh over an existing list is a dismissible banner plus a retry. A
  dismissed banner leaves a quiet "Not up to date" line with the same retry (R-15), so putting the
  error away never silently turns an unknown list into a current one. A cached list is never shown
  as if it were current (R-OFF-10).
- **Staleness:** a device unseen for 30 days says "Inactive" instead of "Active 34 days ago"; the
  relative time buckets (now / minutes / hours / yesterday / days / weeks) are symbolic in the
  ViewModel and only formatted in composition, so plurals and languages work without a state
  re-emission per minute; beyond 30 days the row says "Inactive" rather than a date nobody needs.
- **Feedback:** success and failure toasts are typed (`MetoToastKind.Success/Error`), including the
  "no other devices" outcome of the bulk RPC, and `MC028` produces a session-ended toast before the
  root navigation returns to Auth.
- **Double-tap safety:** while any revocation is in flight, every other action is disabled and the
  affected row answers with a small indicator; the ViewModel ignores a second tap.
- **Copy:** sentence case, no jargon ("device", "signed out"), no exclamation marks; every string
  is a Compose Resource.

**Open for UX (P2):** no "this device" sign-out inside the list on purpose (Profile already has Log
out, and duplicating it invites an accident); if support asks for it, it should be a separate row
with a stronger confirmation, not a per-row button.

---

## 5. Senior Compose Multiplatform developer

**Verdict: approved with the compile gate of §7.**

- **All UI in `commonMain`.** No platform-specific UI was needed; the only platform code is device
  identity (name/version) in `androidMain`/`iosMain`/`jvmMain` behind a `core:data` interface.
- **State:** one `StateFlow<DevicesUiState>` from `stateIn(…, WhileSubscribed(5_000), initial)`, one
  `onAction`, one `Channel<Effect>`; `collectAsStateWithLifecycle()` in the destination. No
  `collectAsState`, no state written from composition, no back-writes (R-PERF-11).
- **Stability:** `DevicesUiState`, `DeviceUi` and `DevicesAction` are `@Immutable` + `@Serializable`
  with `ImmutableList`, so the screen's parameters are stable and the compiler report stays clean.
- **Lazy list:** keys are device ids, `contentType` is set per item shape (`caption`, `current`,
  `device`, `empty`, `action`, `error`); no entrance animations that could replay on scroll
  (R-MOT-3). The list is short by nature, but the rules are followed anyway.
- **Tokens:** all colors, spacing, shapes and type styles come from `MaterialTheme`/`MetoSpacing`;
  the only literals are `BADGE_FILL_ALPHA` (a wash of `primary`) and `DISABLED_CONTENT_ALPHA` (for a
  slot that paints itself), both documented, mirroring the design system's `SELECTED_LIGHT_ALPHA`
  convention.
- **Copy and resources:** no hard-coded user-facing text; plurals go through
  `pluralStringResource` (count badge, activity buckets, bulk confirmation and toast, the Devices
  row's summary).
- **Backdrop and toasts:** the content is marked with `metoBackdropSource` and the toast host is
  provided the backdrop in its own layer, so the glass toast is legible over the list without the
  screen becoming a capture of itself.
- **Destination choice:** a route (`DevicesRoute` in `feature:profile:api`, registered in
  `profileNavKeySerializers`) rather than a bottom sheet, matching Storage. A destructive list with
  a scrollable body must not be dismissible by a tap outside; the sheet convention stays for
  single-question flows (theme, export, deletion).
- **Previews:** light/dark plus loading, error and single-device states.

---

## 6. Senior Kotlin developer

**Verdict: approved with the compile gate of §7.**

- **Layering:** `feature:profile:impl` depends only on `core:domain` types (use cases, model). The
  Supabase SDK stays in `core:network`; the DTO → domain mapping lives in `core:data`; the UI never
  sees a DTO or an exception.
- **Separation of concerns:** the feature has its own `DeviceSessionRemoteDataSource`; adding five
  RPCs to `UserRemoteDataSource` would have grown an already broad interface (SRP). RPC names sit in
  one `companion object` per data source.
- **Serialization:** `DeviceSessionDto` is `@Serializable` with `val`-only properties and an
  `InstantIso8601Serializer` on both timestamps; nullable columns (a backfilled row) have defaults
  so a missing field never fails the whole list.
- **Errors:** Supabase/Ktor exceptions are mapped once (`RemoteFailure` → `DeviceSessionError`), and
  the two new server codes (`MC028`, `MC029`) are constants next to the existing ones. `MC029`
  ("already gone") is treated as success by the repository — revocation is idempotent by design.
- **Concurrency:** `suspendRunCatching` keeps `CancellationException` intact; the heartbeat is
  guarded by a `Mutex` and a throttle, so two foreground events cannot race into two writes.
- **Ownership:** the repository follows `LocalDataOwner.userId`; a sign-out clears the list and
  cancels the collectors (`collectLatest`), an account switch cannot leak the previous list, and
  `sessionRepository.signOut()` is only called after the server confirmed the current session ended
  (`MC028`) or the user revoked this device through the use case.
- **Tests:** fakes over mocks (project rule), 31 tests across three suites — repository (11),
  mapper (6), ViewModel (14) — with `runTest` + `StandardTestDispatcher` for the ViewModel,
  `UnconfinedTestDispatcher` inside `runTest` for repository flows, and assertions on effects
  rather than on internal fields. The repository's `MC028` → `signOut()` branch is covered through
  the constructor's `mapError` seam (R-03): a Supabase exception cannot be constructed without an
  `HttpResponse`, so the classifier is injected instead of mocked. The foreground ticker is tested
  with `advanceTimeBy` + `runCurrent` and never `advanceUntilIdle`, which would never return.
- **DI:** the repository is `createdAtStart = true` (registration and remote sign-out detection must
  not wait for the screen); use cases are `factoryOf`; platform identity is bound in each
  `PlatformDataModule`; the ViewModel is spelled out with named `get()`s, like `StorageViewModel`.

**Debt accepted:** the SQL touches GoTrue's internal tables (documented; the session delete is what
GoTrue's logout does, the token revoke is its `RevokeTokenFamily`, and the README + ADR now say the
checks must be re-run after an Auth upgrade). The trigger does **not** broadcast on every
registration any more: the update trigger compares old and new values (R-06), so a repeat launch
with identical details is silent.

---

## 7. Verification log (what could and could not be run)

| Check | Result |
| --- | --- |
| `./gradlew spotlessCheck detekt` | **Task does not exist** — `build-logic/` applies only `kotlin.multiplatform`, Compose, serialization, Koin, Nav3 and the library/feature conventions; there is no Spotless, Detekt or Kover plugin in this repository (PROJECT_RULES §15/§16 describe a target state). Style was therefore checked by reading: official Kotlin import order, ≤120-column lines, `@Suppress` per file as every existing file does. |
| `./gradlew allTests` (including the two new suites) | **Not run** — no JDK/Gradle in this environment. |
| `./gradlew :androidApp:assembleDebug` / desktop / iOS link | **Not run** — no JDK/Gradle in this environment. |
| `supabase db push` / migration execution | **Not run** — no Postgres or Supabase CLI. |
| Migration parsed with `libpg_query` (PostgreSQL 17 grammar, via `pglast`) | **Parses**: 40 statements; all 10 `plpgsql` bodies and the retention `DO` block pass the PL/pgSQL parser. This proves syntax, not semantics — R-01 still needs a database. |
| Migration's `auth.*` column references cross-checked against GoTrue's own migrations | `sessions.id/user_id/created_at/updated_at/not_after/refreshed_at/user_agent` and `refresh_tokens.session_id/revoked/updated_at` all exist. Found: `refresh_tokens_session_id_fkey` is `on delete cascade`, so the explicit revoke is defensive rather than the only mechanism — the ADR says "whether or not the schema's cascade fires", which is now literal. |
| Privileges on `auth.sessions` / `auth.refresh_tokens` | **Unverified (R-01).** GoTrue's migrations enable RLS on both and grant `postgres` only `SELECT`; this project's `delete_account()` already deletes from `auth.users` from a security-definer function, so the precedent is strong — but only a staging run measures it. |
| Edge function `export-user-data` syntax | **Checked**: `esbuild` compiles `supabase/functions/export-user-data/index.ts` with no error after the R-04/R-08 edits (type-stripping only, no type-check). |
| Migration reviewed line by line against GoTrue (`LogoutSession`, `RevokeTokenFamily`, session-claim middleware) | Done by inspection. |
| Kotlin reviewed against the declarations it calls: `PostgrestResult.decodeAs/data`, `rpc(function =, parameters =)`, `MetoAlertDialog`/`MetoDialogAction`, `MetoLoadingIndicator`, `MetoSettingTile` (`onClick` nullable), `MetoSectionCaption(title, modifier, badge)`, `MetoSecondaryButton(…, icon)`, `MetoErrorBanner`, `MetoEmptyState`, `MetoToastState.show`, `MetoToastHost`, `keepListening(log, description)`, `APPLICATION_SCOPE`/`IO_DISPATCHER`, `Clock` (`DataModule` line 91), `InstantIso8601Serializer`, `pluralStringResource` | Done by inspection. |
| Copy and resource keys cross-checked (every `Res.string.*`/`Res.plurals.*` used exists in `strings.xml`) | Done: 45 `profile_devices_*` resources plus `profile_group_security` in a file of 208 entries: none missing, none unused, no duplicate names, the XML parses. |
| Second analyst pass (this document's §10): casing, API contracts, data flow re-read end to end | Done by inspection; 3 findings fixed (P2-10, P2-11, P2-12), 17 items registered. |
| Fix round (§10.4): every item that can be settled without a database or a compiler | 12 closed in code or documentation, 1 deferred with its reason, 2 decided and recorded, 2 open (they *are* the execution). |
| Migration delimiters and structure re-read after the R-06/R-07/R-11 changes | `$$` ×20 balanced, `$retention$` and `$job$` balanced, parentheses balanced, quotes even; one `after insert` trigger, one `after update … when` trigger; no `backfilled_device_name` reference anywhere. |
| Kotlin brace/import/line-length scan over the ten touched files | Braces balanced in all ten; no unused imports except the known `getValue` false positive of a `by` delegate; no line over 120 columns. |
| Access paths cross-checked (route registered, entry installed, ViewModel bound, previews updated) | Done by inspection. |

**Assumptions that CI must confirm first:** the exact `PostgrestRestException` code propagation for
`MC028`/`MC029` (the client relies on the `MC` prefix, which `RemoteFailure` already handles for
every other RPC); `persistentListOf` type inference in the previews; line-length and
`LongParameterList` limits for `DevicesViewModel` (six constructor parameters, within the usual
seven) and §11's preview rule for `DevicesContent` (light and dark provided).

---

## 8. Residual risks and follow-ups

1. **P1 — Run the migration on staging** (`supabase db push` against a scratch project) and verify:
   backfill of a pre-existing session, `is_current` ordering, `MC029` on a second revoke, and that a
   revoked device's next `list_device_sessions()` call raises `MC028`. Include the **privilege
   check**: `revoke_device_session()` performs `UPDATE auth.refresh_tokens` and
   `DELETE auth.sessions` as the migration/function owner. The project already creates a trigger on
   `auth.users` and `delete_account` deletes from it, so the role is expected to have the rights —
   but that is an expectation, not a measured fact, and GoTrue's tables are owned by
   `supabase_auth_admin`. If the update is refused, the fallback is to call GoTrue's admin logout
   from an Edge Function with the service key instead of writing the tables directly.
2. **P1 — Compile and run the test suites** (`:shared:allTests`); fix any import, KDoc link or
   type-inference error the compiler surfaces. Wire Spotless/Detekt first if §15 is to be enforced.
3. **P3 — GoTrue schema dependency (documented, R-17):** the README and the ADR now record that the
   RPCs write GoTrue's internal tables and that the §10.3 checks must be re-run after an Auth
   upgrade; step 4 of the runbook is the smoke test. Nothing more can be done without a database.
4. **P3 — UI test (deferred, R-10):** this repository has no Compose UI-test dependency, source set
   or runner. Introducing all three, uncompiled, would be untested test infrastructure; the
   behaviour is pinned at the ViewModel boundary instead. First candidate when the infrastructure
   exists.
5. **P3 — Structure (accepted, R-13):** `ProfileViewModel` is 789 lines over 24 use cases. The split
   (data export, notification settings) is planned and deliberately not attempted in a round with
   no compiler.
6. **P3 — Trigger volume:** `os_version`/`app_version` remain in the update trigger's column list;
   they change only when the app upgrades, so the volume is a version bump per device, not a
   heartbeat. Revisit only if the broadcast ever shows up in a profile.

---

## 9. Definition of Done (PROJECT_RULES §18) — status

- **Language:** all code, KDoc, strings, migration comments and this document are English. **Done.**
- **Architecture:** features depend on `core:domain` only; Supabase only in `core:network`/`core:data`;
  new routes are `@Serializable` `NavKey`s registered in the polymorphic module. **Done.**
- **Data classes:** `@Serializable`, `val`-only, `@Immutable` UI models with `ImmutableList`. **Done.**
- **UI:** `collectAsStateWithLifecycle`, lazy keys/content types, no hard-coded text/colors/dimensions,
  light/dark previews, motion via tokens. **Done by inspection; compile pending.**
- **Feedback/accessibility:** typed toasts, haptics through `MetoErrorBanner`, confirmations,
  48 dp targets, content descriptions, live region. **Done.**
- **Quality:** unit tests added; `allTests` **not run** in this
  environment; builds on Android/iOS/Desktop **not verified**. **Open.**
- **Docs:** ADR 0038, this review, migration and DSAR export updated. **Done.**

---

## 10. Analyst pass — traceability and the release register

### 10.1 Traceability: what was asked, where it is answered

| Requirement (task) | Where it is answered | Evidence |
| --- | --- | --- |
| "A stolen device cannot be signed out remotely" | `revoke_device_session`, `revoke_other_device_sessions` | ADR 0038 §2; `20261101120000_device_sessions.sql:447–541` |
| "Supabase session list **or** a device table" | `public.device_sessions` mirroring `auth.sessions`, backfilled on read | ADR §1; migration §3 (`list_device_sessions`) |
| "Profile → Devices" | `ProfileDevicesUi` row in the new **Security** group; `DevicesRoute` | `ProfileSections.kt:161–178`, `ProfileRoutes.kt:20` |
| "Revoke the refresh family" | refresh tokens revoked by `session_id`, then the session deleted | ADR §2; GoTrue `RevokeTokenFamily` / `LogoutSession` |
| Device list must be complete | backfill covers pre-migration and browser sessions | ADR §1; `list_device_sessions` insert-select |
| Device list must be current | registration + heartbeat + Realtime `device_sessions_changed` | ADR §4, §7; `SupabaseDeviceSessionRepository` |
| A signed-out device must learn it | `require_auth_session()` → `MC028` → local sign-out | ADR §2 ("Latency"); `RemoteErrorCodes.kt:65` |

Every row is answered; none is answered twice by two competing mechanisms.

### 10.2 Register — what stands between this tree and "flawless"

Severity: **P0** blocks any release, **P1** blocks merge, **P2** should land with the feature,
**P3** is debt to schedule.

This table is the register **as found**, kept unedited for the record. What happened to each item is
in **§10.4**: twelve are closed, one is deferred with its reason, two are decided and recorded, and
the two P0s are open because they are the execution itself.

| ID | Sev | Area | Item | Acceptance criterion | Est. |
| --- | --- | --- | --- | --- | --- |
| R-01 | P0 | SQL | The migration has never run. Privileges on `auth.refresh_tokens` / `auth.sessions`, the `insert … select … on conflict` upsert, the backfill and both error paths are unverified. | On a scratch project: `supabase db push` succeeds; the §10.3 script prints the expected rows and no `permission denied`. | 2 h |
| R-02 | P0 | Kotlin | Nothing compiles, nothing runs. | `./gradlew :shared:allTests :androidApp:assembleDebug :desktopApp:packageDistributionForCurrentOS` green; iOS link green on macOS; 31 device tests pass. | 1 h + CI |
| R-03 | P1 | Tests | The `MC028` → `sessionRepository.signOut()` branch of the repository has no test: `PostgrestRestException` needs an `HttpResponse` and the project has no `ktor-client-mock`. | Either a one-line seam (`mapError: (Throwable) -> DeviceSessionError` default parameter, used by the three mapping sites) or `ktor-client-mock` in `core:data:commonTest`; a test asserts that a list answering `MC028` calls `signOut()` and clears `sessions`. | 1–2 h |
| R-04 | P1 | Release | `export-user-data` selects `device_sessions`; a 404 fails the **whole** DSAR export (`restSelect` throws). Deploying the function before the migration breaks a legal-obligation flow. | README §Deploy states the order (migration → functions), or `restSelect` treats a 404/`42P01` as "section absent" and the archive ships without it. | 30 min |
| R-05 | P1 | Product | `last_seen_at` only moves on registration, foreground return, list and signals; a device left open all day reports its morning timestamp. | Either a foreground ticker (inject the interval; `backgroundScope` + `advanceUntilIdle` needs `runCurrent` in tests) **or** an explicit accepted-limitation note in the ADR and the row's copy. | 2–3 h |
| R-06 | P2 | SQL | The trigger is `after insert or update of …`, which fires whenever those columns are *mentioned* in `SET` — every registration broadcasts to all of the user's devices. | Add `when ((old.device_name, old.platform, old.os_version, old.app_version, old.revoked_at) is distinct from (new.…))`; a second identical registration sends no broadcast. | 20 min |
| R-07 | P2 | SQL | If the GoTrue session disappears between `require_auth_session()` and the `insert … select`, registration silently inserts nothing and the client believes it succeeded. | `get diagnostics … = row_count` after the insert; `0` → `raise … 'MC028'`. | 20 min |
| R-08 | P2 | Privacy | The DSAR omits `auth_session_id` and `device_id`, and the manifest's `counts` has no entry for signed-in devices. Both omissions are defensible (they name sessions, not content) but are not recorded as decisions. | One line in ADR §8 recording the decision (with the DPO's reasoning), plus `counts.signed_in_devices` (and `registered_devices`) for a manifest that matches its archive. | 30 min |
| R-09 | P2 | i18n | Backfilled names are English database nouns ("Apple device") on an otherwise localized screen. | Model takes a nullable `deviceName`; the screen falls back to a resource (`profile_devices_platform_*` already exists). | 1 h |
| R-10 | P2 | Tests | No UI test: the confirm → revoke path and the disabled bulk button are only covered at the ViewModel boundary. | `runComposeUiTest` in `feature:profile:impl`: tap "Sign out", assert the dialog, accept, assert the effect; one-device state leaves the bulk button disabled. | 2 h |
| R-11 | P2 | Ops | Revoked rows are purged only when the owner next lists; a user who never returns keeps them forever (storage limitation). | A `pg_cron` job (or a clause inside `delete_account`/an admin sweep) deletes `revoked_at < now() - 30 days` for all users; verified with two users. | 1 h |
| R-12 | P3 | Build | `feature:profile:impl` uses `kotlinx-datetime` through `core:ui`'s `api` edge without declaring it. | Declare `implementation(libs.kotlinx.datetime)` in the module (one line, no behaviour change). | 5 min |
| R-13 | P3 | Structure | `ProfileViewModel` now takes 24 constructor parameters. | Extract the four Settings-group collaborators into a `ProfileSettingsDependencies` holder, or split the export/settings state into its own ViewModel. | 3 h |
| R-14 | P3 | Copy | `profile_devices_row` and `profile_devices_title` are both "Devices". | One resource used twice, or two strings if the tab title ever differs. | 5 min |
| R-15 | P3 | UX | A dismissed refresh banner leaves a stale list with no visible marker. | Keep a subtle "not updated" line in the section caption, or make the banner non-dismissible while `loadError != null`. | 30 min |
| R-16 | P3 | Counts | The bulk toast reports the server's count, which can exceed the number the confirmation named (a device signed in after the list was fetched). | Either re-list before confirming, or accept and document that the number is "how many were ended". | 30 min |
| R-17 | P3 | Upstream | The migration writes GoTrue's internal tables with no pin. | A note in README (Auth version) plus a smoke test in the staging script that a revoke still deletes the session after an Auth upgrade. | 30 min |

**Already closed in this pass:** P2-10 (client-side "is this the current device?" replaced by a
server-authoritative `MC028` after the revoke), P2-11 (Security caption casing), P2-12 (relative
time + mapper tests).

### 10.3 Staging runbook for R-01

The checks below are written to be run on a scratch project with two signed-in devices (A = the one
holding the psql session, B = a phone). They cannot be run here (no Postgres), so the exact psql
incantation is itself part of what R-01 verifies.

**Setup — act as user A's session inside a transaction** (the `postgres` role, `psql`):

```sql
begin;
select set_config('role', 'authenticated', true);
select set_config(
  'request.jwt.claims',
  json_build_object(
    'sub', '<USER_A_UUID>',
    'role', 'authenticated',
    'session_id', '<SESSION_A_UUID>'
  )::text,
  true
);
```

| # | Check | Query | Expected |
| --- | --- | --- | --- |
| 1 | Backfill | `select public.list_device_sessions();` | every live `auth.sessions` row of A, exactly one `is_current = true`, and that one first |
| 2 | Registration keeps the real sign-in time | `select public.register_device_session('installation-1','Staging phone','android','16','1.4.0'); select created_at from public.device_sessions where user_id = auth.uid();` | `created_at` equals `auth.sessions.created_at`, **not** `now()` |
| 3 | Registration is idempotent | repeat #2 | still one row per `auth_session_id`, no error |
| 4 | Revoke B | `select public.revoke_device_session((select d.id from public.device_sessions d where d.user_id = auth.uid() and d.revoked_at is null and d.auth_session_id <> public.current_auth_session_id() limit 1));` | row gone from `auth.sessions`, mirror row `revoked_reason = 'user_revoked'` |
| 5 | Revoke B twice | repeat #4 | `MC029` (`device_session_not_found`) |
| 6 | B learns it | from **device B**: `select public.list_device_sessions();` | `MC028` (`device_session_ended`) |
| 7 | Revoke others | `select public.revoke_other_device_sessions();` | integer ≥ 0; A's session still exists |
| 8 | Privilege assumption | `select count(*) from auth.refresh_tokens where user_id = auth.uid() and session_id is null;` (as `postgres`) | `0`; a non-zero count changes what "sign out all other devices" means for legacy tokens |
| 9 | Broadcast | subscribe to `inbox:<A_UUID>` as A, then run #2 | one `device_sessions_changed`; a second identical registration sends **none** (R-06 landed: the update trigger compares values) |
| 10 | Cascade | `delete from auth.users where id = '<USER_A_UUID>';` (scratch only) | `device_sessions` rows for A are gone |

`commit;` discards the impersonation; every step above is read-only apart from the ones that are
supposed to write.

**Interpretation rule:** a step that produces any other answer is a defect, not a "looks fine".
Steps 4–6 are the security-critical ones: they are the only executable proof that a lost phone can
be cut off, and they cannot be replaced by a code review.

### 10.4 Close-out — what the fix round changed

Every register item that can be settled without a compiler or a database was settled in this round.
The two P0s cannot be: they *are* the execution. Nothing below is a partial change — an item is
either fixed, or decided and recorded with its reasoning.

| ID | Status | What was done |
| --- | --- | --- |
| R-01 | **Open — needs staging** | Partially de-risked: the file now **parses** with the real PostgreSQL 17 grammar through `libpg_query`, including all ten PL/pgSQL bodies, the retention `DO` block and both triggers; every column reference resolves; the `auth` columns it touches exist in GoTrue's migrations. What remains is semantics and **privilege** — GoTrue enables RLS on `auth.sessions`/`auth.refresh_tokens` and grants `postgres` only `SELECT`, so the staging run must prove that a security-definer RPC owned by `postgres` may write them (precedent: `delete_account()` deletes from `auth.users`). §10.3 is the procedure; re-run it after every Auth upgrade (R-17). |
| R-02 | **Open — needs a JDK** | Unchanged. 31 tests written, none executed. |
| R-03 | **Fixed** | `SupabaseDeviceSessionRepository` takes `mapError: (Throwable) -> DeviceSessionError = { it.toDeviceSessionError() }` and uses it at all five classification sites. Tests inject `SessionEnded` / `Network`, so the `MC028` → `signOut()` branch and the "network must not sign out" branch are both covered without `ktor-client-mock`. |
| R-04 | **Fixed (both halves)** | `restSelect` names the missing table and the migration to apply when the answer is 404 / `42P01` / `PGRST205`, so a DSAR failure reads as an instruction, not a status code. `supabase/README.md` §Deploy states "migrations before functions" with the reason. The export still fails loudly: shipping a legally incomplete archive silently would be worse than failing. |
| R-05 | **Fixed** | `heartbeatInterval: Duration? = 15.minutes` plus `followForeground(inForeground)`: the first foreground entry is throttled against the registration timestamp, every later tick calls `touchCurrentDevice(force = true)`. Leaving the foreground cancels the ticker (`delay` inside the collector). `null` disables it — which the tests use, because `advanceUntilIdle` never returns while a ticker is scheduled. |
| R-06 | **Fixed** | Split into `device_sessions_after_insert` and `device_sessions_after_update … when (…) is distinct from (…)`. A row-level `WHEN` may not read `OLD` on insert, and `update of` alone fires on any `SET` mention — the comparison is what makes a repeated registration silent. |
| R-07 | **Fixed** | `register_device_session` declares `written_rows integer`, reads `get diagnostics` after the upsert and raises `MC028` when it wrote 0 rows. |
| R-08 | **Fixed** | ADR §8 records the decision (`auth_session_id` / `device_id` are opaque session handles, like a password hash) and the retention rule. `export_manifest.json` now counts `registered_devices` and `signed_in_devices`, so the manifest matches the archive it describes. |
| R-09 | **Fixed** | `device_name` is nullable from SQL to `DeviceUi`; `backfilled_device_name()` is gone and the backfill writes `null`. The screen resolves `displayName()` → `profile_devices_name_unknown` for the row, the action description, the dialog title and the toast, so no English noun is ever stored or shown. `DeviceSessionMapperTest` and `DevicesViewModelTest` pin it. |
| R-10 | **Deferred — recorded** | There is no Compose UI-test infrastructure in this repository: `libs.versions.toml` has no `compose.uiTest` entry, no module has a `commonTest` Compose test source set, and there is not one `runComposeUiTest` call in the tree. Adding it here would mean introducing the dependency, the runner and the platform glue for the first time — and it cannot be compiled in this environment, so the "test" would be unverified code pretending to be verification. The behaviour it would pin (confirm → accept → effect; bulk disabled with one device) is instead asserted at the ViewModel boundary, where it runs without a renderer. **Follow-up:** when the project gains Compose UI tests, this is the first candidate. |
| R-11 | **Fixed** | Migration §6 `do $retention$` block schedules `purge_revoked_device_sessions()` daily at 04:30 through `pg_cron` when the extension exists, raises a notice when it does not, and swallows its own errors so the migration never fails on a project without the extension. |
| R-12 | **Fixed** | `implementation(libs.kotlinx.datetime)` in `feature:profile:impl`, with the reason in a comment: the module formats instants itself instead of inheriting them through `core:ui`. |
| R-13 | **Decided — accepted, and now bounded by the compiler** | The 23 parameters are 23 use cases injected by name; counting them is a symptom, the ~800-line file is the disease, and the cure is a split (data export and notification settings are the two self-contained halves), not a parameter holder that hides the same graph. The build has since shown the cost is no longer only stylistic: **Koin generates `viewModelOf` only up to 22 constructor parameters**, so parameter 23 forced `ProfileFeatureModule` to spell the definition out. The ceiling is now real, and the next feature that needs a use case here will hit it again — which turns R-13 from debt into the next refactor's justification. The trigger condition is the next behaviour change in this file. |
| R-14 | **Fixed** | `profile_devices_row` removed; `profile_devices_title` is the one "Devices" string used by both the tab and the row. |
| R-15 | **Fixed** | `DevicesUiState.isLoadErrorDismissed`. Dismissing the banner leaves a `NotUpToDate` row ("Not up to date" + "Try again") until a refresh succeeds, so a dismissed error never turns "unknown" into "fine". The marker is cleared by success and by `LoadErrorDismissed` only — not by the next failure, which re-shows the banner. |
| R-16 | **Decided — documented** | The count is the server's tally of ended sessions, and the toast phrases it as an outcome. `DeviceSessionRepository.revokeOthers` and the use case now say so in KDoc, and the screen carries the note at the emission site. Re-listing before confirming would add a round trip and still race the tap. |
| R-17 | **Fixed (note + procedure)** | `supabase/README.md` records that the RPCs write GoTrue's `auth.sessions` / `auth.refresh_tokens` and that the staging checks must be re-run after an Auth upgrade; ADR 0038's trade-off names the same dependency. The smoke test is step 4 of §10.3 — a revoke must still delete the session before the feature is declared healthy. |

**Net:** 12 of 17 closed in code or documentation, 1 deferred with its reason, 2 decided and recorded,
2 open because they require a database and a compiler respectively.

### 10.5 Verification performed in this round

Re-run after the changes above, because a register that is closed on paper must survive a scan:

| Scan | Result |
| --- | --- |
| Migration syntax | Parsed with `libpg_query` (PostgreSQL 17): 40 statements, all 10 PL/pgSQL bodies, the retention `DO` block; `$$`, `$retention$`, `$job$` balanced; parentheses and quotes balanced |
| Migration references | Every `d.`/`new.`/`old.` column resolves to a declared column; `device_sessions_auth_session_key` is the constraint the upsert names; the `auth.*` columns come from GoTrue's migrations |
| Edge function syntax | `esbuild` compiles `export-user-data/index.ts` cleanly after the R-04/R-08 edits |
| Triggers | exactly one `after insert`, one `after update … when`; no `old` in the insert trigger |
| `backfilled_device_name` | no references left in SQL, Kotlin or the ADR — only the register's record of its removal |
| String resources | 45 `profile_devices_*` entries in a 208-entry file, no duplicates, every reference resolves, none unused; the XML parses |
| English-only | no Turkish text in code, resources, migrations, ADR or this review |
| Line length | no new line over 120 columns (the two long lines in `ProfileViewModel` predate this work) |
| Kotlin structure | braces balanced in all ten touched files, imports all used (one known `getValue` delegate false positive), no `select("*")` in the new data source |
| First real compile (Android Studio, macOS) | **Three errors, all missing imports** — two device use cases registered in `DomainModule` without their `import` lines, and `MetoBackTopBar` used in `DevicesScreen` without one. Fixed. The lesson is recorded because the earlier scans only proved *nothing is imported twice*, never *everything used is imported*: only a compiler closes that gap, which is exactly what R-02 says. |
| Second compile round (iOS simulator target) | **Two errors, both design limits rather than typos.** (1) `distinctUntilChanged()` on `isAppInForeground`: applying it to a `StateFlow` is deprecated at `ERROR` level in current kotlinx-coroutines, because a StateFlow already conflates — removed, with the reason in place. (2) `viewModelOf(::ProfileViewModel)` stopped resolving: Koin only generates that overload up to **22** constructor parameters and this view model now takes 23, so the module spells the definition out with named `get()`s. That turns R-13 from style debt into a measured ceiling. |
