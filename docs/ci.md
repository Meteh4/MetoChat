<!--suppress SpellCheckingInspection -->
# Continuous integration and delivery

Two workflows, both under `.github/workflows/`: **CI** guards every pull request, **Release** turns
a tag into installable artifacts. Everything they run can be run locally with the same commands —
this page is the map.

## CI (`.github/workflows/ci.yml`)

Runs on every pull request and every push to `main`; a new push to a branch cancels the previous
run of the same branch.

| Job | Runner | What it proves |
| --- | --- | --- |
| `structural` | ubuntu | The repo's own checks pass: Compose resources resolve, the app icons and the iOS icon set agree, the chat encryption indicator is intact, rich push and the home-screen widgets are wired, no feature reaches past the design system for a Material widget, plus the tests **of** those checks and the APNs wire test. |
| `jvm` | ubuntu | `./gradlew jvmTest` — every `commonTest` and `jvmTest` in the project (viewer view models, crypto vectors, the resource catalog…) — and the desktop app still compiles. |
| `android` | ubuntu | `:androidApp:assembleDebug` with the SDK platform installed, so `expect`/`actual` drift and Android-only source (Glance widgets, the FCM service) break a PR instead of a release. |
| `ios` | macos-15 | `:shared:linkDebugFrameworkIosSimulatorArm64` and `compileKotlinIosSimulatorArm64` across the modules: the Kotlin/Native side of every `expect` compiles, and the framework Xcode embeds links. |

Deliberately **not** in CI:

- **Device and UI tests.** Nothing here drives a simulator or a phone; the checks in the ADRs
  (`docs/adr/0066-…` has an iOS checklist) are run by hand, on hardware, where the result means
  something.
- **`tools/verify-room-schemas.py`.** It compares the database version against the exported schema
  JSONs under `core/database/schemas`, which are produced by a Room build. The exports for the
  versions in this checkout are not committed yet, so the check fails before it can say anything
  about a pull request. Run it after `./gradlew :core:database:assemble` and commit the JSONs; then
  add it to the `structural` job.
- **A formatter or a linter.** The project has no ktlint/detekt configuration, and introducing one
  would reformat 25 modules in the same pull request that it starts guarding. `PROJECT_RULES.md`
  carries the conventions instead.
- **CodeQL.** Kotlin needs a manual build under CodeQL; the Gradle jobs here already compile every
  platform, and a CodeQL job would compile them a second time.

## Release (`.github/workflows/cd.yml`)

A tag `v1.2.0` (or a manual dispatch) builds:

- `androidApp` — a **release** APK and a debug APK, versioned from the tag (`-Pmetochat.versionName`,
  `-Pmetochat.versionCode=$GITHUB_RUN_NUMBER`, see `androidApp/build.gradle.kts`);
- the desktop installers, on each OS the packager supports: `.deb` on Ubuntu, `.dmg` on macOS
  (`jpackage` only builds its own OS's format);
- on a tag, a GitHub Release carrying all of them with generated notes.

`macos-15` is used rather than `macos-latest` so a runner image update cannot silently move the
Kotlin/Native toolchain.

### Signing

Nothing is signed yet, on purpose and visibly:

- The release APK is **unsigned** — there is no keystore in this repository. To sign it, add a
  `signingConfigs { create("release") { … } }` block fed from secrets
  (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`,
  `ANDROID_KEY_PASSWORD`), and pass them as environment variables from `cd.yml`.
- The desktop installers are unsigned too (no Developer ID, no Authenticode certificate). macOS
  Gatekeeper and Windows SmartScreen will warn on first open.

### Secrets

The build reads Supabase and Firebase values from `local.properties` **or** environment variables
(`core/network/build.gradle.kts`), so CI needs no file:

| Secret | Used by | Without it |
| --- | --- | --- |
| `SUPABASE_URL`, `SUPABASE_PUBLISHABLE_KEY` | Android, desktop | The build succeeds with a warning (ADR 0065 §4); every auth request would fail at runtime. |
| `GOOGLE_WEB_CLIENT_ID` | Android release | Native Google sign-in is disabled; the browser OAuth flow is used. |
| `FIREBASE_ANDROID_APP_ID`, `FIREBASE_PROJECT_ID`, `FIREBASE_API_KEY`, `FIREBASE_SENDER_ID` | Android release | Android devices are not registered for push. |

Only the **publishable** Supabase key may ever be a secret here: the build fails if the value looks
like a `service_role` key.

## When a job goes red

Every Gradle job tees its output to `gradle.log` and then runs `scripts/ci-report-errors.sh`, which
turns the lines that say *what* broke (`e: …`, `error:`, `FAILED`, `Execution failed`,
`Could not resolve`, the first `Caused by:`) into **check-run annotations** and prints the last 40
lines in the job log. Read the annotations first: they are visible on the pull request's Checks tab
without downloading anything.

`scripts/ci-android-sdk.sh` runs before every Gradle job — including the JVM and the iOS ones —
because every module configures an `androidLibrary { compileSdk = … }` target, so *configuring* the
project needs that platform on the machine even when the job builds nothing Android. The runner
images usually ship it; the script installs it when they do not, and warns (rather than fails) when
the SDK channel does not have it — AGP then downloads it itself.

## Running it locally

```bash
# The structural checks, exactly as CI runs them
python3 scripts/verify-compose-resources.py
python3 scripts/verify-app-icons.py
bash    scripts/verify-chat-encryption-ui.sh
bash    scripts/verify-rich-push.sh
bash    scripts/verify-widgets.sh
python3 tools/design-system-reuse-check.py
python3 -m unittest discover -s scripts/tests -p 'test_*.py' -v
python3 tools/test_verify_room_schemas.py
node    --test scripts/tests/ios-apns-wire.test.mjs

# The Gradle jobs
./gradlew jvmTest :desktopApp:compileKotlin --continue
./gradlew :androidApp:assembleDebug
./gradlew :shared:linkDebugFrameworkIosSimulatorArm64   # macOS only
./gradlew compileKotlinIosSimulatorArm64                # macOS only
```

## Dependencies

`.github/dependabot.yml` opens one grouped pull request a week for Gradle dependencies and one for
the actions themselves. Compose Multiplatform, Material 3 and the Compose compiler are excluded
from the automated bumps: `gradle/libs.versions.toml` says they move together, and a grouped bump
of one alone cannot be validated by CI.
