# ADR 0052: Shared-key QR device linking for E2EE history

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.


- **Status:** Accepted; implementation in progress, not validated on staging or real devices
- **Proposed replacement:** [ADR 0065](0065-identity-trust-and-recovery-separation.md) (Proposed, 2026-11-12). **Not in force.** This ADR remains the accepted model until the owner approves that one.
- **Date:** 2026-10-28
- **Supersedes:** The per-device fan-out direction in ADR 0051; does not supersede the E2EE primitive and limitations documented by ADR 0048.
- **Review:** [Four-perspective multi-device review](../reviews/2026-10-27-e2ee-multi-device-review.md)
- **Future direction:** [ADR 0058](0058-protocol-first-automatic-e2ee.md) proposes a reviewed pre-release replacement with independent per-device keys. No production ciphertext history needs migrating before first release; any disposal of development/test data needs separate authorization. Until replacement, a linked device cannot be independently cryptographically revoked.

## Context

MetoChat's E2EE identity is currently generated per installation. Existing iPhone messages are sealed to the iPhone's public key and its sending self-copy. Signing into Desktop creates a different identity; Desktop does not get the iPhone's private key and therefore cannot open those ciphertexts. This is expected cryptographic behavior, not a server-side display bug. The server must never receive plaintext or a private key.

A user may explicitly accept sharing one account identity key between installations if it makes the account's existing and future E2EE history readable. That is the smallest compatible protocol change; it is different from per-device key fan-out.

## Decision

A signed-in installation can link another signed-in installation by QR. The current account identity bundle is encrypted on the source installation to a newly generated public key on the target. An authenticated Supabase RPC relays only the resulting AEAD ciphertext. The target consumes it once, decrypts it with its installation key, then installs the shared account key pair while retaining a distinct installation id.

The existing message format and recipient-key model remain unchanged. Both linked installations use the same account public/private key, so existing ciphertext addressed to that identity and future messages use the same key material. No server-side plaintext history transfer or per-device fan-out is introduced.

## Flow and security boundaries

1. The target creates a 32-byte random one-time token and a public P-256 key pair. Its QR contains the opaque request id, token, target public key, and protocol version.
2. Supabase binds the request to `auth.uid()`, hashes the token, limits outstanding requests, and sets a three-minute expiry. Direct table access has no client policy; only authenticated owner-checked RPCs are granted.
3. The source scans the QR and must explicitly confirm **Share account key**. It exports the existing identity bundle locally and seals it to the target public key using the existing authenticated `CryptoPlatform.encryptSession` protocol.
4. The source sends only ciphertext, nonce, and sender key id. Supabase never accepts the plaintext key bundle. A transaction allows one completion and one target consume.
5. The target waits for the one-use envelope, verifies/decrypts it locally, installs the same account public/private key with a fresh local device id, and republishes the key directory entry.
6. The QR request is short-lived and one-use. Closing the target cancels the local wait; abandoned server rows are pruned after expiry.

The QR is a locator, not sufficient authorization: the source is authenticated to the same account and presents a second explicit confirmation before transmitting the key. The token is never used as a standalone API authorization; each RPC also checks the current account id.

## User-visible limitations and warnings

- A linked installation receives the account's full-history identity key and can decrypt the account's encrypted message history, including ciphertext downloaded later.
- Signing out or revoking that installation's login session stops authenticated server access, but cannot erase a private-key copy already transferred to that installation or plaintext/history it has already obtained.
- The target's pre-link ciphertext encrypted only to its previous, now-replaced installation key may no longer be readable there. Users should link a new Desktop before sending E2EE messages from that installation.
- Sharing an identity means no independent cryptographic revocation per installation. If users require independent keys later, that requires the larger per-device envelope/fan-out and history-resealing architecture deferred in ADR 0051.
- The existing static-ephemeral message construction's lack of post-compromise healing remains unchanged (ADR 0048).

## Consequences

**Benefits**

- Existing iPhone E2EE history becomes cryptographically readable on an explicitly linked Desktop without changing stored message rows or uploading plaintext.
- Future messages remain compatible with the current single-key E2EE path on either linked installation.
- The implementation uses the existing crypto, QR encoder, scanner, and signed-in device infrastructure rather than a new fan-out protocol.

**Costs and follow-up**

- The private identity key is intentionally shared across linked devices; session revocation is not key revocation.
- QR spoofing remains a social-engineering risk. The source-side confirmation and prominent key-sharing warning are required; do not auto-send immediately on scan.
- The RPC migration must be applied and verified on staging. Database atomicity, expiry/replay, wrong-account requests, target import, device-key publication, cross-platform compilation, and real-device message readability must be tested before calling the symptom resolved.
- The design is not a substitute for independent per-device keys, multi-device fan-out, or a ratchet.
