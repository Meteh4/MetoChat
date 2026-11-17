# android-vault spike — what it is and how to run it

A standalone Android app that answers questions the JVM tests cannot: what the platform
keystore actually does with a 256-bit AES-GCM key on a real device. Nothing here is MetoChat's
vault — the sample secret is fixed text, there is no network, no backup, and the aliases are this
app's own. It lives under `docs/` on purpose, so it is never part of the app build or CI.

It exists to support the Android wrapping-key acceptance (roadmap P01-003, ADR 0066 §2 L1):
that key must be non-exportable *where supported*, and the production provider
(`core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/e2ee/AndroidWrappingKeyProvider.kt`) requests StrongBox on API 28+ with a
documented fallback to the TEE. Which of the two a given phone returns is a property of the phone.

## Build and install

The project has no wrapper of its own. Either use a Gradle on `PATH`:

```
cd docs/qa/manual-spikes/android-vault
gradle :app:assembleDebug
```

or drive it from the repository root, which uses the root wrapper's Gradle:

```
./gradlew -p docs/qa/manual-spikes/android-vault :app:assembleDebug
adb install -r -t docs/qa/manual-spikes/android-vault/app/build/outputs/apk/debug/app-debug.apk
```

`app/build.gradle.kts` pins its own Android Gradle Plugin version, so it resolves independently of
the root build. `minSdk` is 24, `targetSdk`/`compileSdk` track the app.

## The four buttons

| Button | What it proves |
| --- | --- |
| Create synthetic record | A key generated with the same spec shape as the app's, wrapped once, stored as ciphertext in `SharedPreferences` — and `getEncoded()` is `null`, i.e. the key handle does not yield material. |
| Verify after restart | The wrapped record still opens from a **new process**; the record carries a random per-process token and the button refuses while it still matches, so a same-process reopen cannot fake a pass. This is the persistence half; a keystore key that only lives within one process would be useless. |
| Check unavailable synthetic key | Decrypting with a **missing** alias fails closed: no key is created behind the caller's back and the stored record is unchanged. This is the "never regenerate a key that exists but cannot be read" rule. |
| Probe StrongBox backing | Asks for `setIsStrongBoxBacked(true)` exactly as the app does and reads back `KeyInfo.isInsideStrongBox()`. It reports three distinct device answers — accepted and inside StrongBox, accepted but sitting in the TEE, or refused outright. The probe alias is deleted afterwards either way, because StrongBox holds a handful of keys per app and a leftover probe key could change what the installed app can do. Below API 28 it says `N/A` rather than pretending to pass. |

## After a run

The owner's observation belongs in `docs/qa/e2ee-owner-handoff.md` as an AUDIT row, with the
artifact's `versionCode`/`versionName` and the APK's SHA-256 — matching version metadata is recorded
as *matching metadata*, not as byte identity with the file on the device (see AUDIT-048).

Bump `versionCode`/`versionName` in `app/build.gradle.kts` with every change, so two installs of
the spike are distinguishable in package metadata: `1.3-spike` / versionCode 4 is the StrongBox
probe.
