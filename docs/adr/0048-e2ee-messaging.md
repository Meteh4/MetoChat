# ADR 0048: End-to-End Encrypted Messaging

- **Status:** Accepted (implementation complete; security sign-off pending)
- **Date:** 2026-10-25, revised 2026-10-26
- **Owners:** security-architect, security-appsec-engineer
- **Reviewed by:** Senior UI Designer, Senior UX Designer, Senior Compose Multiplatform Developer, Senior Kotlin Developer (see docs/reviews/2026-10-25-e2ee-multidisciplinary-review.md)

---

## 1. Context

MetoChat protects **message access** via RLS (conversation participants only) but not **message content**: Supabase, database backups, Storage objects and Edge Functions can all read a plaintext `body`. RLS is an access control, not content confidentiality.

E2EE adds content confidentiality so that *content* is decryptable only by the endpoints. Metadata (who talked to whom, when, membership, unread counts, push triggers) remains server-visible by design.

Chosen shape: **separate architecture** (task statement), changing **Storage + RPC schema**, with a **dual-write migration** — new direct conversations are E2EE-only, existing plaintext conversations keep working unchanged.

---

## 2. Decision

### 2.1 Cryptography

**Do not roll our own crypto.** `core:crypto` delegates every primitive to the platform's own
audited implementation through [`cryptography-kotlin`](https://whyoleg.github.io/cryptography-kotlin/)
(`cryptography-provider-optimal`: JCA/Conscrypt on Android and Desktop, CryptoKit/CommonCrypto on
Apple):

| Operation | Algorithm | Why |
|---|---|---|
| Key agreement | **ECDH, NIST P-256** | the one curve every target provider supports |
| Key derivation | **HKDF-SHA256** | the key schedule of one message |
| AEAD | **AES-256-GCM** (128-bit tag) | supported on all providers, unlike ChaCha20 |
| Key backup | **PBKDF2-SHA256**, 600 000 rounds + AES-256-GCM | OWASP 2023 password KDF guidance |
| Fingerprints | SHA-256 | safety numbers |

**Protocol deviation, deliberate:** instead of a stateful *double ratchet* (Signal's Ratchet plus
X3DH), each message is sealed with a **static-ephemeral DH**, the same construction X3DH derives its
initial secret from, evaluated per message:

```
ss₁ = ECDH(my identity key,        peer identity key)   // authenticates the sender
ss₂ = ECDH(fresh ephemeral key,    peer identity key)   // a new secret for this message
key = HKDF-SHA256(ss₁ ‖ ss₂, salt = iv, info = "MetoChat E2EE v1 message")
ct  = AES-256-GCM(key, iv, plaintext, aad = header)

// the sender's own copy, so it can read back what it sent:
selfKey ‖ selfIv = HKDF-SHA256(ECDH(my identity key, my identity key),
                               salt = iv, info = "MetoChat E2EE v1 self copy", 44 bytes)
```

Why not a chain ratchet:

- MetoChat **re-decrypts stored history** (re-render after scrolling, after a restart, a second pass
  of the timeline, the outbox re-send path). A stateful ratchet makes decryption order-dependent;
  a lost or rolled-back chain key would silently turn stored messages unreadable, and out-of-order
  delivery would need skipped-message-key storage that this client has nowhere to put.
- A stateless construction is what makes the history readable at all: every row is opened from the
  identity key alone, so nothing has to be replayed in the order it was sent.

**What this construction does and does not give.** The honest one-line statement of the protocol:
*content is confidential to the two devices and authenticated; the identity key is the master
secret for that side's whole history — whoever holds it can read everything that side ever sent or
received, in every conversation.*

| Property | Delivered? | Why |
|---|---|---|
| Nobody but the endpoints can read the content | **Yes** | AES-256-GCM under `HKDF(ss₁ ‖ ss₂)`; file keys never leave the sealed envelope. |
| A server cannot substitute a key and have it accepted | **Yes** | TOFU pin per conversation + `KeyUntrusted`; the header is the AEAD's associated data (§2.2). |
| A row's claimed sender cannot be forged | **Yes** | The sender key is inside the authenticated header and `sender_key_id` is cross-checked against it. |
| Tampering with a file, or reordering/duplicating its chunks, is detected | **Yes** | The chunk index is in the nonce *and* the AAD; a truncated tail is caught by the declared size (§2.6). |
| A message already sealed cannot be read by someone who later steals the **sender's** key | **Yes** | `ss₂` is computed from an ephemeral private half that is destroyed after one message. |
| A message already **received** cannot be read by someone who later steals **my** key | **No** | Both DH terms are recomputable from my static private key and the public keys in the header. |
| A message I already **sent** cannot be read by someone who later steals my key | **No** | The self-copy is `HKDF(ECDH(my private, my public))` — derivable from the identity key. |
| The identity private key is not exposed to the server or platform backups | **Yes** | It lives in each linked device's local `metadata` table, excluded from Android cloud backup/device transfer and from iOS app-data backup (§2.5). Cross-device transfer is only inside the user-password-encrypted backup (§2.8). |
| Post-compromise healing (a later message stays secret after a compromise) | **No** | That is what a ratchet would add, and it is the price of replayable history. |

**This is a deliberate, recorded trade-off, not an oversight.** The alternative — a real double
ratchet — buys post-compromise healing and per-conversation forward secrecy, and costs a failure
mode this client cannot accept: history that becomes unreadable when a chain key is lost, rolled
back, restored from a backup, or read out of order. Two consequences follow, and both are binding
on future work:

1. **The identity key is treated as the crown jewel.** It is excluded from platform backups (F-1),
   it is only ever exported inside the password-sealed backup (§2.8), and it is erased when another
   account signs in on the same device. A restore of a different key rotates the published key and
   forces a new safety-number comparison (§2.2).
2. **No document, comment or piece of UI may claim forward secrecy for the conversation as a
   whole.** The lock means *the server cannot read this* — nothing more. Anything stronger than
   that is only true at the message level, against the sender's key, and the wording says so.

A device compromise is therefore a **full-history compromise of that side** until the identity is
replaced: the response to it is to forget the identity, publish a new key (which the peer sees as a
changed safety number, §2.2) and treat everything previously exchanged as disclosed.

### 2.2 Key model

- **One account identity key pair, shared by linked installations** (`DeviceIdentity`: P-256 key
  pair + an installation id). The first installation creates it on sign-in. A second installation
  can link by opening the account's password-sealed key backup; it installs the same P-256 pair but
  gets a fresh installation id, so it does not overwrite the source device's directory/session row.
  Each installation stores the identity in its local `metadata` table, and signing out erases that
  local copy.
- The **public** half is published to `device_keys`; the private half leaves a device only inside
  the password-sealed `key_backups` blob. Opening that backup intentionally copies the account
  identity to the authorized installation. All linked devices can decrypt the account's existing
  history and future messages because v1 encrypts to one account key.
- Trust: **TOFU plus pinning**. The first peer key a conversation is activated with is pinned in
  that conversation's metadata; `decryptSession` refuses a message whose sender key is not the
  pinned one (`KeyUntrusted`), so a server cannot substitute a key of its own.
- **Safety number**: `SHA-256(len‖mine ‖ len‖theirs)` over the raw public keys, with the two keys
  sorted by their bytes so both devices hash the same pair in the same order, shown as 32 hex
  characters in groups of four. Both keys are in the digest on purpose: a number that described
  only the peer key would be *different on the two screens*, so reading it out loud would prove
  nothing, while a key substituted in the middle makes the two screens disagree. The chat shows the
  number behind the lock in the top bar (menu → *Safety number*); a match is recorded in the trust
  store and the lock turns accent-coloured, a mismatch leaves the dialog open saying so. Compared
  whole — a prefix is not the number. The comparison itself is the app's dialog (`MetoAlertDialog`,
  R-COMP-52): the subject's lit disc, the number in one grouped block on a raised surface, the
  app's own field under it with the mismatch in its error text, and the stack of app buttons —
  never Material's `AlertDialog` with a `TextField`, which is what shipped first and is exactly the
  kind of local re-invention R-COMP-55 now forbids.
- **The number is also a code, and can be scanned.** Thirty-two characters typed by hand are the
  very transcription the number exists to make unnecessary (2026-10-26 review, F-19), so the dialog
  draws the number as a QR code (`MetoQrCode`, shared with the invite screen) for the other phone
  to read, and — where the platform has a camera sheet (`QrCodeScanner`; Desktop does not) — offers
  to scan theirs instead of asking for the characters. The scanned text is untrusted input and goes
  through the same whole-number comparison as typed text, so a code showing anything else is simply
  a mismatch. The number block carries a grouped `contentDescription`, so a screen reader reads it
  in fours rather than spelling a 32-character token. A verification belongs to *that pair of account keys*: linking another installation from the same
  backup does not change the number; replacing the account identity with a different key does, and
  the chat reads unverified again, which is exactly the moment to compare it again.
- **A pin can go stale, and that is a first-class flow.** A reinstall, a restore from a different
  backup or an account switch on the peer's side publishes a *new* key while this chat still pins
  the old one — which used to leave the conversation dead in both directions (their messages come
  back `KeyUntrusted`, ours are sealed for a key nobody holds) with nothing on screen to explain
  it. `E2eeKeyManager.refreshPeerKey` asks the directory whether the pin is still current (when the
  chat opens, and after a message is refused as untrusted; throttled per conversation), and keeps a
  different key aside as `e2ee_peer_key_changed:<conversationId>`. **Nothing uses it** until the
  user reads the new safety number off the peer's screen and accepts it: accepting re-pins, drops
  the opened-message cache and re-renders the timeline. A key the server hands over is never
  trusted on its own — that is exactly what the pin is for.
- Linked installations share the account key, so a message sealed for the peer's published key is
  readable on every linked device without per-device ciphertext fan-out. This is intentionally
  simpler than WhatsApp's independent per-device key model, and has a security cost: every linked
  device is an equally trusted copy of the account identity. Revoking a login session does not
  erase an identity-key copy from a device that is offline or already compromised. A future
  per-device-key protocol can add independent device revocation, but must preserve the history
  transfer and replay guarantees users expect.

### 2.3 Message flow (new E2EE conversations)

1. On sign-in, `E2eeKeyManager` creates/loads the identity and publishes its public key
   (`publish_device_key`).
2. **New direct chat** (`createDirectConversation`): the chat is *designated* E2EE, then the peer's
   key is fetched (`get_peer_device_key`, limited to conversation participants) and pinned as
   `e2ee_peer_key:<conversationId>`. A failed fetch leaves `e2ee_pending:<conversationId>` behind;
   the next send retries inside its network-retry loop.
3. **Send**: `stateFor(conversation)` says whether the conversation is E2EE. If it is, the whole
   content — text, caption, location, sticker, and the files' keys — is sealed into one envelope
   (`SealedContent`, `encryptSession`) and stored with `send_encrypted_message`; a sealed copy is
   cached per client id so a retry re-sends the same ciphertext. Files are sealed before they are
   uploaded (§2.6). If the conversation is not E2EE, the legacy `send_message` path runs unchanged.
   **An E2EE conversation never falls back to plaintext**: content that cannot be sealed (a poll,
   a file that was uploaded in the clear) fails visibly with `MessageError.EncryptionFailed`.
   The ciphertext also carries a copy sealed with a key derived from the sender's own key pair, so
   the sender — and only the sender — can read the message back from the stored row, including
   after restoring the identity on another installation; the conversation's peer pin does not
   apply to one's own messages.
4. **Receive**: `get_messages` returns the ciphertext columns; `DecryptMessageUseCase` decrypts off
   the main thread, checking the sender key against the pinned peer key, and the result is cached
   in memory by the ViewModel (never written back to Room as plaintext).
5. A conversation that was never designated is *not* converted, except when a ciphertext arrives in
   it — proof that the other side already treats it as E2EE.
6. **Edit**: the row has no body the server could write into, so the edit is applied on the device —
   the message is opened, its text or caption replaced (`withEditedText`) and the whole content
   sealed again for the same peer key, which `edit_encrypted_message` stores in place of the old
   ciphertext. Same rules as a plaintext edit: own message, not deleted, fifteen-minute window.
7. **Forward**: the server cannot copy a row it cannot read, so a message of an E2EE conversation is
   forwarded by sending it again from this device ([resentDraftOf]) — the copy is sealed for the
   conversation it lands in, and it is refused for kinds that cannot be sent again (a poll, a
   tombstone).
8. **Media gallery, starred messages**: both read stored rows, so both open sealed rows the same way
   the chat does (`DecryptMessageUseCase`); a row this device cannot open simply does not appear,
   rather than appearing as something it is not.

### 2.3.1 What a payload is bound to, and the replay story

The AEAD authenticates a message against *its own header* — the ephemeral and sender public keys.
That header says nothing about **where** the message lives, so without another binding the server
could do two things the ciphertext itself would not stop:

- move one of my own sealed messages into another conversation — the self-copy opens, the pin does
  not apply to my own messages, and the row would appear as something I wrote *there* (F-15);
- re-deliver an old payload under a fresh `client_id`, and have the timeline show it again as a new
  message from the peer (F-14).

Both are closed by binding the message into the authenticated plaintext: the envelope
(`SealedContent`) carries the conversation id and the client id it was sealed for, and `open`
refuses a payload that names a different one. The binding is *inside* the AEAD, so it cannot be
edited without breaking the tag, and the wire format of the header does not change. The chat-list
preview knows the conversation but no client id, so it checks the conversation only.

Limits, recorded rather than implied:

- **Rows sealed before this change** (envelope version 1) cannot be checked; they open as before.
  This is a limitation of existing history, not of the format.
- **Replay of an unchanged row** is not a client-side attack: the row keeps its primary key, and a
  re-sent payload with the same `client_id` collides on `(sender_id, client_id)` and is rejected by
  the server. What remains possible for a server that fully controls delivery is *withholding* or
  *reordering* messages — invisible to the recipient by nature, and out of scope (Signal-class
  systems share it). Nothing in the client trusts server-supplied ordering for anything but display.

### 2.4 Storage / RPC schema

`public.messages` gains `ciphertext`, `nonce`, `sender_key_id` (all `text`, Base64) and
`is_encrypted`, with `e2ee_content_exclusivity` and a re-issued `messages_body_by_kind` so an
encrypted row has `body = NULL`:

- `send_encrypted_message(conversation, client_id, ciphertext, nonce, sender_key_id, kind)`
  — idempotent per `(sender_id, client_id)`, bounds the payload, verifies participation.
- `get_encrypted_messages(...)` — one page of encrypted rows for a conversation.
- `publish_device_key(device_id, public_key, fingerprint)` and `get_peer_device_key(user_id)`.
- `save_key_backup(...)`, `get_my_key_backup()`, `delete_my_key_backup()`.

RLS is unchanged for `messages`. `device_keys` is owner-write / participant-read, and
`key_backups` is owner-only; the RPCs identify the caller from `auth.uid()` and re-check
participation themselves, so a client can never publish or read a key for someone else.

Error codes raised by the E2EE RPCs use the `EE…` prefix (`EE007`, `EE008`, `EE009`, `EE010`,
`EE401`); `RemoteFailure` treats them as domain refusals like the `MC…` codes.

### 2.5 Key storage on the device

The identity and the verified-device list are stored through `CryptoKeyStore`; `core:data` binds it
to `MetadataCryptoKeyStore`, which keeps values under `crypto:` in the local `metadata` table. That
placement is deliberate: the E2EE key is erased together with the account data it belongs to.

### 2.6 Media, push, search

**Files are sealed.** Every file of a message gets a random 256-bit key
(`CryptoPlatform.newFileKey`); the bytes are chunked (4 MiB) and each chunk is sealed with
AES-256-GCM under a nonce of `prefix(8) ‖ index(4)`, with the same index bound as associated data.
A reordered, duplicated or truncated object therefore does not open — it does not open *wrong*.

```
storage object = AES-256-GCM(chunk₀) ‖ AES-256-GCM(chunk₁) ‖ …
message payload = { …, "key": { key, noncePrefix, chunkSizeBytes } }   // inside the ciphertext
```

The key travels **inside the sealed message**, never to Storage, so the object is uploaded with a
neutral `application/octet-stream` type and Storage never learns what it holds. On the reading side
the app downloads the ciphertext, opens it into the local copy (or the cache) and only ever keeps
the plaintext file. Consequences worth stating:

- the sender's key is stored with the delivery *before* the first byte is uploaded, and is reused on
  every retry — a key lost after the upload would leave an object nobody can read;
- a file has no streaming URL: playback and image loading go through the decrypted local copy;
- a poster/thumbnail is sealed like any other file;
- **polls stay plaintext-only** (the server tallies the options, which a ciphertext does not allow),
  and so does anything that would leave part of a message readable.

**The `kind` of a sealed row is still the client's to set.** `send_encrypted_message` takes the same
`message_kind` a plaintext send would (`p_kind`), so a sealed photo is stored as `image` and a
notification can say "Photo" instead of a generic line. It reveals the *shape* of a message, never
its content — the same thing the `kind` column already says for a plaintext row — and the recipient's
app renders from the decrypted content regardless.

**`message_details` carries the sealed columns.** The view is what every message-facing RPC answers
with — a page, a `get_message_changes` sync, the row an edit or a reaction returns — and it was
written before E2EE, so a sealed row used to come back with `is_encrypted` absent and no ciphertext.
That was not cosmetic: the client stores what the sync returns, so a reaction on a sealed message
would have replaced the device's only copy of the ciphertext with nothing, and the sender's own edit
would have returned a row it could no longer open. `ciphertext`, `nonce`, `sender_key_id` and
`is_encrypted` are appended to the view (20261115120000); the view is `security_invoker`, so they are
readable by the conversation's participants only, exactly like `get_encrypted_messages`.

Push notifications stay generic: the notification text is built from the message row, which for a
sealed message holds no readable content, and **no picture is attached to it** — the server never
sees a poster or a photo it could show. That is enforced where the push is built, not merely where
it is drawn: `send-push` selects `is_encrypted` and both `loadFirstAttachment` (one query fewer) and
`notificationAttachment` (`_shared/content.ts`) answer `null` for a sealed row, because the object
behind `storage_path`/`thumbnail_path` is ciphertext — a panel would render garbage and the app
would cache a file it cannot read. The chat list names such a row ("Encrypted message") instead of
showing an empty line.

**That is the server's side of the story, not the user's.** A data-only push can be opened on the
receiving device before the OS notification is posted: [ADR 0050](./0050-locally-decrypted-rich-notifications.md)
(phase 1, Android) reads the ciphertext from Room and opens it with the same `decryptSession`, peer
key pin and `SealedContent` binding used here, then replaces only the notification's text. Nothing
is sent back to the server, written to the database or logged; every failure keeps the generic
wording above. The iOS Notification Service Extension is a separate, later phase. This does not
change the rule above: `send-push` still sees no plaintext and still attaches no sealed file.

Two features are *turned off* in an encrypted chat rather than degraded, because both hand content
to the server:

- **Link previews** — unfurling a URL asks the server to fetch it, so the composer offers none and
  clears a preview it already had;
- **Chat search** — the server matches on `body`, which a sealed row does not have, so the entry is
  hidden and no query is sent. (A local search over the pages this device holds is a follow-up,
  §4.)

### 2.7 Offline-first / Room, and what is plaintext on the device

Room stores `ciphertext`, `nonce`, `sender_key_id`, `is_encrypted` alongside the existing content
JSON. Decrypted text is an in-memory cache owned by the chat ViewModel: it is never written back.

That is the whole of the "at rest it is ciphertext" claim, and it is worth being exact about what is
*not* covered by it, because a reader will otherwise assume the device holds nothing readable:

| On the device | Plaintext? | Why | What protects it |
|---|---|---|---|
| Received/sent message content in Room | **No** | The row keeps the ciphertext; the opened content lives in memory only. | AES-256-GCM; each linked device holds the account identity locally, and the server never gets it (`§2.5`, `§2.8`). |
| Files the device downloaded (photos, video, voice, documents) | **Yes** | Sealed objects are opened into the media directory, because players and image loaders need a real file. | The app sandbox, plus exclusion from platform backups (below). Deleted with the message or from Settings → storage. |
| Composer drafts (`composer_drafts`) | **Yes** | A draft is written on every keystroke, before there is a message to seal; sealing it would only move the key onto the same device. | App sandbox; the row is dropped when the chat is deleted and when the account signs out. |
| The outbox payload of an unsent message (`outbox.content`) | **Yes**, until the send commits | The optimistic copy is what the user sees while it is in flight; sealing it in place would make a failed send unreadable. Cleared as soon as the server row exists. | App sandbox; cleared with the chat and on sign-out. |
| The identity private key (`metadata`, `crypto:e2ee_identity`) | **Yes** | It is what decrypts everything; it has to be readable on each linked device. | App sandbox, Android Keystore-backed storage if the platform offers it, and **excluded from platform backups** (below). It is copied to another authorized installation only through the password-sealed backup (`§2.8`). |
| Room itself | Not encrypted (no SQLCipher) | Adding SQLCipher would not change any row above: the identity key would then be sealed by a key that has to live on the same device. | The rows that matter are ciphertext; the plaintext rows are the four above, on purpose. |

**Platform backups are off for this app's data** (2026-10-26 review, F-1). The identity key used to
travel in Android Auto Backup / device-to-device transfer and in the iOS app-data backup — which
would have made the whole history readable on another device without the backup password, and made
"losing the password loses the history" false on a phone that was restored from a backup:

- **Android**: `android:dataExtractionRules` and `android:fullBackupContent` point at
  `res/xml/data_extraction_rules.xml` / `res/xml/backup_rules.xml`, which exclude `database`,
  `file` and `external` from both cloud backup and device transfer.
- **iOS**: `excludeAppDataFromBackup()` runs before Koin is built and sets
  `NSURLIsExcludedFromBackupKey` on the databases directory and the files directory, so nothing this
  app writes is carried by an iCloud/iTunes backup.

The room left for someone who wants history on a new phone is the product's own path: the
password-sealed key backup, which the user chose and can revoke (`§2.8`).

### 2.8 Key backup / recovery

`BackupKeysUseCase` exports the account identity bundle (the identity key pair, JSON), seals it on
the device with PBKDF2-SHA256(600 000) → AES-256-GCM under the user's backup password, and stores the
ciphertext in `key_backups`. `RestoreKeysUseCase` opens it, installs the same account key pair on the
new installation under a fresh installation id, and publishes that installation. This restores old
history while leaving the source device's identity and directory row intact; both devices can then
read messages addressed to the account. The password is never stored, never sent and never logged:
a wrong password simply fails the GCM tag check. Losing the password loses the history — the UI says
so before the user picks one.

Both halves live in the profile's security section as **glass sheets**, not as full-screen forms
(`KeyBackupSheet`, `KeyRestoreSheet`): the same disc header, design-system password fields with
show/hide and autofill hints, a raised notice card, and one primary action that carries a loading
state. The link sheet warns that a target installation's temporary key is replaced (so anything
sealed locally for that temporary key may no longer open), while the original device is unchanged.
It also makes the security trade-off explicit: every linked device holds the same account key and
can read the full history; revoking a login session cannot remotely erase a copied key. Both sheets
refuse to dismiss while work is in flight, and a failure is reported on the sheet rather than in a
toast that would outlive it.

### 2.9 DSAR / export-user-data

Exported data contains ciphertext only; plaintext is not exportable from the server. The export is
expected to be *complete* for the caller, though — the user's own data has to come back, even when
nobody can read it on the server:

- `messages.json` carries `ciphertext`, `nonce`, `sender_key_id` and `is_encrypted` next to the
  plaintext columns, so a sealed conversation exports as its real rows instead of blank ones. The
  caller can open them with their own identity (or the password-sealed key backup, `§2.8`) inside
  another copy of the app;
- a separate `e2ee.json` holds the caller's own `device_keys` row and `key_backups` row. The backup
  row is the sealed blob — the export cannot and does not decrypt it, and the password is not part
  of the export;
- sealed **file** objects were already included (they are the caller's objects), and the keys that
  open them are inside the exported ciphertext, so an export of an encrypted chat is self-contained;
- the manifest counts them (`e2ee_device_keys`, `e2ee_key_backups`) so a consumer can tell an empty
  account from a failed section.

What the export deliberately does not contain is a decrypted history: producing one would need the
backup password, which the server never has, and would make the export a second, unguarded copy of
everything the feature exists to protect.

### 2.10 The chat list shows what a sealed message says

A sealed row has no `body`, so the list's own RPC (`get_my_conversations`) had nothing to preview and
the row honestly said "encrypted message" — a fact, not a feature: a chat list that cannot show the
last line is not usable. The preview is therefore opened on the device:

- the list RPC returns the newest message's `ciphertext`, `nonce` and `sender_key_id` next to the
  columns it already returned (they are `null` for a plaintext row). The RPC stays `security
  invoker`, so `messages` RLS still decides who may read that ciphertext: the server hands the
  addressee their own mail, and still cannot read a word of it;
- `SealedPreviewOpener` opens it with the same `decryptSession` and the same peer key pin the
  timeline uses. A message sealed by a key the conversation is not pinned to is *not* shown, and
  neither is one whose peer key cannot be resolved yet (an own message still opens: its self copy
  is sealed under a key only this device can derive);
- the opened content fills in the preview — text or caption, and for media the file name, the
  duration and the number of attachments, which the server does not have for a sealed message;
- the opened preview never leaves memory: it lives in a bounded per-account cache keyed by
  ciphertext (an edit produces new ciphertext, so a stale entry can never be shown). The cached
  conversation stores `last_message_ciphertext` / `_nonce` / `_sender_key_id` /
  `_is_encrypted` — never a plaintext preview, exactly like the sealed messages themselves
  (§2.7). A preview that cannot be opened (no identity yet, key still being fetched, a corrupt
  row) still renders as the "encrypted message" label, which is now the fallback rather than the
  normal state.

Groups keep the plaintext-only list shape: they are not E2EE yet (§2.4).

### 2.11 While a sealed row is being opened

The chat and the media gallery open sealed rows through one `SealedTimelineOpener`
(`core:domain`). Two rules it exists for:

- **An emission that decrypts nothing new still carries the plaintext.** The timeline emits on every
  reaction, read cursor and send; remembering what was opened by message id *and* ciphertext keeps
  that cheap. Counting only fresh decryptions as "changed" made such an emission return the sealed
  timeline, so every bubble in the chat briefly fell back to a placeholder while a message was on
  its way. A cache hit is an opened message like any other.
- **A row that is not open is drawn as sealed, not as unknown.** `MessageContent.Encrypted` maps to
  its own body (`MessageBodyUi.Encrypted`, "Encrypted message" with a lock), never to the
  `Unsupported` body — that one says "this message needs a newer version of MetoChat", which is
  false for a message this app understands perfectly and simply has not opened (yet, or ever, after
  a restore behind a different key). Decryption failures are still reported once per ciphertext, so
  a genuinely unreadable row is not silent.

---

## 3. Consequences

- `core:crypto` is a real implementation over `cryptography-kotlin` (no `expect/actual` stubs):
  `CryptoInteropTest` drives two devices through seal/open, tampering, unpinned-key refusal, backup
  and restore on Android, iOS and Desktop.
- The wire format is checked against a second, independent implementation:
  `tools/e2ee-vectors/reference.py` (Python `cryptography`) seals a message for a fixed test key and
  `CryptoInteropTest.opensACiphertextFromAnIndependentImplementation` opens that exact ciphertext.
  A change to the key schedule, the associated data or the fingerprint breaks that test, not just a
  self-consistent one.
- Dual-write: `send_message` (legacy) and `send_encrypted_message` (new) coexist; a conversation
  with history keeps its format.
- `MessageContent.Encrypted` exists in the domain model; the chat screen decrypts off the main
  thread and caches the result in memory. The gallery, the starred list, the edit path and the
  forward path all open sealed rows the same way, so an encrypted chat behaves like any other.
- Push stays generic and the chat list names a sealed message instead of showing an empty line;
  search and link previews are switched off in an encrypted chat rather than answered with
  something the server cannot know (§2.6).
- Sending in an E2EE conversation can fail (`EncryptionFailed`) where plaintext sending would not
  have: polls, and a peer that has not published a key yet.
- Media in an E2EE conversation costs one download per file per device before it renders: the
  object cannot be streamed, and the plain copy is what the UI is handed.

## 4. Open items

- **Post-compromise security**: a per-conversation symmetric ratchet on top of the current
  construction, with persisted chain keys, if the history-replay constraint can be solved.
- **Independent per-device keys and fan-out**: the current linked-device behavior intentionally copies
  one account identity from the password-sealed backup, so all linked devices read history without
  fan-out. A future protocol may give each installation an independent key and seal per device, but
  it must preserve secure history transfer and make unlink/revocation semantics honest.
- **Streaming sealed media**: the sealed object is downloaded whole before it plays; range requests
  over a chunked AEAD would need a chunk index and a per-chunk URL.
- **Group chats**: sender keys for the group session, currently groups stay plaintext. The schema
  sketched in `20261112120000_e2ee_group_sessions.sql` is applied and **inert** — no client code
  writes to it, no grants beyond the RPCs — and the migration header says so. Either the feature
  lands, or those tables are dropped in a migration of their own.
- **Searching an encrypted chat on the device**: the decrypted timeline is already in memory, so a
  local search over the stored pages is the honest version of the server-side one.
- **Security sign-off** by security-architect and security-appsec-engineer before merge to `main`.
