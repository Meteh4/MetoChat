# ADR 0051: E2EE Multi-device Pairing, History Transfer, and Fan-out

- **Status:** Accepted direction; implementation pending
- **Date:** 2026-10-27
- **Supersedes:** ADR 0048 §2.2's one-device assumption and the shared-account-key linking shortcut added during the 2026-10-27 implementation attempt.
- **Reviewed by:** Senior UI Designer, Senior UX Designer, Senior Compose Multiplatform Developer, Senior Kotlin/Security Developer (`docs/reviews/2026-10-27-e2ee-multi-device-review.md`).

## Context

MetoChat currently creates a P-256 identity per installation. An encrypted message is sealed to one remote device key and carries a sender self-copy for the sending installation. This is why an iPhone can open its own sent messages while a newly signed-in Desktop sees only an encrypted placeholder: it has neither the iPhone's private key nor an envelope addressed to its own key.

A password-protected key backup can recover a key after reinstall. Copying that same long-lived identity onto another live installation can make the history readable, but it couples all installations to one full-history secret and does not provide independent device revocation or per-device delivery. It is not the requested linked-device design and must not be advertised as such.

The server must continue to see ciphertext only. A new device needs an explicit authorization and a history-transfer path; simply fetching rows from Supabase cannot decrypt them.

## Decision

Implement a **linked-device system with an independent identity key per installation**, an explicit QR pairing/approval flow, encrypted history re-sealing from an already authorized device, and per-device ciphertext fan-out for future messages.

### Pairing

- The target installation creates an ephemeral, short-lived pairing request and displays a QR. The request is bound to the authenticated account and target's ephemeral public key; a QR locator alone is not authorization.
- An existing device scans and explicitly approves the target. The two installations authenticate the transfer and establish an AEAD-protected channel. A one-use server relay may carry the channel ciphertext but never a private key or plaintext.
- Pairing requests expire, are single-use, are rate-limited, and are scoped to the current auth session. A changed account/session invalidates the request.

### History transfer

- The authorized source fetches its history, decrypts locally, and re-seals content for the target's independent public key. The target stores only ciphertext in Room. Transfer is paginated, bounded, resumable, and idempotent.
- Attachments remain encrypted in Storage; file keys are included only inside the target-addressed message envelope. No plaintext media or body is uploaded as part of transfer.
- Old v1 rows remain readable on devices that already own their key. A new device opens them only after successful source-device transfer; no server-side plaintext fallback is allowed.

### Future delivery

- The sender fetches the active recipient device key set and the sender account's own active device key set.
- The client seals an envelope for each authorized recipient device and each other sender device. The server stores/relays the bounded ciphertext set; each installation accepts only the envelope addressed to its own key.
- Retries reuse the exact outbox ciphertext. Edits create fresh envelopes for the same active device set; deletion removes all associated envelopes and media keys.
- Device revocation must remove that key from future fan-out. The list of keys used for fan-out must exclude revoked sessions and stale installations.

### Trust and limitations

- Each installation has an independent device key and an explicit linked-device authorization. A changed device key is not silently trusted merely because the server returned it.
- Revoke stops future server delivery but cannot erase history or a private key already copied to a device that is offline or compromised.
- This decision defines the product behavior and a per-device envelope architecture; it does not claim to reproduce WhatsApp's proprietary protocol. ADR 0048's static-ephemeral v1 primitive remains subject to its documented lack of post-compromise healing. Ratchet adoption is a separate, security-reviewed decision.

## Data and migration outline

A follow-up migration must:

1. Add an owner-scoped, short-lived pairing request/relay with atomic single-use consume and explicit size/expiry bounds.
2. Add active device-key enumeration and a trustworthy revocation/session binding; current `get_peer_device_key` returns one newest key and is insufficient.
3. Add recipient-device envelopes and transfer checkpoints, or an equivalent versioned bounded representation, without exposing plaintext through RPCs or RLS.
4. Update send, edit, delete, pagination, conversation previews, push previews, local mapping/cache, DSAR export, and account deletion so no path silently drops a recipient envelope.
5. Preserve reads of existing v1 messages and publish the correct E2EE version on every encrypted row.

All `security definer` RPCs use `set search_path = ''`, derive the owner from `auth.uid()`, validate participation/session ownership, enforce payload limits, and grant execution only to `authenticated`.

## Consequences

**Positive**

- A linked installation can open old history after the source device transfers it and can open future messages without sharing another installation's private key.
- Each destination receives only its own envelope; future delivery can stop when a device is revoked.
- The user experience matches the expected platform-independent behavior: iPhone, Android, and Desktop all show the same authorized conversation history.

**Negative / cost**

- This is a cross-layer protocol and storage migration, not a UI-only enhancement. It must not be called complete until the four-role review's Definition of Done passes on devices and staging Supabase.
- History transfer can be long and must account for pagination, partial retries, media, and storage limits.
- Public-key changes, session revocation, and all read/preview/edit paths become more complex. Tests must cover both legacy v1 and the new envelope version.
