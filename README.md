# MetoChat

A Kotlin Multiplatform chat app for **Android, iOS and Desktop (JVM)**, built with Compose Multiplatform,
Navigation 3, Koin and Supabase.

> 📐 **Project rules:** See [PROJECT_RULES.md](./PROJECT_RULES.md) for all architecture, coding, performance, and process standards. These rules are binding.

## Features

- **Authentication** (Supabase Auth)
  - Email + password sign-up with a 6-digit email verification code (resend with cooldown)
  - Email + password sign-in (unconfirmed accounts are sent to the verification step)
  - Forgot password: email code + new password
  - Native Google and Apple sign-in (Credential Manager / GoogleSignIn-iOS / AuthenticationServices), browser OAuth as fallback
  - Live password requirements, field-level validation, persistent sessions with auto refresh
- **Home**: Chats, Groups and Profile tabs (Navigation 3), friends (add friend, requests) and new chats
- **Chats**: live chat list (last message preview, unread badge, typing, online status, seen ticks)
- **Messaging** ([ADR 0002](./docs/adr/0002-messaging-architecture.md), [ADR 0003](./docs/adr/0003-media-messages.md))
  - Text, photos and albums (up to 10), videos, voice messages (with waveform), documents and locations
  - Optimistic sending with upload progress, retry and discard; files in a private Supabase Storage bucket
  - Full-screen photo and video viewer; documents open in the system's default app
  - Location picker and viewer on OpenStreetMap (free: no API key, no billing)
  - Typing indicator, read receipts, keyset pagination

## Getting started

1. **Supabase:** follow [supabase/README.md](./supabase/README.md) to create the project and apply
   the auth configuration and migrations.
2. **Credentials:** copy `local.properties.example` to `local.properties` and set
   `SUPABASE_URL` and `SUPABASE_PUBLISHABLE_KEY`. `local.properties` is git-ignored.
   Never use the `service_role` key.
3. **Run**
   - Android: `./gradlew :androidApp:assembleDebug` (or the run configuration in Android Studio)
   - Desktop: `./gradlew :desktopApp:run`
   - iOS: open [`iosApp`](./iosApp) in Xcode and run

## Module structure

```
androidApp / desktopApp / iosApp   Platform entry points (Koin start, deep links)
shared                             App shell: root graph switch, NavDisplay, Koin root module
core/
  common                           AppResult, coroutine helpers, DI qualifiers
  model                            Pure @Serializable domain models (AuthUser, AuthState, AuthError…)
  domain                           Repository interfaces, use cases, validators
  network                          Supabase client (BuildKonfig credentials, per-platform auth config)
  data                             Supabase repository implementations and error mapping
  designsystem                     MetoChatTheme (Material 3), icons, reusable components
  navigation                       Navigator, EntryProviderInstaller
feature/
  auth/{api,impl}                  Routes / sign-in, sign-up, verify email, forgot + reset password
  conversations/{api,impl}         Routes / chats screen (placeholder)
build-logic                        Gradle convention plugins (metochat.kmp.*)
supabase                           config.toml, email templates, SQL migrations
docs/adr                           Architecture decision records
```

## Tests

```bash
./gradlew jvmTest                    # all modules, JVM
./gradlew testAndroidHostTest        # all modules, Android host
./gradlew iosSimulatorArm64Test      # all modules, iOS simulator
```

## Deep links

The app handles `metochat://auth-callback` (OAuth and email callbacks):
- Android: intent filter on `MainActivity` (`singleTask`)
- iOS: `CFBundleURLTypes` in `Info.plist` + `onOpenURL`
- Desktop: a temporary localhost callback server (no URL scheme needed)
