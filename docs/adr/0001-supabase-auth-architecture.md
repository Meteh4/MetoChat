<!--suppress SpellCheckingInspection -->
# ADR 0001: Supabase authentication architecture

- **Status:** Accepted
- **Date:** 2026-10-04

## Context

MetoChat needs sign-up, sign-in, password recovery and social login (Google, Apple) on Android, iOS
and Desktop from a single Compose Multiplatform code base, using Supabase Auth (`PROJECT_RULES.md` §8).

## Decisions

### 1. Codes (OTP) instead of magic links for email flows
Sign-up confirmation and password recovery use the 6-digit code from the email
(`verifyEmailOtp(SIGNUP | RECOVERY)`).
- Works the same on every platform. Desktop has no reliable custom URL scheme, and links opened on
  another device (e.g. a laptop mail client) cannot complete a mobile session.
- The user never leaves the app, so we don't lose the in-progress state.
- Consequence: the email templates **must** contain `{{ .Token }}` (`supabase/templates/`).

### 2. Browser OAuth with PKCE for Google and Apple
Google and Apple use `signInWith(Google | Apple)` with `FlowType.PKCE`. Android opens a Custom Tab,
iOS opens Safari, and Desktop uses a temporary localhost callback server. Mobile callbacks arrive at
`metochat://auth-callback` and are exchanged with `exchangeCodeForSession` by `AuthCallbackHandler`.
- One implementation for all targets, with no Google Play Services or Apple native SDK dependency.
- Native sign-in (Credential Manager on Android, `ASAuthorizationController` on iOS via `signInWith(IDToken)`)
  can replace it later behind `SocialAuthRepository` without touching the UI. That needs its own ADR.

### 3. The root graph is derived from `AuthState`, not navigated to
`AppViewModel` maps `AuthState` to `RootState` (`Loading`, `Auth`, `Main`). Each root has its **own**
Navigation 3 back stack, so signing in or out replaces the stack completely (R-NAV-11). Auth screens
never navigate after a successful sign-in; the root switches on its own.
- Each graph also owns a `ViewModelStore` (held by `AppViewModel`, so it survives configuration
  changes). Leaving a graph clears all of its ViewModels, and returning starts from fresh state.
- `PasswordRecovery` stays in the `Auth` graph. The temporary recovery session never reaches the main graph.
  If the user leaves the reset screen before setting a new password, the session is discarded.

### 4. Credentials via BuildKonfig
`SUPABASE_URL` and `SUPABASE_PUBLISHABLE_KEY` come from `local.properties` (git-ignored) or
environment variables (CI) and are compiled into `SupabaseBuildConfig`. Only the publishable key is
ever used. Missing values fall back to a placeholder so the app still starts and logs a warning.

## Deviations from PROJECT_RULES.md

| Rule | Deviation | Reason |
| --- | --- | --- |
| §8.1 / R-DI-1: align versions with `supabase-bom` / `koin-bom` | One shared `version.ref` per library family in `libs.versions.toml` | Gives the same alignment without depending on `platform()` support in KMP source sets (native targets). Re-evaluate when BOMs in KMP `commonMain` are fully supported. |
| R-NAV-1: `NavigationState` as the single source of truth | `Navigator` in `core:navigation` wraps the `NavBackStack` of the current root graph | Same intent: the app owns the back stack and features only call `navigate` / `goBack`. The type is named after its role. |
| §8.1: install Postgrest, Realtime, Storage, Functions | Only `Auth` is installed for now | Avoids unused dependencies. Each plugin is added with the feature that needs it. |

## Consequences

- New features add destinations by providing a named `EntryProviderInstaller` and a route
  `SerializersModule` in their `:api` module, then registering both in `:shared`.
- Supabase dashboard settings must match `supabase/config.toml`, or `supabase config push` must be run.
