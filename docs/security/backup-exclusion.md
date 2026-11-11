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

## iOS — **not measured, and the gap is active**

`grep -rn "isExcludedFromBackup" iosApp` returns **nothing**. So:

- `Library/Caches` is excluded by the system, which covers the decrypted media cache (`Caches/downloads`) and scratch areas by construction;
- `Documents` and `Application Support` are **backed up to iCloud**, and that is where kept media and the outbox copy live;
- Keychain items are copied only inside an **encrypted** local backup — iCloud backup does not carry them.

So the iOS state is not "unprotected", it is "protected by accident of which directory was chosen", and nothing in the code says which directories must stay out. The
fix is one helper that sets `URLResourceValues.isExcludedFromBackup` on the two directories that hold plaintext media, called where those directories are created —
and it is not written, because it cannot be compiled or run from here. **P01-023 stays open until it is.**

## What this policy does not claim

- **It does not control the recipient's device.** Once a message is delivered, what the other side backs up is the other side's policy. Nothing here reduces that.
- **It does not make the server's ciphertext safe** — that is a different boundary (ADR 0066 §2) and this box says nothing about it.
- **It does not claim media is erased or forward-secret.** Excluding a directory from backup decides where a copy may travel; it does not shorten a copy's life on
  the device that made it.
