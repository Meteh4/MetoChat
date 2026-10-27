# E2EE security review — remediation status

Companion to [`2026-10-26-e2ee-security-review.md`](2026-10-26-e2ee-security-review.md). The review
listed nineteen findings (F-1 … F-19) and a definition of done for two sign-off roles. This records,
per finding, what changed, where, and — deliberately — **what is not verified yet**, because the
review environment and this one have neither Gradle nor a device.

Read the two claims separately:

- **Code facts below are from the tree**, each one tied to a file.
- **Nothing here is "tested" in the sense of a run.** No Gradle build, no device, no live Supabase
  project was available. What the test files say is what the tests *assert*, not what a green build
  said.

---

## 1. The findings

| # | Sev | Status | What changed |
|---|---|---|---|
| F-1 | S1 | **Fixed (code), needs a device check** | Identity key and decrypted media are out of platform backups: Android `res/xml/data_extraction_rules.xml` + `backup_rules.xml` exclude `database`, `file`, `external` from cloud backup **and** device transfer (wired through `AndroidManifest.xml`); iOS `excludeAppDataFromBackup()` sets `NSURLIsExcludedFromBackupKey` on the databases and files directories before Koin is built (`shared/src/iosMain/.../IosKoinInitializer.kt`). |
| F-2 | S1 | **Fixed (code + data repair)** | `delete_message_for_everyone` now also nulls `ciphertext`, `nonce`, `sender_key_id`; existing tombstones are backfilled; `e2ee_content_exclusivity` re-issued with the deleted case. `supabase/migrations/20261117120000_e2ee_delete_and_kind.sql`. |
| F-3 | S1 | **Fixed (code)** | `E2eeKeyManager.refreshPeerKey` compares the pin with the directory (throttled 30 s per chat), keeps a different key as `e2ee_peer_key_changed:<conv>`, and only `acceptPeerKeyChange` re-pins. Surfaced by `ConversationSecurityUseCase.stateOf` → `ChatSecurityUi.changedSafetyNumber` → `PeerKeyChangedDialog`; accepting invalidates the opened-message cache and re-renders. |
| F-4 | S1 | **Fixed (docs)** | ADR §2.1 rewritten: the table of what the construction does and does not give, the "identity key is the master secret of that side's history" statement, the rejected ratchet alternative, and the consequences for future wording. `CryptoPlatform`'s class docs say the same. No UI copy claims forward secrecy. |
| F-5 | S2 | **Fixed (code)** | `export-user-data` selects and exports `ciphertext`, `nonce`, `sender_key_id`, `is_encrypted`; new `e2ee.json` carries the caller's `device_keys` and `key_backups` rows; the manifest counts both. ADR §2.9 matches. |
| F-6 | S2 | **Fixed (code + test)** | `EncryptedFiles.open(..., expectedPlaintextBytes)` refuses a stream that opens to a different size; the declared plaintext size travels inside the sealed content (`MediaSource.Remote.sizeBytes`, written by `withSealedFiles`) and is plumbed through `PersistentMediaFileRepository`, `SupabaseMediaRepository`, `DownloadMediaUseCase`. Test: `PersistentMediaFileRepositoryTest.aSealedFileTruncatedOnAChunkBoundaryIsRefused`. |
| F-7 | S2 | **Fixed (code)** | `MessageLimits.MAX_SEALED_FILE_BYTES` (50 MiB) checked **before** sealing and uploading, so an oversize file fails as `FileTooLarge` on the device instead of at Storage. |
| F-8 | S2 | **Fixed (code)** | `RealtimeInAppNotificationCenter` opens the newest message through `SealedPreviewOpener` (off the main thread, bounded cache), so the banner and the desktop notification say what the chat list says. |
| F-9 | S3 | **Fixed (code)** | Backup password floor raised to 12 (`KeyBackupSheet`, `BackupKeysUseCase`), with the offline-guessing model stated on the sheet; the security section now reports whether a backup exists (`KeyBackupStatusUseCase` → `BackupState`, re-checked after save/restore/delete) instead of only offering to make one. |
| F-10 | S3 | **Fixed (code)** | `AttachChoices`/`ChatComposer` take `canPoll`; the chat passes `!state.isEncrypted`, so the poll option is gone in an encrypted chat. |
| F-11 | S3 | **Fixed (code)** | `send_encrypted_message` rejects `kind in ('system', 'poll')` and bounds the payload, so a modified client cannot store a row no client can render. |
| F-12 | S3 | **Fixed (code)** | `PlaintextNotice` above the composer of a direct chat with no pinned key: "Not end-to-end encrypted — the server can read this chat". |
| F-13 | S4 | **Fixed (code)** | `delete_my_key_backup` is wired: `DeleteKeyBackupUseCase`, a delete row in the security section (only when a backup exists), and `DeleteKeyBackupDialog` (destructive confirm, consequence copy). |
| F-14 | S4 | **Fixed, differently than proposed** | The message binding lives **inside the authenticated plaintext** rather than in the header AAD: the envelope carries the conversation id and client id, and `SealedContent.open` refuses a payload that names a different message. Same guarantee, no wire-format change to the header. Residual (recorded in ADR §2.3.1): version-1 payloads cannot be checked, and a server that controls delivery can still withhold or reorder rows. |
| F-15 | S4 | **Fixed** | Same binding — a message of mine moved into another conversation no longer opens there, and the preview (which knows no client id) checks the conversation only. |
| F-16 | S3 | **Fixed (docs)** | ADR §2.7 is now a table: which rows are plaintext on the device (drafts, the outbox payload until commit, downloaded media, the identity key), why, and what protects them. |
| F-17 | S2 | **Fixed (code)** | `E2eeKeyManagerTest` (pin once, refusal with history, group, designation, candidate key, accept, offline directory, second account gets its own identity), the truncation test, and the envelope-binding tests. |
| F-18 | S4 | **Fixed (docs)** | The group-session migration header states it is inert and what that forbids until groups land; ADR §4 says the same. |
| F-19 | S4 | **Fixed (code)** | The verification dialog draws the number as a QR (`MetoQrCode`, moved to `core:ui` so the invite screen draws the same component) and offers to **scan** the peer's code where the platform has a camera sheet; the scanned text goes through the same whole-number comparison. The number block keeps its grouped `contentDescription`. |

---

## 2. What is still open before sign-off

Ordered by who can close it.

**On a device (security-appsec):**

1. **F-3 end to end**: reinstall the peer, open the chat, see "Safety number changed", accept, and
   watch the previously unreadable rows open. This is the one finding whose *value* is entirely in
   the interaction; the code paths are covered by unit tests, the behaviour is not.
2. **F-1 on both platforms**: make an Android backup (`bmgr`/device transfer) and an iCloud backup
   and confirm neither carries the app's database or files; confirm the app still works after a
   restore.
3. **F-8**: a sealed message arriving while the app is on another screen shows its text in the
   banner, not "Encrypted message".

**On the live project (security-appsec):**

4. Apply `20261117120000_e2ee_delete_and_kind.sql` and re-run the RPC checks (function ownership,
   `security definer`, `search_path = ''`, `anon` revoked) — the file, the constraint and the
   backfill are only code until they are applied.
5. Verify F-5 on a real export: `messages.json` has ciphertext for a sealed conversation and
   `e2ee.json` is present in the zip.

**In CI (Compose / Kotlin):**

6. A build — nothing in this branch has been compiled here.
7. `tools/design-system-reuse-check.py` passes (run in this environment: no new Material widget,
   30 files of known debt unchanged).

**Deliberately not done, recorded instead:**

- A **ratchet** (post-compromise healing) — ADR §2.1 explains why the replayable-history
  requirement wins, and what it costs.
- **Independent per-device keys/fan-out** — linked devices instead share the account identity via
  the password-sealed key backup, so all of them can read the same history without message fan-out.
  The trade-off is full-history trust in every linked device (ADR §2.2, §4).
- Sealed-media **range requests** and **local search** in an encrypted chat: ADR §4.
- **Group E2EE**: out of scope for this slice; the schema stays inert.

---

## 3. The one-line summary for the sign-off

The confidentiality, authenticity and anti-substitution properties are unchanged and now
**documented honestly**; the three ways a user could have lost the promise silently — a restored
backup carrying the key, a deleted message keeping its ciphertext, a peer reinstall killing the
chat — are closed in code; and the two paths that could still be used to lie to the reader (a
replayed envelope, a moved message) are refused by binding each payload to its message. What
remains is verification on a device and on the live project, which no code change can substitute
for.
