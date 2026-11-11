# P01-023 — What the platform may copy off this device

**Source inspection, 2026-11-12, at `0317a8e`.** The point of this box is not "backups are bad". It is that a backup is a **second copy of the secrets** in a place
this app does not control, and the vault (ADR 0066) is only meaningful if the platform cannot copy around it. What follows is what each platform does **today**,
measured, and what is still missing.

## Android — measured, and already correct

`androidApp/src/main/AndroidManifest.xml:54-56` ships `allowBackup="true"` with both rule files, and both exclude everything the app owns:

| rule file | read by | excludes |
|---|---|---|
| `res/xml/backup_rules.xml` | Auto Backup on Android 11 and older | `database`, `file`, `external` |
| `res/xml/data_extraction_rules.xml` | Android 12+, **both** `cloud-backup` and `device-transfer` | `database`, `file`, `external` in both sections |

That covers the classes P01-009 lists: the `metadata` rows that hold the identity key and the group sender-key material (`database`), the decrypted media cache,
kept media and the outbox (`file`). Android's Keystore is never part of a backup in any case, so the wrapping key (P01-003) cannot leave this way either — which is
also why **restoring a backup could never open a vault sealed on the old device**, and why excluding it is not a loss.

**Consequence worth stating plainly:** with `database` and `file` excluded, an Android restore brings back **settings only**. History returns from the server as
ciphertext, and readability returns through the password-sealed key backup — the one path that is allowed to, because the user chose it and supplied the password.

## iOS — measured, and implemented (corrected 2026-11-12)

The earlier reading of this box (**at `0317a8e`**) said `grep -rn "isExcludedFromBackup" iosApp` returned nothing and called the iOS half an active gap. **That
reading is stale and is corrected here:** the protection exists in Kotlin, not Swift, so a grep of `iosApp` could never have found it.

`core/data/src/iosMain/.../media/IosBackupExclusions.kt` — `excludeAppDataFromBackup()` sets `NSURLIsExcludedFromBackupKey` on two paths:

| path | what it holds |
|---|---|
| `FileKit.databasesDir` | the Room database, including the `crypto:` identity key and the group sender-key rows |
| `FileKit.filesDir` | the decrypted copies of sealed media, the outbox and the sticker library |

It is called from `shared/src/iosMain/.../di/IosKoinInitializer.kt`, **before** `initKoin` and therefore before anything opens the database — the order matters,
because a path excluded after the first write is excluded a moment too late in exactly the case that matters (an interrupted first launch).

What is protected by something other than those two paths:

- `Library/Caches` is excluded by the system, which covers the download cache and the scratch areas written there;
- the wrapping key (P01-004) is a Keychain item with `ThisDeviceOnly` accessibility, which the platform keeps out of both iCloud and local backups;
- the App Group container (widget snapshot) holds sealed bytes and public profile pictures, and its sealing key is `ThisDeviceOnly` as well, so a restored copy is
  inert — it is not marked excluded, and that is a deliberate "costs nothing to leave, buys nothing to add" judgement rather than an oversight.

**What was measured, and what was not.** Source and call order are read; the compile is covered by `scripts/selftest`'s `:core:data:compileKotlinIosSimulatorArm64`
step on a macOS host. **No device restore has been performed** — that is the owner-side behaviour P01-047/P01-048 cover, and this box (whose acceptance is the
documented per-platform policy) does not claim it.

## What this policy does not claim

- **It does not control the recipient's device.** Once a message is delivered, what the other side backs up is the other side's policy. Nothing here reduces that.
- **It does not make the server's ciphertext safe** — that is a different boundary (ADR 0066 §2) and this box says nothing about it.
- **It does not claim media is erased or forward-secret.** Excluding a directory from backup decides where a copy may travel; it does not shorten a copy's life on
  the device that made it.
