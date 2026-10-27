# E2EE Multi-device Review — WhatsApp-like Linked Devices

- **Date:** 2026-10-27
- **Scope:** Make an iPhone-authored encrypted history readable on an explicitly linked Desktop/Android/iOS installation, and deliver future E2EE messages to every linked installation without giving the server plaintext.
- **Review lenses:** Senior UI Designer, Senior UX Designer, Senior Compose Multiplatform Developer, Senior Kotlin/Security Developer.
- **Decision:** The current single-key-per-account shortcut and password-backup restore are not the requested multi-device feature. Implement a distinct key per installation, QR-authorized history transfer, and per-device ciphertext delivery. Do not label password restoration as device linking.

## Current failure, stated plainly

The iPhone and Desktop create different P-256 identities. A message row contains one ciphertext for the recipient's current key and a sender self-copy for the sending installation. The iPhone can open its local self-copy; Desktop has neither that private key nor an envelope addressed to its own key, so it correctly shows the encrypted placeholder. Supabase cannot repair this: it must never receive plaintext or private identity keys.

The already-shipped key-backup flow is recovery for a reinstall, not device pairing. Copying its private identity onto another live installation can make old rows open, but it is a shared-key shortcut: a session revoke cannot erase the copied key, and it does not model independent device keys. That is explicitly rejected for the requested product behavior.

## 1. Senior UI Designer

### Findings

- “Encrypted message” is technically honest but, without an explanation/action, looks like a rendering defect. Keep the sealed placeholder for genuinely unavailable keys, and explain a new installation's state in the Devices/E2EE setup UI rather than turning each bubble into a warning.
- Device linking belongs with **Profile → Security → Devices**, beside the existing signed-in-session inventory. It should use the existing MetoChat visual language (`MetoDisclosureRow`, `MetoGlassModalBottomSheet`, `MetoAlertDialog`, `MetoQrCode`) and must not introduce a bespoke Material dialog or camera preview.
- The linking UI must distinguish a QR being displayed, a phone authorization received, history transfer in progress, successful completion, expiry, and failure. A spinner alone cannot explain a large history transfer.

### Design decision

Desktop presents one short-lived QR and a clear waiting state. Mobile scans it using the existing platform scanner. The QR is a pairing request, not an invitation URL and not a portable key backup. Show the target device's reported name/platform before approval; after approval, show a transfer progress state and a completion result. The primary action is disabled while a transfer is committing; cancel/expiry remains available where safe.

## 2. Senior UX Designer

### Happy path

1. On Desktop, the signed-in user chooses **Link a device**. The app creates a short-lived, single-use pairing request and displays its QR.
2. On iPhone, the user opens **Profile → Security → Devices → Link a device**, scans the QR, and sees the target device identity and a confirmation that its history will become readable there.
3. After explicit approval, the devices establish an authenticated encrypted transfer. The iPhone transfers the decryptable history by re-sealing content for the Desktop's device key; the server relays ciphertext only.
4. Desktop verifies and installs only envelopes addressed to its own device key, catches up the conversation timeline, and reports completion. New messages are subsequently sealed for all active devices.
5. Both installations show the new device in the existing session list. The user can revoke its login; that stops future delivery but cannot erase plaintext already viewed or keys already copied.

### Required edge states

- QR/request expired or already consumed; retry creates a new request, never reuses the token.
- Camera permission denied/unavailable/cancelled; use the existing `QrCodeScanner` callback contract.
- Source offline, target offline, account/session changed, wrong account, bad MAC/tag, partial history, or transfer cancellation.
- No history exists; complete without a fake progress delay.
- A transfer interrupted after some pages; resume idempotently by stable message cursor/envelope id, without duplicating messages or leaving partially accepted keys trusted.
- Destructive sign-out/revoke semantics remain honest: server-side revoke cannot remotely wipe a device that is offline.

## 3. Senior Compose Multiplatform Developer

### Architecture constraints

- Keep presentation in `feature:profile:impl`; feature modules must not depend on `core:data` or `core:network` (R-MOD-3).
- Expose pairing and transfer through `core:domain` use cases/repository ports. Put Supabase DTO/RPC code in `core:network`, persistence/crypto orchestration in `core:data`, and platform scanning behind the existing `QrCodeScanner` port.
- Desktop needs QR **display**, not a camera API. Android/iOS keep their current scanner implementations; no new platform-specific Compose screen or camera permission is justified.
- Use an MVI state/effect contract with stable state for QR expiry, authorization, progress, and failure. Collect effects with the existing `ObserveAsEvents` convention. Heavy PBKDF/ECDH and history re-sealing run off the UI dispatcher; progress is throttled and cancellation is structured.
- QR payloads must be bounded and encoded with the common QR encoder; never put user IDs, plaintext, or reusable private-key material in a QR.

### Performance and offline

History is paginated. Do not load an entire conversation/account into Compose state or heap. Transfer per page with a cursor and bounded batches; persist transfer progress as ciphertext-only metadata. Cancel work when the user cancels or the owning session changes. Respect existing offline-first message caches and use the server's answer as the commit point.

## 4. Senior Kotlin / Security Developer

### Protocol requirements

- One independent identity key pair per installation. Device directory lookup must return **all active** peer device keys and the sender's own other-device keys; a single “newest key” is insufficient.
- Seal one recipient envelope per active receiving device, including the sender's other devices. Keep the existing idempotent `client_id` behavior: retries reuse the exact persisted ciphertext bundle, never generate a new envelope for the same outbox row.
- Store envelopes as explicit recipient-device ciphertext (or a versioned, bounded bundle) and bind each envelope to conversation id, message id/client id, sender device key id, and recipient device key id in authenticated data. Reject unknown versions and mismatched bindings; never guess a recipient envelope.
- Pairing authorization is account- and session-scoped, one-use, short-lived, and rate-limited. A QR token is a public locator, not a bearer authorization by itself. The source installation must authenticate the response and the target must prove possession of the QR's ephemeral private key.
- The relay stores only AEAD ciphertext. The source decrypts historical rows locally and re-seals the history envelope for the new public key. Sealed media keys travel only inside those envelopes; encrypted Storage objects remain unchanged.
- Device revocation must also make that device key ineligible for future fan-out. Bind directory records to the signed-in device session or provide an owner-authorized key revocation path; do not merely leave stale public keys in the fan-out set.
- The current static-ephemeral protocol has no post-compromise healing. This review does not claim WhatsApp's proprietary protocol or Signal's ratchet. The user-visible behavior can be matched, but the protocol's remaining limitations must stay documented. Replacing the cipher suite/ratchet is a separate security-reviewed ADR.

### Migration and compatibility

- Preserve reads of existing v1 single-recipient rows. A newly linked device will not be able to open old v1 rows until the source transfers/re-seals them; never make the server fall back to plaintext.
- Add migrations/RPCs for pairing state, device-key enumeration/revocation, and recipient envelopes/history-transfer checkpoints. Keep all definer RPCs owner-scoped, with `search_path = ''`, explicit grants, payload bounds, and concurrency-safe single-use consumption.
- Update DSAR export/delete, delete-for-everyone, edits, push preview, conversation previews, Room mapping, offline outbox, media/gallery/starred/forward flows, and tests. A protocol change is incomplete if it only changes the chat bubble.

## Definition of done

- A real iPhone→Desktop linking test opens the five already-sent messages on Desktop while the iPhone remains able to read them.
- Messages sent after linking open on both installations; the ciphertext has an envelope addressed to each active recipient device and each sender device.
- Revoke Desktop: it receives no future envelopes after revocation; the UI states that already delivered history cannot be erased remotely.
- QR expiry/replay, wrong account, tampering, partial transfer/retry, offline source/target, account switch, and bounded pagination are tested.
- Android, iOS and Desktop compile; SQL migration/RPC checks pass on a staging Supabase project; all existing E2EE interoperability and regression tests remain green.
- The UI follows PROJECT_RULES (English resources, MVI, design-system components, no UI→data/network dependency) and the relevant ADR/review is updated.

## Reviewer verdict

**Approve the direction; do not ship the prior shared-identity shortcut as “WhatsApp-like linking.”** This is a cross-layer security feature, not a one-line key restore. The implementation should be delivered only when the Definition of Done above is met. In particular, a QR screen without history re-sealing and future per-device fan-out would leave the reported bug only partially fixed.
