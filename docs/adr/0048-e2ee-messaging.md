# ADR 0048: End-to-End Encrypted Messaging

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** Accepted (optional first-contact verification; build/device validation and security sign-off pending)
- **Date:** 2026-10-25, revised 2026-11-05 (TOFU first-send policy)
- **Owners:** security-architect, security-appsec-engineer
- **UX update:** ADR 0060 supersedes this ADR's header, composer and normal first-contact
  comparison presentation; the TOFU, pinning and fail-closed rules below remain in force.
- **Reviewed by:** Senior UI Designer, Senior UX Designer, Senior Compose Multiplatform Developer, Senior Kotlin Developer (see docs/reviews/2026-10-25-e2ee-multidisciplinary-review.md)
- **Pre-release only:** the dual-path legacy history described below is for development data, not a requirement to preserve plaintext conversations at first public release. New direct chats never fall back to plaintext. All user-generated chat content must be E2EE at launch; development-data cleanup requires separate authorization.

---

## 1. Context

MetoChat protects **message access** via RLS (conversation participants only) but not **message content**: Supabase, database backups, Storage objects and Edge Functions can all read a plaintext `body`. RLS is an access control, not content confidentiality.

E2EE seals content for the device keys the clients accepted. With authentic peer keys, only the
endpoints can decrypt it; at an unverified first contact the directory could substitute a key and
read content sealed for that key. Metadata (who talked to whom, when, membership, unread counts,
push triggers) remains server-visible by design.

Initial pre-release implementation shape: **separate architecture** (task statement), changing
**Storage + RPC schema** with a dual-path development transition — new direct conversations are
E2EE-only, while existing plaintext test conversations can still be read today. The **first
public release** must not permit plaintext user chat.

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
*content is confidential to the keys the clients accepted, and ciphertext is authenticated to
its header key, not to the server's sender-id column. Identifying the actual peer requires
independent key verification and care when attributing a row to that peer. The identity key is the
master secret for that side's whole history — whoever holds it can read everything that side ever
sent or received, in every conversation.*

| Property | Delivered? | Why |
|---|---|---|
| Only the intended endpoints can read the content | **Conditional** | AES-256-GCM seals for the accepted keys, but a substituted *first* key lets its holder decrypt. Verify the safety number independently before relying on peer identity (§2.2). |
| A server cannot substitute a key and have it accepted | **Not at first contact** | The first directory response is TOFU; subsequent changes are held as candidates and refused until the new number is compared. A missing pin also fails closed for incoming peer messages (§2.2). |
| The ciphertext header's sender key is authenticated | **Yes, to the key** | The sender key is in the authenticated header and `sender_key_id` is cross-checked. The row's `sender_id` remains server metadata, not an authenticated part of this header; do not equate it with a verified account/person (§2.2). |
| Tampering with a file, or reordering/duplicating its chunks, is detected | **Yes** | The chunk index is in the nonce *and* the AAD; a truncated tail is caught by the declared size (§2.6). |
| A complete stored message remains private after later theft of the **sender's** key | **No** | The recipient payload's `ss₂` uses a destroyed ephemeral private half, but the stored self-copy is readable with that stolen sender key. Do not call this whole-message forward secrecy. |
| A message already **received** cannot be read by someone who later steals **my** key | **No** | Both DH terms are recomputable from my static private key and the public keys in the header. |
| A message I already **sent** cannot be read by someone who later steals my key | **No** | The self-copy is `HKDF(ECDH(my private, my public))` — derivable from the identity key. |
| The identity private key never leaves the device **in plaintext** | **Yes, by design** | It lives in device-local `metadata`, excluded from platform backups; an explicitly requested key backup exports a password-sealed copy (§2.5, §2.8). |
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
2. **No document, comment or piece of UI may claim forward secrecy or unconditional server-proof
   identity from the lock.** It means the content is sealed to the locally pinned key, not that
   the first directory key was authentic. The verified state means the user compared the number
   with the peer outside this chat (§2.2). The recipient payload uses a per-message ephemeral
   term, but the stored self-copy makes the **whole message** readable after sender-key theft;
   neither the message nor the conversation should be called forward secret.

A device compromise is therefore a **full-history compromise of that side** until the identity is
replaced: the response to it is to forget the identity, publish a new key (which the peer sees as a
changed safety number, §2.2) and treat everything previously exchanged as disclosed.

### 2.2 Key model

- **One identity key pair per installation** (`DeviceIdentity`: P-256 key pair + a device id).
  Created on first sign-in, stored through `CryptoKeyStore` in the device-local `metadata` table —
  so signing out, or another account signing in, erases it with the rest of the database.
- The **public** half is published to `device_keys`; the private half never leaves the device
  except inside the password-sealed `key_backups` row.
- Trust: **TOFU plus pinning, not authenticated first contact**. `E2eeKeyManager.activate` fetches
  the first peer public key from the server directory and pins it in conversation metadata without
  an independent identity proof. A malicious or compromised directory can return its own key
  *before* that pin exists; pinning alone cannot retroactively validate it. **Product policy is
  encrypted first send with TOFU:** an account-bound first pin may seal and send direct E2EE text,
  polls/ballots, edits, voice notes and files without a QR scan. Its local trust record remains
  unverified; optional independent comparison upgrades identity assurance in Security details
  without making normal encrypted chat appear broken (ADR 0060). Before any media upload and every
  encrypted RPC/retry, the directory must still publish exactly the pinned key. A missing key,
  account conflict, detected rotation, reported mismatch or damaged trust record blocks sends;
  a changed key is never adopted automatically. An explicit mismatch is saved alongside verified
  records for this peer/number, so it remains blocked after restart if persistence succeeds.
  Incoming **peer** ciphertext requires a pin and a locally resolved peer account; a self-copy
  requires this device's authenticated sender key. AEAD authenticates a message *to its header
  key*, not the human/account behind a directory response. The user must compare with the actual
  peer over an independent channel: clicking through or entering a number copied from this chat
  does not prove their identity.
- **Safety number**: `SHA-256(len‖mine ‖ len‖theirs)` over the raw public keys, with the two keys
  sorted by their bytes so both devices hash the same pair in the same order, shown as 32 hex
  characters in groups of four. Both keys are in the digest on purpose: a number that described
  only the peer key would be *different on the two screens*, so reading it out loud would prove
  nothing, while a key substituted in the middle makes the two screens disagree. Security details
  (chat menu → *Security*) show the complete number and QR code. The user can scan the number from
  the **peer's own screen over an independently trusted channel** (in person or on a separately
  trusted call, not a screenshot/code in this chat), or explicitly record having compared it.
  That manual record is a user assertion, not proof of its source. Normal first contact does not
  ask anyone to re-enter the number shown on their own screen; the input field is used only after
  a reported mismatch or a changed key. A mismatch leaves sending paused. Compare the *whole*
  number — a prefix is not the number. Merely copying one's own number proves nothing (ADR 0060).
- **Chat encryption indicator (ADR 0060):** the top bar shows a neutral lock and encrypted label
  for an E2EE chat regardless of its *local* optional verification record. There is no persistent
  *Unverified* label or code-comparison action above the composer. Missing first keys do not send
  and report a retryable preparation issue, not a QR requirement. A changed key, reported mismatch
  or conflicting account shows an explicit warning and blocks sending until independently
  resolved. Legacy direct chats and groups without an encrypted epoch must not claim E2EE; the
  absence of a lock alone is not an explicit warning about their confidentiality risk.
- **The number is also a code, and can be scanned.** Security details draw the full number and
  its QR code (`MetoQrCode`). Where the platform has a camera sheet (`QrCodeScanner`; Desktop does
  not), the user can scan the peer's screen; a mismatched scan is untrusted input and blocks
  verification. The number block has a grouped `contentDescription` for screen readers. A manual
  first-contact attestation is only a user's claim of independently comparing both screens; it
  checks the current account-bound pin and cannot clear rejection or accept rotation (ADR 0060).
  Verification belongs to *that pair of keys*: when an identity changes, the trust record no
  longer covers the new number, and the changed-key warning requires an independent comparison.
  An older trust-store format recorded only the number without the peer account; those records
  cannot prove which person was verified, so they are ignored.
- **A pin can go stale, and that is a first-class flow.** A reinstall, restore or account switch
  can publish a new key; **so can a compromised directory**. The app cannot tell these apart.
  `E2eeKeyManager.refreshPeerKey` keeps a different key as a candidate in
  `e2ee_peer_key_changed:<conversationId>` and leaves the current pin in place. The dialog asks for
  the *new* full number typed/scanned from the peer's screen on an independent channel; a click
  alone cannot accept a server-provided candidate. A mismatch leaves the old pin intact; accepting
  requires the candidate still match the key shown when the comparison began (including a race
  with another directory response). On success it re-pins, revokes the previous verification,
  records the new pair as verified for this peer, drops the opened-message cache and re-renders the
  timeline. A changed key is never trusted on the server's word alone; the *first* pin remains TOFU.
- Explicitly linked installations can share the account identity and decrypt its encrypted
  history (ADR 0052); the account's pin and its verification still apply to the peer key.

**Residual first-contact risk and release boundary.** The selected direct-chat policy permits
**an encrypted first message to an unverified directory key**. A malicious directory can substitute
that first key and read every message sealed to it *before* anyone compares the number; a later
comparison cannot undo disclosure. Only an independent comparison with the real peer can rule out
this attack. A later key change, explicit mismatch or missing directory key blocks new sends; no
plaintext fallback or automatic key acceptance is allowed. A successful mismatch write persists
across restarts; a failed key-store write blocks only the running process. A conflicting account
blocks while it remains conflicting, but cannot durably revoke trust for an unidentified account
(§4). These limits are not a server-independent key-transparency protocol. Group E2EE has its own
first-contact limit (ADR 0057), which this direct-chat policy does not change.
AppSec and an independent cryptography reviewer must approve the threat model, implementation and
real-device behavior before any claim of external security sign-off. This work has not had that
review, and JVM/device tests remain to be executed on an equipped machine (§4.1).

### 2.3 Message flow (new E2EE conversations)

1. On sign-in, `E2eeKeyManager` creates/loads the identity and publishes its public key
   (`publish_device_key`).
2. **New direct chat** (`createDirectConversation`): the chat is *designated* E2EE, then the peer's
   key is fetched (`get_peer_device_key`, limited to participants) and pinned as
   `e2ee_peer_key:<conversationId>` with its account id. A failed fetch leaves
   `e2ee_pending:<conversationId>` behind. The first send tries to obtain the key once; if none is
   available, it fails visibly rather than leaving a draft that sends later without another tap.
   Once pinned, an independent safety-number comparison is optional for first contact.
3. **Send**: a direct E2EE send checks a current account-bound pin before preparing or uploading
   media. An unverified *first* key is allowed unless explicitly rejected. Immediately before any
   upload and each encrypted RPC/retry it checks the directory against that pin; a changed or
   unavailable key blocks the send and leaves a new candidate separate. Failed drafts require an
   explicit retry after a missing key is published or a changed/rejected key is compared.
   `stateFor(conversation)` then determines the sealing path. If E2EE, the whole
   content — text, caption, location, sticker, and the files' keys — is sealed into one envelope
   (`SealedContent`, `encryptSession`) and stored with `send_encrypted_message`; an in-memory sealed
   copy is reused only under the same peer and sender identity. Before the first RPC, the outbox
   durably binds that client id to both keys. A retry after key rotation or identity replacement
   fails (`KeyChangedDuringSend`) rather than silently re-encrypting under an id whose old row the
   server might already have stored. Files and their keys are persisted and sealed before any
   upload (§2.6). If the conversation is not E2EE, the legacy `send_message` path runs unchanged.
   **An E2EE conversation never falls back to plaintext**: content that cannot be sealed (such as
   a file uploaded in the clear) fails visibly with `MessageError.EncryptionFailed`. Encrypted polls
   and ballots use the client-side tally described in ADR 0056.
   The ciphertext also carries a copy sealed to the sender's own identity key, so the sender can
   read back what it sent, including after restoring that identity on another installation; the
   conversation's peer pin does not apply to one's own copy. The recipient reads the other payload;
   if its *first* directory key was substituted, the holder of that key can read it too (§2.2).
4. **Receive**: `get_messages` returns the ciphertext columns; `DecryptMessageUseCase` decrypts off
   the main thread, resolving the direct participants from the locally owned account and pinned
   conversation, then requiring the authenticated header key's self/peer role to match the row's
   `sender_id`. Unknown or conflicting participants fail closed. The opened result is cached in
   memory by the ViewModel (never written back to Room as plaintext).
5. A conversation that was never designated is *not* converted, except when a ciphertext arrives in
   it — proof that the other side already treats it as E2EE.
6. **Edit**: the row has no body the server could write into, so the edit is applied on the device —
   the message is opened, its text or caption replaced (`withEditedText`) and the whole content
   sealed again for the same peer key, which `edit_encrypted_message` stores in place of the old
   ciphertext. Same rules as a plaintext edit: own message, not deleted, fifteen-minute window.
7. **Forward**: the server can copy ciphertext bytes but cannot open and re-seal them for the
   destination's key and payload context. A message of an E2EE conversation is therefore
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
preview knows the conversation but no client id, so it checks the conversation only. Separately,
the direct reader validates the claimed row `sender_id` against locally resolved self/peer accounts
and the header's authenticated key role. The server still controls row metadata; the check prevents
relabelling an old self-copy as a peer message (and vice versa) but cannot certify a first directory
key that the users never verified.

Limits, recorded rather than implied:

- **Rows sealed before this change** (envelope version 1) cannot be checked; they open as before.
  This is a limitation of existing history, not of the format.
- **Replay of an unchanged row** is not a client-side attack: the row keeps its primary key, and a
  re-sent payload with the same `client_id` collides on `(sender_id, client_id)` and is rejected by
  the server. What remains possible for a server that fully controls delivery is *withholding* or
  *reordering* messages — invisible to the recipient by nature, and out of scope (Signal-class
  systems share it). Nothing in the client trusts server-supplied ordering for anything but display.

### 2.3.2 The MLS path: atomicity, epoch, and retry invariants

The flow above describes the sealed-envelope path. The MLS group path is the one that can advance a
group's epoch, and it is documented here separately because its safety rests on refusals that a
plausible-looking change can undo: retry a send by encrypting again, trust a durable row, read a page
that made no progress as caught up. The rules below describe intended boundaries, not proof of
end-to-end durability. The outcome-type citation and the receive-side account were rechecked in
AUDIT-440. Other sender line anchors are historical and were not revalidated in that pass; follow
named symbols and inspect current code before relying on them.

- **Serialization happens once, before the fence.** An outgoing MLS message is prepared into an opaque
  native candidate and lands as one of the typed outcomes of `MlsOutgoingCommitResult`
  (`MlsOutgoingMessageSender.kt:309-330`). `Committed` means "it is now legal to submit the exact
  transport", subject to `submit` rechecking the capability and fence. AUDIT-457 also adds a local fork-verdict
  preflight before transport RPCs; this read is not atomic with a later verdict or an in-flight RPC. `ProviderPending` keeps an existing
  outbox envelope from network submission when provider flush or confirmation is incomplete or the
  exact route/fence cannot be established. It is not proof that retrying a flush will succeed, and it
  is not permission to serialize new ciphertext. `LocalCommitUnknown` means the local transaction
  outcome is not established; that caller does not immediately overwrite the outbox from its stale memory view.
- **An unknown RPC result is not permission to serialize new ciphertext.** `submit()` accepts no
  authority but the capability `prepareAndCommit` issues after native commit and status-2 confirmation,
  bound to the RPC kind, the quote and the exact envelope, rechecked against the owner-bound native fence
  immediately before the opaque RPC (`:829-844`). A missing or mismatched capability throws
  `MessageError.ConfirmationUnknown` and the send stops (`:853-867`); it does not re-encrypt. On a
  recovery attempt (`confirmBeforeSubmit`) the exact P03-044 lookup runs first and then *the same*
  idempotent RPC once, to recover the public message projection — in the code's own words, "it is not a
  new encryption attempt and cannot advance the MLS epoch" (`:840-843`).
- **An unknown result revokes the capability rather than renewing it.** When a send is cancelled or
  times out, the fenced capability is removed (`ready.remove(clientMessageId)`) and the timeout surfaces as
  the typed `DeliveryUnknownException` — "never leave a reusable capability behind after a send whose result
  is unknown. Recovery must come back through `prepareAndCommit(existingEnvelope)`, which marks the next
  submission as confirmation-before-resend" (`:1023-1029`). The route back is *the existing envelope*: there
  is no path from an unobserved response to a fresh serialization, by construction rather than by
  convention.
- **A durable row is never proof that provider state was flushed.** Retrying on the row alone is refused
  twice: the transport projection is rebuilt from the row's immutable route and compared byte-for-byte
  before the fence is consulted (`matchesExactTransport`, `:349-352`, `:731-735`), and after a process
  restart only `confirmCommitted(groupId, serializedGroupState)` may authorize the network retry
  (`:391-404`). The accident both prevent is specific and reachable: a server response for a *reused*
  client id being paired with different bytes.
- **One client id owns one staged operation.** Once handed to the pending map, uncertainty retains
  the exact candidate rather than preparing a second MLS message. The native source refuses replay
  or discard after an attempted flush fails; the existing post-fence confirmation remains separate
  and is not a cross-process or crash-safe reconciliation protocol (`:715-718`; `native/mls-core/src/send.rs`).
  Pairing the opaque message with a different RPC kind or quote under the same id returns
  `Refused` rather than reshaping the request for the server to apply (`:386-390`).
- **Security refusals keep their own type.** `GroupUnresolved` and `CredentialChangeBlocked` are distinct
  outcomes so that a caller "must be able to keep the message blocked without re-encrypting it, and must
  not read a security refusal as an ordinary encryption error that resets the prepared plan"
  (`:326-330`, `:333-343`). Likewise a failed native discard "must not be turned into a plaintext or
  legacy retry" (`:816-820`).

On the receiving side the same discipline is about the epoch rather than the candidate:

- **The position is read, never stored.** MLS Commit catch-up starts from `native.currentGroupEpoch`;
  `Unavailable` refuses and `Missing` supplies a zero epoch filter. Its independent sequence cursor is
  in-call state, reset to zero on a new run (`MlsDeviceLifecycleCoordinator.kt:1743-1780`). The P03-051
  gate covers this cursor, not every other acknowledgement or local-storage record.
- **Only an empty page means caught up.** A short nonempty Commit page is not a completion signal;
  a non-increasing sequence, refusal or authenticated divergence stops the loop. An empty page returns
  success only if there is no unresolved rejected candidate (`MlsDeviceLifecycleCoordinator.kt:1781-1854`).
  The DS checks that the submitted epoch equals the *claimed* prior epoch plus one, not that it equals
  the real MLS current epoch. `commit_seq` is DS-assigned within a group; claimed epochs are untrusted
  and clients validate the transition. A bounded page can contain competing claims and more pages may
  be needed (`20270118131700_mls_group_commit_sequence.sql`).
- **Separate message-page and MLS event boundaries.** `KeysetPager` applies a message-list page in a
  local transaction (`KeysetPager.kt:240-246,270-274`); it is not the MLS Commit catch-up loop. That
  loop processes ordered Commit events individually, and earlier events can already be applied when a
  later event fails. No all-or-nothing transaction for an entire MLS Commit page is established here;
  native provider flush atomicity and crash recovery remain open under P04-007 and P04-014/P04-059.

Recorded limits, so the section is not read as more witnessed than it is. `P03-038` (retry after a
process restart returns *the same ciphertext bytes at the same epoch*) is open: the byte-for-byte
comparison above is what the code requires, but no executed restart test has confirmed it end to end.
`KeysetPagerTest` and `MlsDeviceLifecycleCoordinatorCatchUpTest` exercise different paths with test
fixtures; they do not establish page-wide native MLS crash atomicity. `tools/verify-send-receive-invariants.py`
checks selected claims and code patterns, not every line reference or an end-to-end security proof.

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

The key travels **inside the sealed message**, never directly to Storage, so the object is
uploaded with a neutral `application/octet-stream` type and Storage holds ciphertext, not a
plaintext file. If a user is tricked into *verifying* an attacker's substituted first key, that
key's holder can also open the file key inside a subsequently sent message (§2.2). On the reading side the app downloads the ciphertext, opens it into the local copy (or
cache) and only ever keeps
the plaintext file. Consequences worth stating:

- the sender's key is stored with the delivery *before* the first byte is uploaded, and is reused on
  every retry — a key lost after the upload would leave an object nobody can read;
- a file has no streaming URL: playback and image loading go through the decrypted local copy;
- a poster/thumbnail is sealed like any other file;
- encrypted direct-chat polls and their ballots are sealed and tallied on-device (ADR 0056);
  anything else that would leave part of a message readable remains refused.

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
sealed message holds no plaintext content, and **no picture is attached to it** — the push worker
is not given a plaintext poster or photo. This push behavior does not fix a substituted first key
(§2.2). It is enforced where the push is built, not merely where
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

One feature is *turned off* in an encrypted chat because it hands content to the server, and one
is moved to the device:

- **Link previews** — unfurling a URL asks the server to fetch it, so the composer offers none and
  clears a preview it already had;
- **Chat search** — the server matches on `body`, which a sealed row does not have, so no query is
  sent to `search_messages`. The menu entry stays available and searches the opened timeline on
  this device, with its loaded-only scope visible ([ADR 0054](0054-encrypted-chat-device-search.md)).

### 2.7 Offline-first / Room, and what is plaintext on the device

Room stores `ciphertext`, `nonce`, `sender_key_id`, `is_encrypted` alongside the existing content
JSON. Decrypted text is an in-memory cache owned by the chat ViewModel: it is never written back.

That is the whole of the "at rest it is ciphertext" claim, and it is worth being exact about what is
*not* covered by it, because a reader will otherwise assume the device holds nothing readable:

| On the device | Plaintext? | Why | What protects it |
|---|---|---|---|
| Received/sent message content in Room | **No** | The row keeps the ciphertext; the opened content lives in memory only. | AES-256-GCM; the identity key never leaves the device (`§2.5`). |
| Files the device downloaded (photos, video, voice, documents) | **Yes** | Sealed objects are opened into the media directory, because players and image loaders need a real file. | The app sandbox, plus exclusion from platform backups (below). Deleted with the message or from Settings → storage. |
| Composer drafts (`composer_drafts`) | **Yes** | A draft is written on every keystroke, before there is a message to seal; sealing it would only move the key onto the same device. | App sandbox; the row is dropped when the chat is deleted and when the account signs out. |
| The outbox payload of an unsent message (`outbox.content`) | **Yes**, until the send commits | The optimistic copy is what the user sees while it is in flight; sealing it in place would make a failed send unreadable. Cleared as soon as the server row exists. | App sandbox; cleared with the chat and on sign-out. |
| The identity private key (`metadata`, `crypto:e2ee_identity`) | **Yes** | It is what decrypts everything; it has to be readable on the device. | App sandbox, Android Keystore-backed storage if the platform offers it, and **excluded from platform backups** (below). Only export is the password-sealed backup (`§2.8`). |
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

`BackupKeysUseCase` exports the identity bundle (the identity key pair, JSON), seals it on the
device with PBKDF2-SHA256(600 000) → AES-256-GCM under the user's backup password, and stores the
ciphertext in `key_backups`. `RestoreKeysUseCase` opens it, installs the identity and re-publishes
the public key. The password is never stored, never sent and never logged: a wrong password simply
fails the GCM tag check. Losing the password loses the history — the UI says so before the user
picks one.

Both halves live in the profile's security section as **glass sheets**, not as full-screen forms
(`KeyBackupSheet`, `KeyRestoreSheet`): the same disc header, design-system password fields with
show/hide and autofill hints, a raised notice card, and one primary action that carries a loading
state. Two things the sheets say that a form usually does not: the consequence of losing the
password sits directly above the button that commits to it, and the restore states that it
*replaces* the key this device holds, so messages sealed for the current key will not open with the
restored one. Both refuse to dismiss while their work is in flight, and a failure is reported on the
sheet rather than in a toast that would outlive it.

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

What the export deliberately does not contain is a decrypted history: a legitimate recovery needs
the device identity key or the backup password (neither is included in the plaintext export), and
adding a decrypted copy would leave it unguarded. This is not a guarantee against a directory
attacker that substituted a first key and received content sealed for it (§2.2).

### 2.10 The chat list shows what a sealed message says

A sealed row has no `body`, so the list's own RPC (`get_my_conversations`) had nothing to preview and
the row honestly said "encrypted message" — a fact, not a feature: a chat list that cannot show the
last line is not usable. The preview is therefore opened on the device:

- the list RPC returns the newest message's `ciphertext`, `nonce` and `sender_key_id` next to the
  columns it already returned (they are `null` for a plaintext row). The RPC stays `security
  invoker`, so `messages` RLS still decides who may read that ciphertext. The server hands the
  addressee ciphertext; a server/directory adversary that substituted the first peer key may
  also be able to decrypt it (§2.2);
- `SealedPreviewOpener` opens it with the same `decryptSession` and peer key pin as the timeline.
  The list's displayed peer account must also equal the locally pinned account. A ciphertext
  sealed by a different key or attributed to the wrong sender/profile is *not* shown, nor is one
  whose peer cannot be resolved (an authenticated own copy remains readable after the peer pin
  is temporarily unavailable);
- the opened content fills in the preview — text or caption, and for media the file name, the
  duration and the number of attachments, which the server does not have for a sealed message;
- the opened direct preview never leaves memory: a bounded per-account cache includes conversation,
  sender id and the **complete** ciphertext envelope (ciphertext, nonce, key id), and the current
  peer pin/role is checked before every cache hit. A modified sender label or nonce cannot reuse
  cached plaintext. Group previews re-verify their signature and epoch on every read. The cached
  conversation stores `last_message_ciphertext` / `_nonce` / `_sender_key_id` /
  `_is_encrypted` — never a plaintext preview, exactly like the sealed messages themselves
  (§2.7). A preview that cannot be opened (no identity yet, key still being fetched, a corrupt
  row) still renders as the "encrypted message" label, which is now the fallback rather than the
  normal state.

Group chats use the signed sender-key path instead of a direct peer pin; their sealed list
previews follow the same in-memory/fail-closed rule (ADR 0057).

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
  link previews are switched off in an encrypted chat, and message search runs on the device
  rather than asking the server to match ciphertext (§2.6, ADR 0054).
- Sending in a direct E2EE conversation can fail visibly (`VerificationRequired`,
  `KeyChangedDuringSend` or `EncryptionFailed`) where plaintext sending would not: missing or
  changed peer key, an explicitly rejected number, or content that cannot be sealed. First-contact
  comparison is optional when the pinned key is healthy.
- Media in an E2EE conversation costs one download per file per device before it renders: the
  object cannot be streamed, and the plain copy is what the UI is handed.

## 4. Open items

- **First-contact policy and independent review (F07):** Product chose *encrypted first send
  with an unverified TOFU key* for direct chats; QR/number comparison remains optional for first
  contact and required after changes or reported mismatches. Local guards and negative/restart
  tests cover the first key, pending rotations,
  outbox idempotency and direct-row attribution; this is **not** independent security sign-off.
  Run the cross-platform suites and two-device tests (§4.1), review the UI/copy/accessibility and
  obtain an external AppSec/cryptography assessment before stronger identity/confidentiality
  claims. The server still provides the first key, and users must compare with the real peer, not
  a code supplied by the server or through this chat.
- **Failure to persist a new chat's E2EE designation:** creation now returns an error rather than
  opening a plaintext composer; the current process also remembers the designation on write
  failure. If the server created the row but local persistence failed, a later process can lose
  that session-only marker and treat a subsequently listed chat as legacy plaintext. Before a
  release claiming all new direct chats are always encrypted, give the designation a durable
  fail-closed source (or remove the legacy plaintext fallback), then test crash/restart and
  recovery from local storage failures. No in-memory guard establishes a post-restart guarantee.
- **Trust revocation edge cases:** a successfully stored mismatch remains blocked across restarts.
  If a local key-store write fails, the refusal survives only this process; if the process then
  restarts, an earlier persisted trust record could be reused. If a server row conflicts with the
  locally pinned peer account, `reportMismatch` cannot know which account's record to revoke: sends
  fail while the conflict remains, but an earlier record could be reused if it later disappears.
  Durable fail-closed handling for these two failures remains necessary before an unconditional
  cross-restart claim.
- **Authenticated row attribution beyond direct chat:** direct E2EE checks the server row's claimed
  `sender_id` against local participants and the cryptographic self/peer role. Older group flows
  use their separate epoch signatures (ADR 0057). The server-authored metadata is not a proof of
  real-world identity; an independent first-key comparison is still needed to authenticate the
  peer, even though it is optional before sending.
- **Post-compromise security**: a per-conversation symmetric ratchet on top of the current
  construction, with persisted chain keys, if the history-replay constraint can be solved.
- **Multi-device E2EE**: the current accepted direction is ADR 0052 (explicit QR linking that transfers the shared account identity inside a ciphertext-only relay). Linked installations can decrypt the account's encrypted history; revoking a login session cannot erase an identity-key copy already transferred. The independent-key/fan-out proposal in ADR 0051 is superseded, and key-backup restore remains distinct from device linking.
- **Streaming sealed media**: the sealed object is downloaded whole before it plays; range requests
  over a chunked AEAD would need a chunk index and a per-chunk URL.
- **Group chats**: group epoch keys/signatures use the separate design in ADR 0057. The direct-chat
  *TOFU first-send* gate in this ADR is not a claim that group membership or sender identity has
  the same out-of-band verification policy; audit group downgrade and member verification on their
  own terms.
- **Full-history encrypted search**: the current device search covers the opened timeline only
  (ADR 0054). Searching older history without sending the query to the server would need a
  device-side ciphertext scan/index and a clear cost/coverage contract.
- **Security sign-off** by security-architect and security-appsec-engineer before merge to `main`.

### 4.1 F07 verification gate

- Run `./gradlew :core:crypto:jvmTest :core:domain:jvmTest :core:data:jvmTest
  :feature:chat:impl:jvmTest` and Android/iOS suites on equipped machines. These tests must cover
  substituted/missing keys, full-number and QR mismatches, stale candidate rejection, trust across
  restarts, role-relabelled rows, preview cache tampering, failed media preflight, fresh directory
  rotation, failed designation writes/restarts, and an attempted outbox client id after process
  death. This workspace lacks a JDK/Gradle toolchain; source inspection and XML/Python tests are
  **not** Kotlin test execution.
- On two real devices, compare the complete number in person or over an independently trusted
  call. Confirm that untouched first-contact chats show the same calm E2EE indicator despite
  different local trust histories, send without QR, and offer optional comparison in Security.
  A rotation or explicit mismatch shows an exception and cannot be accepted by tapping through;
  repeat mismatch and candidate-race cases with scanners on both mobile platforms. Desktop uses
  manual first-contact attestation and full-number entry only for an exception (ADR 0060).
- Confirm on devices that missing first keys preserve drafts, send nothing and explain retry;
  healthy first pins send ciphertext before optional comparison. Reporting a mismatch or rotation
  blocks another send until the peer's *new* number is independently compared. Obtain independent
  AppSec and cryptography sign-off; until then, only the conditional claims in §2.1–2.2 are
  permitted.
