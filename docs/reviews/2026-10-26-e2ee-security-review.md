# Security & Architecture Review — End-to-End Encryption (E2EE)

> **2026-11-05 policy update:** The verify-before-send follow-up described below is historical.
> Direct chats now permit an encrypted first send to a pinned but unverified key, with optional
> comparison; changes and reported mismatches still block sending. This adds a first-contact
> substitution risk. See [ADR 0048](../adr/0048-e2ee-messaging.md) for the current policy.
>
> **2026-10-31 correction:** This is a historical review snapshot, not a current security sign-off.
> The table below incorrectly says that TOFU prevents a server from substituting a key. It does
> **not** prevent substitution on first contact; confidentiality and account identity there depend
> on independently comparing the safety number. The table also treats the ephemeral recipient
> payload as though it protects the *whole message* after sender-key theft; the stored self-copy
> does not have that property. The row's `sender_id` is likewise not authenticated by the header.
> Follow-up implementation on `arena/d7b6ed64-metochat` adopts **verify before send** for direct
> E2EE, checks the locally resolved sender role on receipt and protects a durably attempted outbox
> id against recipient/identity retargeting. These changes do not retroactively validate this
> review or the historical table below. Kotlin/device suites and independent AppSec/cryptography
> sign-off are still required. See [ADR 0048 §2.1–2.3, §4](../adr/0048-e2ee-messaging.md) for
> the corrected threat model and remaining release conditions.

> **Follow-up:** the remediation of every finding below is tracked in
> [`2026-10-26-e2ee-remediation.md`](2026-10-26-e2ee-remediation.md) — what changed per finding, and
> what still needs a device or a live project to close.

- **Date:** 2026-10-26
- **Branch:** `arena/e76271f9-metochat` (HEAD `bd8aabf`, from `main` @ `4e5be7e`)
- **Artifact under review:** ADR 0048 (`docs/adr/0048-e2ee-messaging.md`), `core:crypto`,
  the E2EE paths of `core:data` / `core:domain`, `feature:chat:impl`, the five `e2ee_*`
  migrations, `send-push` v13 and `export-user-data`.
- **Reviewers (roles):** `security-architect`, `security-appsec-engineer`, plus the standing
  UI / UX / Compose / Kotlin roles for their sections.
- **Scope boundary:** message **content**. Metadata (who, when, membership, unread, push
  triggers) stays server-visible by design and is not reported as a gap.
- **Explicitly out of scope:** CI/CD. Nothing here proposes a pipeline step; where a check is
  named it is a command a reviewer runs by hand.
- **Verdict:** **CONDITIONAL — not signable as it stands.** The design is sound and the crypto
  is the right shape for this app; three findings (F-1, F-2, F-3) break promises the product
  already makes to the user, and four documents statements in the ADR are not true of the code
  (F-4, F-5, F-16). Fix those seven and this ships.

> **Method.** Every claim below was read out of the tree, not assumed: the Kotlin sources, the
> SQL migrations, the edge functions and the Android manifest. **Nothing was compiled or run**
> in the review environment (no Gradle/Maven access), and no device test was performed — the
> build in Android Studio remains the gate for compilation. Findings marked *(needs device)*
> can only be closed with a run, everything else is a code fact.

---

## 1. What the design actually guarantees

Worth stating precisely, because three later findings are about the gap between this table and
what the ADR, the UI copy and the user's mental model say.

| Property | Delivered? | Notes |
|---|---|---|
| Nobody but the endpoints can read message content (text, caption, location, sticker, files) | **Yes** | AES-256-GCM under HKDF-ECDH; the server holds ciphertext and file keys never leave the sealed envelope. |
| A server cannot substitute a key and have it accepted | **Yes** | TOFU pin per conversation + `KeyUntrusted`; header is AEAD associated data. |
| A row's claimed sender cannot be forged | **Yes** | The sender key is inside the authenticated header, `sender_key_id` is cross-checked against it (`CryptoPlatform.kt:239`). |
| Tampering with a file, or reordering/duplicating its chunks, is detected | **Yes** | Per-chunk index in nonce *and* AAD (`CryptoPlatform.kt:468`). |
| **Truncating a file's tail is detected** | **No** → F-6 | Missing plaintext-size check. |
| A past **received** message stays unreadable if my identity key leaks | **No** | `ikm = ECDH(my priv, sender pub) ‖ ECDH(my priv, eph pub)` — both terms recomputable from the recipient's static private key alone (`CryptoPlatform.kt:250`). |
| A past **sent** message stays unreadable if my identity key leaks | **No** | The self-copy is `HKDF(ECDH(my priv, my pub))` — derivable from the identity key (`CryptoPlatform.kt:442`). |
| The identity private key never leaves the device | **No** → F-1 | It is in the Room `metadata` table and the DB is included in platform backups today. |
| "Delete for everyone" removes the content from the server | **For plaintext only** → F-2 | The sealed columns survive the delete. |
| The conversation survives the peer reinstalling or restoring a different key | **No** → F-3 | The pin is written once and never re-read from the directory. |

**The honest one-line statement of the protocol:** *content is confidential to the two devices
and authenticated; the identity key is the master secret for the whole history on that side —
whoever holds it can read everything that side ever sent or received, in that conversation.*
That is the unavoidable consequence of choosing stateless decryption so history stays readable
after a restart (ADR §2.1). It is a defensible choice. It must not be described as forward
secrecy.

---

## 2. Findings

Severity: **S1** blocks sign-off · **S2** must be fixed before merge · **S3** should be fixed
in this work · **S4** follow-up / accepted risk to be documented.

### F-1 — S1 — The E2EE key and decrypted media are copied off the device by platform backup

**Evidence.** `androidApp/src/main/AndroidManifest.xml:47` — `android:allowBackup="true"`, and
the manifest declares neither `android:fullBackupContent` nor
`android:dataExtractionRules`. The identity key is stored in the local `metadata` table
(`MetadataCryptoKeyStore`, ADR §2.5), i.e. in `databases/`, and decrypted media are written to
`filesDir/MEDIA` (`FileKitLocalFileStore.kt:77`). Android Auto Backup (and Android 12+
device-to-device transfer, which is *not* governed by `allowBackup`) covers `databases/` and
`files/` by default; only `cacheDir` and `noBackupFilesDir` are excluded.

**Why it matters.** This is the single largest contradiction in the feature. ADR §2.2 and the
`CryptoPlatform` KDoc say the private half "never leaves the device except inside the
password-sealed `key_backups` row"; the product teaches that the backup password is the only
way to keep history. In reality a user's history — and the key that opens all of it, including
from a fresh install — lands in a Google account backup that the user never consented to in
those terms, and the "losing the password loses the history" promise is false on Android. The
same class of exposure exists on iOS (app-container data is in iCloud/iTunes backups unless
explicitly excluded) and must be checked there too; desktop has no OS backup, so it inherits
only the at-rest exposure.

**Fix.**
1. Android: either `android:allowBackup="false"` (defensible — this app has its own backup
   model) or `dataExtractionRules` + `fullBackupContent` excluding `database`, `files/media`,
   `files/sticker_library` and anything else holding plaintext, while allowing preferences.
2. iOS: set `NSURLIsExcludedFromBackupKey` on the database directory and the media directory
   (or move media to `Library/Caches`, which is already excluded by iCloud backup).
3. Better than either: move the identity key out of the DB into platform secure storage
   (Android Keystore-wrapped / iOS Keychain `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`).
   `CryptoKeyStore` is already the boundary for this, so it is a new implementation, not a
   re-architecture — and it removes the key from every backup at once.
4. Whichever is chosen: say it in the ADR (§2.5) and in the backup sheet's copy, so the
   password promise is accurate.

**Done when:** a fresh Android backup→restore cannot produce a device that decrypts history
without the backup password, and the ADR matches what the manifest says.

---

### F-2 — S1 — "Delete for everyone" keeps the ciphertext, so the message is still there

**Evidence.** `supabase/migrations/20261106120000_link_previews.sql:784` is the live definition
of `delete_message_for_everyone`. It nulls `body`, `latitude`, `longitude`, `location_label`,
`link_preview`, `reply_to_id`, `edited_at` and sets `deleted_at` — and never touches
`ciphertext`, `nonce`, `sender_key_id`. `is_encrypted` stays `true`, so
`e2ee_content_exclusivity` (`20261111120000_e2ee_messaging.sql:86`) keeps requiring a non-null
ciphertext, and every subsequent `get_messages` / `get_message_changes` page for that row still
carries readable-by-the-peer content.

**Why it matters.** For a plaintext message, delete-for-everyone genuinely removes the content
from the server. For a sealed one it removes only the label: the peer's second device, a
reinstall, a future retry pass, or the sender's own restored installation can still open the
"deleted" message. The user pressed the button that promises the content is gone and it is not.
This is also a DSAR/retention statement problem: the retention job eventually removes the row,
but until then the content survives a deletion order.

**Fix.** In the same function: `set ciphertext = null, nonce = null, sender_key_id = null` when
the row is sealed (keeping `is_encrypted = true` is fine for the tombstone, but then the
constraint must allow null sealed columns when `deleted_at is not null`). Tombstones are drawn
from `deleted_at`, so nothing in the UI changes. Add a live assertion in the style this project
already uses (`do $$ … raise exception … $$`) and a repository test that a deleted sealed row
carries no ciphertext.

---

### F-3 — S1 — A peer reinstall or key restore permanently bricks the conversation

**Evidence.** `E2eeKeyManager.kt:121` — `activate()` returns early whenever
`e2ee_peer_key:<conversationId>` exists. `fetchDeviceKey()` is called from exactly one place
(`E2eeKeyManager.kt:137`), inside that same early-returned path. Nothing else ever re-reads the
directory: no "peer key changed" state exists in `ChatSecurityUi`, no re-pin action in
`ChatContract`, no test. `ConversationSecurityUseCase.fingerprintOf` derives the safety number
from **the pinned key**, so the number can never change either.

**Why it matters.** Three consequences, all permanent:
- **Incoming:** the peer's new messages fail the pin (`KeyUntrusted`) forever. Every bubble
  reads "Encrypted message", with no path to acceptance.
- **Outgoing:** the app keeps sealing for the retired key, so the peer cannot read anything new
  either. The conversation is dead in both directions.
- **Safety number:** the chat keeps showing the number of a key that is no longer in use, so
  "Verify" verifies a dead key. ADR §2.2 explicitly promises the opposite — *"when either
  device gets a new identity … the number changes and the chat reads unverified again, which is
  exactly the moment to compare it again"*. That behaviour does not exist in the code.

This is not an edge case: it is what happens after every reinstall, every restore from a
different backup, and every account switch on the peer's side. It is the most likely real-world
failure of the whole feature.

**Fix.**
1. Query the directory when a row is refused with `KeyUntrusted` (and once when an E2EE chat
   opens, cheaply, behind the existing retry/online gate). If the published key differs from
   the pin, do **not** silently re-pin when the current key was user-verified; surface a
   `ChatSecurityUi.peerKeyChanged` state instead.
2. Add the UI for it — a `MetoAlertDialog` in the app's language ("Safety number changed — the
   other person reinstalled MetoChat. Compare the new number before you carry on.") with
   *Verify* / *Review*, per R-COMP-55. The new number must be computed from the **candidate**
   key, or the user compares the old one and learns nothing.
3. Only an explicit acceptance replaces the pin (and clears the old trusted fingerprint entry).
4. Keep a per-conversation history of the previous pin so a changed key can be *shown*, not just
   applied.

**Done when:** device A reinstall → peer B can still talk to A after accepting the change, and
B's screen clearly says the number changed before anything is trusted.

---

### F-4 — S1 — The ADR's forward-secrecy claim is false, and the UI inherits it

**Evidence.** ADR §2.1: *"the property that matters most — a past ciphertext stays unreadable
even if the identity key leaks later — is delivered by the per-message ephemeral key"*. Both
DH terms of a received message use the recipient's static private key
(`CryptoPlatform.kt:250-253`), and the sender's own copy is derived from its identity key pair
alone (`CryptoPlatform.kt:442`). See the table in §1 above.

**Why it matters.** Two of the review roles (security-architect, security-appsec-engineer) sign
off against this sentence; the UI copy about what a lock means is downstream of it; and a
future engineer may make a leak-recovery decision (keep the device, rotate nothing) believing
history stays safe. The ephemeral key does provide something real — a *forward* message sealed
to a peer cannot be read by an attacker who only later steals the *sender's* key — but it
provides nothing against compromise of the endpoint key itself.

**Fix (documentation, not protocol).** Rewrite ADR §2.1's "Why not a chain ratchet" paragraph
and add a "what a key compromise means" table identical to §1 of this review. State plainly:
*the identity key is the master secret for that side's whole history; per-message ephemerals
give forward secrecy only against the sender's key for messages already sealed, not against the
endpoint's own key.* Then decide, and record, whether that is acceptable (it is, given the
history-replay constraint) and what the mitigation is (F-1's keystore placement + a shorter
key lifetime on restore).

---

### F-5 — S2 — The DSAR export contains no ciphertext at all

**Evidence.** ADR §2.9: *"Exported data contains ciphertext only; plaintext is not exportable
from the server."* `supabase/functions/export-user-data/index.ts:887` selects
`id,conversation_id,sender_id,kind,body,latitude,longitude,location_label,link_preview,reply_to_id,created_at,edited_at,deleted_at`
— no `ciphertext`, `nonce`, `sender_key_id`, `is_encrypted`. The export also fetches the sealed
**files** (`chatMediaPaths`, line 602), so a sealed conversation exports attachments nobody can
open and messages with no content at all.

**Why it matters.** GDPR portability argument aside, the export is self-inconsistent: the
user's own data comes back empty for exactly the conversations the feature is about, while the
matching opaque blobs are included. It also looks like a mistake the next person will "fix" by
exporting plaintext.

**Fix.** Add the four sealed columns to the message projection, include the caller's own
`device_keys` rows, and either include the password-sealed `key_backups` blob (it is the user's
data and the server cannot read it) or explicitly document why not. Update ADR §2.9 to describe
what the export actually contains.

---

### F-6 — S2 — A sealed file truncated on a chunk boundary opens as a shorter file

**Evidence.** `EncryptedFiles.open` (`core/data/src/commonMain/.../media/EncryptedFiles.kt:62`)
walks fixed-size sealed chunks and treats "the stream ended" as the last chunk. Each chunk is
authenticated, but nothing binds the *number* of chunks. Truncating an object at a chunk
boundary therefore produces a valid, shorter plaintext. The class KDoc claims the opposite
("a truncated … file" cannot be opened).

**Why it matters.** The threat model includes a malicious or compromised server; silently
shortening a video, an audio note or a document is a real integrity break, and the only party
who can notice is the client. The sealed content already carries the plaintext size
(`Attachment.sizeBytes`, which `withSealedFiles` leaves untouched), so the check is available
locally and needs no protocol change.

**Fix.** Pass the expected plaintext size into `EncryptedFiles.open` (or compare at the caller:
`PersistentMediaFileRepository.download` / `SupabaseMediaRepository`), and fail the download
when `written != expected`. Note that `message_attachments.size_bytes` holds the **ciphertext**
size for sealed rows (`OfflineFirstMessageRepository.kt:864`), so the expected plaintext size
must come from the decrypted envelope. Add a test next to
`aReorderedOrTamperedFileChunkDoesNotOpen` that truncates at an exact multiple of
`chunkSizeBytes + 16`.

---

### F-7 — S2 — A file at the top of the allowed range cannot be uploaded once sealed

**Evidence.** `MessageLimits.MAX_FILE_BYTES = 50 MiB` (`MessageLimits.kt:19`) and the
`chat-media` bucket limit is `52428800` bytes (`20261009120000_media_messages.sql:160`).
Sealing adds one 16-byte tag per 4 MiB chunk (`CryptoPlatform.sealedFileSize`), so a 50 MiB
file becomes 52 428 800 + 208 bytes and Storage rejects it — after the whole file has been
sealed and started uploading.

**Why it matters.** A user with a large video gets a generic upload failure at the last moment
in exactly the chats where nothing can fall back to plaintext.

**Fix.** Cap the plaintext size for sealed files at `bucketLimit - 16 * ceil(size / chunk)`
(or simply raise the bucket limit by a small margin and state it), and check it *before*
sealing, with the existing `FileTooLarge`-style error surfaced in the composer.

---

### F-8 — S2 — Notifications of a sealed message lose the text the chat list now shows

**Evidence.** `RealtimeInAppNotificationCenter` feeds `InAppNotificationDecider` from
`ConversationRemoteDataSource`, and `ConversationMapper.kt:73` sets `text` to
`lastMessageBody.orEmpty()` — empty for a sealed row. `SealedPreviewOpener` is wired only into
the conversation repository, never into the notifier. So the chat list shows the decrypted line
(§2.10) while the in-app banner and the desktop OS notification show no text at all.

**Why it matters.** It is the same class of defect the user already rejected once for the chat
list ("the server cannot know it" is not an answer when the client can). On desktop there is no
OS push, so this is the *only* notification a user gets — and it says nothing.

**Fix.** Open the preview through `SealedPreviewOpener` before building the announcement (the
bounded per-account cache makes this cheap and it is already on the right dispatcher), honouring
`previewEnabled`. Fall back to the current behaviour when opening fails.

---

### F-9 — S3 — No "your key is not backed up" nudge, and an 8-character password protects it

**Evidence.** `KeyBackupSheet.kt:199` — `MIN_BACKUP_PASSWORD_LENGTH = 8`. Nothing in the profile
or the chat surfaces whether a backup exists; `key_backups` has no status read on the client
beyond "save" and "restore".

**Why it matters.** Two distinct problems. (a) A user who never opens the security section
loses every message on reinstall, and nothing in the product warned them — for a feature whose
central risk is data loss, silence is the wrong default. (b) The backup blob is stored
server-side; anyone with read access (compromise, insider, backup leak) can attack it offline
at ~600 000 PBKDF2-SHA256 rounds. That is the OWASP-recommended cost for this KDF, so the KDF
is right — but 8 characters of human entropy against an offline attacker is the weak part, and
the sheet does not say the blob can be attacked offline at all.

**Fix.** (a) A status row + one-time nudge ("Protect your message history" → the existing sheet)
that knows whether a backup exists and how old it is; hide the nudge once verified. (b) Raise
the minimum to 12–16 characters (or a passphrase strength check) and say on the sheet that the
backup is stored encrypted and that only the password protects it.

---

### F-10 — S3 — The poll option is still offered in a chat that cannot carry polls

**Evidence.** `AttachChoices.kt:135` always draws the poll choice; `isEncrypted` is not part of
the composer's inputs. The refusal happens only at commit time
(`OfflineFirstMessageRepository.kt:957`), i.e. after the user has typed the question and the
options.

**Why it matters.** `MessageError.EncryptionFailed` *does* show (the requirement is met
literally), but the user is walked into a dead end by the UI. The honest shape is the one link
previews and search already use: the affordance is absent, with a short explanation.

**Fix.** Pass `isEncrypted` into `ChatComposer`/`AttachChoices`, drop the poll choice (or draw it
disabled with a caption), and keep the commit-time refusal as the invariant, not the UX.

---

### F-11 — S3 — `send_encrypted_message` accepts `kind = 'poll'`

**Evidence.** `20261111120000_e2ee_messaging.sql:151` rejects `p_kind = 'system'` only; `poll`
is accepted, so a sealed row can claim a kind whose data model the envelope does not implement.

**Why it matters.** Low impact (the client refuses polls before sealing), but the invariant
"polls stay plaintext-only" should live where it cannot be bypassed by a modified client, and a
`poll`-kinded sealed row is a rendering hazard for every future client.

**Fix.** Refuse `p_kind = 'poll'` in the RPC with the existing `EE008`, and state the allowlist
in the function comment.

---

### F-12 — S3 — Nothing tells the user that a legacy chat is *not* encrypted

**Evidence.** `ChatTopBar.kt:376` draws the lock only when `isEncrypted`. Conversation list rows
carry no encryption state at all (`Lock` appears nowhere in the conversations feature). With
new chats E2EE and old ones plaintext, one list mixes both and looks identical.

**Why it matters.** A user who has learned what the lock means will assume the chat without a
lock is at least as protected as the others, or will not notice the difference at all. This is a
transparency requirement, not a preference: the product now makes a strong confidentiality
promise in *some* chats.

**Fix.** A quiet affordance in the chat (top bar or above the composer) for a direct chat with
no pinned key — "Not end-to-end encrypted" on tap/first message, in the app's own components —
and a matching hint in the list for a plaintext direct row. The ADR should record the decision
either way.

---

### F-13 — S4 — `deleteMyKeyBackup` exists in the data layer and is called by nothing

**Evidence.** `SupabaseKeyBackupRemoteDataSource.kt:39` declares `delete_my_key_backup`; no use
case, no repository method call, no UI. `PROJECT_RULES` §8 forbids unused API.

**Why it matters.** Either an unfinished capability (a user cannot revoke the server-side blob,
only the account deletion cascades it) or dead code. Both need an answer.

**Fix.** Wire a "Delete my key backup" action into the security section (with the consequence
copy: history is no longer recoverable), or delete the path from the data layer and the remote
data source.

---

### F-14 — S4 — No replay protection

**Evidence.** Decryption is stateless by design (`CryptoPlatform` class docs); nothing checks
that a ciphertext is new to this conversation, and the row's `client_id` is only unique per
`(sender_id, client_id)` at insert time.

**Why it matters.** A malicious server can re-deliver an old sealed row (or the same ciphertext
under a fresh `client_id` for a row it did not author — the sender-key check passes because the
key is genuinely the peer's) and the client will render it again as a new message. Content is
not leaked; the timeline can be falsified. Signal-class systems inherit the same limitation.

**Fix.** Accept and document it in the threat model, or bind `client_id` into the AAD and drop a
ciphertext already opened in that conversation from the bounded cache. Either way, say it in
ADR §2.

---

### F-15 — S4 — Own messages are opened through the self-copy without a conversation check

**Evidence.** `CryptoPlatform.decryptSession` takes the self-copy path whenever the header
sender key equals this device's public key (`CryptoPlatform.kt:230`), and skips the pin check
entirely in that branch.

**Why it matters.** A server can move one of the user's own sealed messages into a different
conversation and the client will display it there, looking like the user wrote it in that chat
(the message id is server-controlled, and the self-copy does not name the conversation). Low
severity, same family as F-14.

**Fix.** Bind the conversation id into the AAD of the sealed envelope (it is a small wire-format
change; do it with the vector file in `tools/e2ee-vectors`), or verify the row's conversation on
the self-copy path.

---

### F-16 — S3 — Two plaintext-at-rest paths are not in the ADR

**Evidence.** ADR §2.7 says *"Room stores ciphertext … Decrypted text is an in-memory cache"*.
True for stored messages. But (a) composer drafts are plaintext in Room (acknowledged in §2.7 as
"device-local plaintext") **and** the Room DB itself is unencrypted (no SQLCipher), and (b) the
outbox persists `DeliveryPlan.content` — the optimistic plaintext of an unsent message — in Room
until commit (`OfflineFirstMessageRepository` `persist`). Neither is a bug; both matter next to
F-1, because "at rest it is ciphertext" is what a reader will conclude.

**Fix.** Add a short "on-device at rest" subsection: what is plaintext (drafts, the outbox
payload until commit, decrypted media in `filesDir/MEDIA`), why, and what protects it (OS
sandbox + the F-1 decision). If the F-1 fix lands as Keystore-backed storage, say so here.

---

### F-17 — S2 — Test gaps around exactly the paths F-3/F-6 touch

**Evidence.** `core/crypto` has 19 well-aimed tests including a cross-implementation vector, and
`SealedPreviewOpener`, `SealedTimelineOpener`, `SealedAttachments`, `SealedContent` and
`VerifySafetyNumberUseCase` are all covered. **No test exists for `E2eeKeyManager`** (pinning,
designation, activation refusal on history, account switch), none for tail truncation, and none
for key rotation (there is nothing to test yet — see F-3).

**Fix.** Add: (a) a key-manager test with a fake key directory covering pin-once, refuse-with-
history, designate-then-pin-later, and account switch erasing the identity; (b) the truncation
test from F-6; (c) the rotation test that F-3's implementation makes possible.

---

### F-18 — S4 — A group-session schema ships while groups are not E2EE

**Evidence.** `supabase/migrations/20261112120000_e2ee_group_sessions.sql` exists and is applied;
no client code uses it. ADR §4 lists groups as an open item.

**Why it matters.** Dead schema in production is attack surface and future confusion (someone
will generate grants or policies on it). Not urgent, but it should be an explicit decision.

**Fix.** Either keep it and add a comment in the ADR and the migration header saying it is
inert until groups land, or drop the migration before the next production push.

---

### F-19 — S4 — Comparing a 32-hex-character number by hand is the weak link in verification

**Evidence.** `SafetyNumberVerificationDialog` (as of `bd8aabf`) asks the user to type 32 hex
characters. The field now accepts hex, drops separators, upper-cases and caps the length, so it
is usable — but it is a long, error-prone transcription of a value whose whole purpose is
avoiding transcription errors, and a screen reader will read it as one long token.

**Fix (optional, but the natural next step given the project already has a QR scanner, ADR
0025/0047):** scan the peer's number as a QR, keep typing as the fallback, and give the number
block a grouped `contentDescription` so TalkBack reads it in fours.

---

## 3. What is genuinely strong (recorded so it is not regressed)

- **No hand-rolled primitives.** Every operation goes through `cryptography-kotlin`'s platform
  providers; the module's own code is the key schedule and framing only.
- **The header is AAD**, the `sender_key_id` is cross-checked against the header, and the pin is
  enforced at decryption rather than at display — three separate places where a naive
  implementation leaks or lies.
- **Retries reuse the cached ciphertext** per `client_id`, so an idempotent resend cannot produce
  two different plaintexts for one row.
- **Per-chunk index in both nonce and AAD** — the right construction; only the tail count is
  missing (F-6).
- **RPC hardening** is uniform: `security definer` + `set search_path = ''`, explicit
  participation checks, payload bounds, `anon` revoked, `security_invoker` views.
- **`tools/e2ee-vectors/reference.py`** — a second implementation sealing a fixed test vector is
  exactly the right way to keep a self-consistent crypto test from lying.
- **The sealed-preview design** (§2.10) answers the hard part of the UX honestly: the ciphertext
  is fetched by the addressee and opened on the device, so the list says what the message says
  while the server still cannot.

---

## 4. Definition of Done for the security sign-off

`security-architect`:
- [ ] F-4's corrected threat model is in ADR §2 (what a key compromise means, in one table).
- [ ] F-14 and F-15 are either fixed (conversation id in the AAD) or recorded as accepted risks
      with the reason.
- [ ] F-1's decision (manifest exclusion vs. platform keystore) is recorded, and the ADR no
      longer claims the private key never leaves the device while a backup can carry it.
- [ ] F-2's delete semantics are consistent for plaintext and sealed rows.

`security-appsec-engineer`:
- [ ] F-1 closed on Android and verified on iOS; decrypted media and the DB are out of platform
      backups, or the key is in platform secure storage.
- [ ] F-5 closed: the export contains the caller's own ciphertext, and §2.9 matches the code.
- [ ] F-6 and F-7 closed with tests; F-11 enforced server-side.
- [ ] F-3 implemented and demonstrated on device: reinstall the peer, accept the new number,
      conversation works again.
- [ ] F-9: backup password floor raised and the offline-attack model stated on the sheet.
- [ ] Live-project checks re-run after the SQL changes (functions `security definer`, `anon`
      revoked, constraints as intended).

UI / UX:
- [ ] F-3's "safety number changed" dialog shipped as `MetoAlertDialog` (R-COMP-55), copy
      reviewed.
- [ ] F-8: notification text matches the list; F-10: the poll affordance is gone in an E2EE
      chat; F-12: a plaintext direct chat says so.
- [ ] F-9's nudge and status row; F-19's accessibility of the number block.

Compose / Kotlin:
- [ ] F-8 does not decrypt on the main thread (it reuses `SealedPreviewOpener`).
- [ ] F-17's tests land with their fixes, not after.

---

## 5. Prioritised backlog

| # | Item | Sev | Size | Blocks sign-off |
|---|---|---|---|---|
| F-1 | Platform backup / keystore placement of the identity + media | S1 | M | yes |
| F-2 | Delete-for-everyone nulls the sealed columns | S1 | S | yes |
| F-3 | Peer key rotation: detect, show, accept; number can change | S1 | M | yes |
| F-4 | ADR: corrected forward-secrecy / compromise statement | S1 | S | yes |
| F-5 | DSAR exports the caller's ciphertext; §2.9 fixed | S2 | S | yes |
| F-6 | Tail-truncation check + test | S2 | S | yes |
| F-7 | Sealed size cap vs. bucket limit | S2 | S | yes |
| F-8 | Notification text for sealed messages | S2 | S | no |
| F-9 | Backup status nudge + 12–16 char floor | S3 | M | no |
| F-10 | Poll affordance removed in E2EE chats | S3 | S | no |
| F-11 | RPC refuses `kind = 'poll'` | S3 | XS | no |
| F-12 | "Not end-to-end encrypted" affordance | S3 | S | no |
| F-13 | Wire or delete `delete_my_key_backup` | S4 | XS | no |
| F-14 | Replay protection or documented acceptance | S4 | S | no |
| F-15 | Conversation id in the AAD (wire-format change) | S4 | M | no |
| F-16 | ADR: on-device plaintext at rest | S3 | XS | no |
| F-17 | `E2eeKeyManager` + truncation + rotation tests | S2 | S | yes |
| F-18 | Group-session migration: inert or dropped | S4 | XS | no |
| F-19 | QR-based safety-number comparison, a11y grouping | S4 | M | no |

Sizes are relative (XS ≈ a dozen lines, S ≈ one file, M ≈ a few files + tests). None of these
requires re-architecting the protocol; F-3 is the only one with real design work in it.

---

## 6. Not verified here

- Compilation of the whole tree (no Gradle/Maven in the review environment), including the
  latest `SafetyNumberVerificationDialog` rewrite.
- Runtime behaviour on a device: sealed send/receive, media open/play, list previews, push
  without media, backup/restore. Findings marked *(needs device)* are the ones that need a run.
- The live Supabase project's current state beyond the migrations in the tree; the live checks
  in §4 must be re-run after F-2/F-11.
