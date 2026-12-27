# P01-009 — Every secret this device holds, and the decision for each

> **Superseded in part (ADR 0087, 2026-12-27).** Rows 1–7 (device identity keys, trusted-device records, group sender keys, key pins, sealed drafts/outbox) describe classes that no longer exist — there are no E2EE keys or vault on the device. What remains current: session tokens and push-target handling (rows 13–15 in part), the media/scratch-cache hygiene rows (8–12), and the principle that anything not on the list is unexamined. The inventory below is the 2026-11-12 record; read the row decisions for removed classes as historical.


**Source inspection, 2026-11-12, at `0b5e65e`.** This is an inventory of what the repository *does*, not a claim about what a running device holds; where a class could not be
measured from source, it says so instead of guessing. The decisions are the ones P01 executes; two of them are product policy and are marked so the owner can reverse them
without rewriting the inventory.

## Why this box exists

ADR 0066 replaces a plaintext secret interface with a vault. A vault is only as good as the list of things it is supposed to hold: anything left off the list keeps living in the
`metadata` table, in Room, or on the file system, and no later box will come looking for it. So the list comes first, with a decision per class.

## The inventory

| # | class | where it lives today (evidence) | protection today | decision | owner box |
|---|---|---|---|---|---|
| 1 | **Device identity** — private identity key + prekeys | Room `metadata`, `crypto:e2ee_identity` JSON via `MetadataCryptoKeyStore` (`core/data/.../e2ee/MetadataCryptoKeyStore.kt`, written by `CryptoPlatform` at `CryptoPlatform.kt:125-128`) | **none**: plaintext JSON in an unencrypted database, app sandbox only | **protect** | P01-012 |
| 2 | **Trusted-device records** (`crypto:e2ee_trusted_devices`) | same table, same store (`CryptoPlatform.kt:140,342`) | none; the values are public keys + fingerprints, not secrets | **retain**, not a secret — but keep it inside the same protected record, because a tampered trust list is an attack even with public values | P01-012 |
| 3 | **Group sender-key material** — per group, epoch, sender, identity | Room `metadata` through `CryptoKeyStore` (`e2ee/PersistentGroupKeySessionStore.kt:24-32`) | none: unpadded base64 in a plaintext row | **protect**; **delete** per epoch is a separate, already-decided matter (ADR 0078), not this box | P01-014 |
| 4 | **Group member key pins** | Room `metadata` (`e2ee/PersistentGroupMemberKeyPins.kt:15-20`) | none; values are public keys | **retain** — a pin is public by definition; what matters is that a substitution fails, which the pin already does. Protecting it buys integrity, not secrecy | P01-014 |
| 5 | **Peer key pins, designated peer, changed-key rows** | Room `metadata` under `E2eeKeyManager` prefixes `peer_key:`, `peer_account:`, `designated:`, `changed:` (`E2eeKeyManager.kt:178-385`) | none; public keys and user ids | **retain**, and **minimize**: they are already the minimum that makes a key-substitution detectable | P01-010 |
| 6 | **Drafts** — text and reply context | Room `composer_drafts` (`ComposerDraftEntity.kt:27-34`: `text`, `reply_json`) | **sealed 2026-11-12 (P01-015)**: the `text` column holds `sealed1:` bytes bound to owner + conversation; a pre-change row is read as it is. Was: plaintext columns, and the row survives until the user sends or clears | **protect** (P01-015) and **minimize** (a draft is deleted on send; measured: the repository clears it there) | P01-015 |
| 7 | **Outbox payloads** — the exact bytes of an unsent message | Room `outbox` `content_json` (`OutboxEntity.kt:24-36`) | **sealed 2026-11-12 (P01-016)**: `content_json` holds the sealed payload (content, delivery and error together, bound to owner + client id), `delivery_json` is empty for sealed rows; a pre-change row is read from its columns. Was: plaintext JSON; this is the row that has to survive a restart, so it is also the row that is most often on disk when the app is closed | **protect** before it becomes durable (P01-016); **delete** on successful send or discard | P01-016 |
| 8 | **Outbox media files** — the photos/documents of an unsent message | files under `filesDir/outbox/<clientId>` (`LocalFileStore.outboxDirectory`, written at `OfflineFirstMessageRepository.kt:1497`) | **none measured**: files sit in app-private storage in plaintext until the message is prepared; sealing happens for the upload, not for the waiting copy | **protect**: an unsent photo is the same plaintext as a sent one — **addressed 2026-11-12** by `ScratchFiles`: an owner-bound work directory, a deletion trigger per outcome, and a seven-day sweep of what no delivery claims (AUDIT-207). **Not claimed:** whether an iOS build writes the same plaintext could not be measured here | P01-020/021/022 |
| 9 | **Decrypted media cache** — what an image loader needed | `cacheDir/downloads` (`SupabaseMediaRepository.downloadToCache`) | **none**, by nature: it holds plaintext of sealed objects | **delete**: by sign-out and "free the space" (done, P06-017) and by **age** (7 days, done, P06-017); per-conversation eviction is not implemented and is named in that box | P06-017 |
| 10 | **Media kept on purpose** | `filesDir/media` | **none**: the user asked for these to be openable offline | **retain** while the owner exists; **delete** on sign-out or account switch (done, P06-017). This is a product decision, not an oversight: they are the files the app *promises* to keep | P06-017 |
| 11 | **DSAR export cache** | `cacheDir/exports` | none; a zip of the user's own data | **delete**: session-scoped by ADR 0037 and removed by the erase paths | P06-017 |
| 12 | **Voice recordings not yet sent** | `cacheDir/recordings` | none | **minimize**: deleted once the message is sent; a recording that is never sent is a cache entry, not a record | P01-020 |
| 13 | **Widget snapshots** | Android: `AndroidWidgetSnapshotProtection` — AES-GCM under an `AndroidKeyStore` key (`core/data/src/androidMain/.../widget/AndroidWidgetSnapshotProtection.kt:30-75`) | **encrypted today**, and this is the pattern P01-003 follows | **retain the mechanism**; the key belongs to the platform root this inventory is moving everything else behind | — (already protected) |
| 14 | **Notification snapshots (iOS)** | Keychain access group shared with the notification service extension (`iosApp/NotificationShared/NotificationSnapshotStore.swift`) | **not measured here**: the file shows the Keychain *group*, not the item's protection class; reading it is not the same as reading its accessibility attribute | **protect**, and verify: a snapshot that outlives the notification is a copy of a message on the lock screen's storage | P01-004 |
| 15 | **Installation id, push targets** | preferences `device_installation_id`, `firebase_installation_id` (`user/DeviceIdentity.kt`, `notification/AndroidPushTargets.kt`) | none needed | **retain**: not secrets, and P01-005 needs the first one as half of a namespace | P01-005 |

**Tally of decisions:** protect **7** (1, 3, 6, 7, 8, 14, and 2's integrity half), minimize **3** (5, 6, 12), retain **4** (4, 10, 13, 15), delete **4** (3 per epoch, 7 on send, 11, and the cache/music rows handled by P06-017).

## What this inventory deliberately does not say

- **Nothing here is protected yet except the widget snapshots.** The vault exists as interfaces (P01-002…P01-008) and one Android provider (P01-003, compiled, never run on hardware). Every row above marked "protect" is a plan, not a state.
- **Two rows are unmeasured**, and they are named rather than filled in: notification snapshot protection on iOS (#14), and whether an unsent photo waits in plaintext on iOS (#8). Both are marked and both have a decision, because a decision can be made while a measurement is outstanding — a claim cannot.
- **Row 8 opened its own box.** It was not on the roadmap before this inventory: the P01 list had "scratch files" in P01-020's title but nothing that named the outbox *media* explicitly, and it is the one place where a plaintext file is created on purpose and then waits for a network.

## Order this implies

1. **P01-012/013/014/015/016** — move rows 1–7 behind the vault, one class at a time, each with its own migration and its own proof.
2. **P01-020** — scratch-file rules, which rows 8, 11 and 12 are waiting on.
3. **P01-019** — only after the above: removing the plaintext writes without a destination would leave rows 1 and 3 with nowhere to go.
