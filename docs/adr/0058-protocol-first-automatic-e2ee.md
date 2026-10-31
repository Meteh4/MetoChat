# ADR 0058: Protocol-first migration to automatic E2EE

- **Status:** Proposed architecture; product direction selected 2026-10-31. No protocol library, migration, rollout, or security sign-off has been approved yet.
- **Current behavior:** ADR 0048's `verify_before_send` and ADR 0052's shared-account-key linking remain in force until the replacement has passed the gates below. This ADR must not be interpreted as permission to bypass them.
- **Scope:** Android, iOS, Desktop, direct chats, groups, media, edits, polls, outbox, search, previews, backup/recovery, and linked devices.
- **Supersession at cutover, not today:** The target user journey replaces mandatory first-message safety-number verification. A reviewed per-device protocol may also replace ADR 0052's shared-key linking; its existing ciphertext and recovery behavior need an explicit migration plan first.

## Problem and product decision

A mandatory QR/32-character safety-number comparison before a first direct message is not the intended
everyday product experience. It was chosen as a conservative response to the server's unauthenticated
*first* device-key answer, but it makes the user operate the protocol. Simplifying only the dialog
would leave the current stateless P-256 construction, identity-key-as-history-master-secret,
non-independent linked-device keys, and plaintext legacy conversations unchanged (ADR 0048 §§2.1–2.3,
ADR 0052). The group cutover is a separate guarded operation (ADR 0057); the existence of sender-key
code does not prove that every group is encrypted.

**Selected order:** build, integrate, and validate a reviewed protocol first; change the everyday UI
only when the new send/receive paths and downgrade protections work on all targets. Do not claim
WhatsApp wire compatibility or perfect security. The target is a comparably unobtrusive *user journey*
and independently reviewed security properties, not a claim that the present scheme is equivalent.

### Target user journey (not shipped yet)

1. New eligible direct chats and groups encrypt new content by default. A user opens a chat and sends
   normally; no per-chat QR scan, security-number entry, or mandatory setup on first send. A peer
   whose key cannot be obtained must still get a clear failure, never plaintext fallback.
2. Key setup, routine session ratcheting, device fan-out, and background delivery are automatic. The
   safety number / QR remains in conversation information for **optional** independent verification;
   an unchecked server key must never be labelled *identity verified*. An encrypted lock is about
   content encryption, not proof of a real-world person.
3. Any unexpected identity or device-list change must stop affected sends until it is safely resolved;
   it cannot silently replace a peer key or route an already-attempted message to a new key. Show one
   understandable exceptional warning or a retry state, not a prompt on every normal send. Automatic
   approval of a malicious first key is **not** solved by removing a dialog; stronger first-contact
   claims need an independently verifiable transparency/audit design.
4. Adding a new installation may require a one-time device-link/recovery action. That is not a step
   for each conversation. Revoking a device must have a documented cryptographic meaning; signing out
   cannot erase ciphertext or private keys already copied to another device.
5. A message written in plaintext by an older build cannot become private retroactively. Historical
   plaintext must stay distinguishable; after a conversation is upgraded, *new* messages must be E2EE
   and old clients must be refused by the server. The interface must not imply that the whole history
   was encrypted.

**Non-negotiable:** no change to today's `verify_before_send` gate, no silent key acceptance, no
group-enable flag change, and no "all chats encrypted" copy until the replacement and rollout have
passed their gates. Optional verification at the target UX stage is a deliberate relaxation of
first-contact *identity assurance*, not a cryptographic substitute for it.

## Library and feasibility gate (no dependency selected)

| Candidate | Verified upstream fact | Decision still needed |
| --- | --- | --- |
| [Signal libsignal](https://github.com/signalapp/libsignal) | Rust protocol implementation with Java/Swift APIs and Double Ratchet; upstream says external use is unsupported and APIs/bridges may change. Repository license is **AGPL-3.0**. | Legal review for this private, presently unlicensed application and its distribution model; Android, iOS and Desktop packaging/maintenance proof. Do not vendor or ship it on an assumed license interpretation. |
| [OpenMLS](https://github.com/openmls/openmls) | MIT-licensed Rust implementation of MLS (RFC 9420). Android and iOS targets are built but not tested in upstream CI; its README does not provide the Java/Swift/Compose bindings this project needs. | A native interop and persistent-state proof on all targets. MLS is **not** WhatsApp's Signal/Double-Ratchet wire protocol; suitability for both direct chats and groups, audit scope, and lifecycle semantics require review. |

Sources: the two upstream repository READMEs and GitHub license metadata as checked on 2026-10-31.
These are candidates, **not** approved integrations. Before selecting either (or another reviewed
implementation), produce a small Android↔iOS↔Desktop ciphertext interoperability spike, a documented
license decision, and an upstream maintenance/support assessment. An independent security review of
the *application's use* of the selected library is required before cutover. Do not write another
home-grown ratchet to avoid these gates. If no candidate passes, pause the UX switch instead of
weakening existing guarantees.

## Replacement architecture requirements

- **Versioned, fail-closed transport.** The server and Room must distinguish old static-ephemeral rows
  from new protocol rows without guessing from their contents. Add *new* SQL migrations; do not
  rewrite applied history. A new-protocol conversation has a server-enforced minimum send version:
  legacy/unknown clients cannot write plaintext or reinterpret new ciphertext as old ciphertext.
  Version/recipient/epoch are authenticated inside the envelope. A missing, unsupported, or
  conflicting version is an error, never plaintext or legacy fallback.
- **Device and identity directory.** Publish authenticated per-device keys and asynchronous
  session-establishment material with expiry, uniqueness, single-use rules where applicable, and
  owner/participant-scoped access. Device-list changes and revocations need replay protection and an
  independent-verification story; Supabase is a transport, not a trusted issuer of a person's
  identity. Choose the multi-device key model explicitly, including a migration away from the
  shared-key limitation of ADR 0052 if independent device revocation is required.
- **Durable stateful sessions.** Persist ratchet/session, identity, skipped-message-key and replay
  state with crash consistency, out-of-order delivery, bounded retention and encrypted backups where
  appropriate. History re-reading must use deliberately retained, bounded keys rather than relying on
  the static identity to reconstruct every old message. Test restore/rollback and key loss before
  exposing any promise of full-history recovery.
- **Transactional send and outbox.** Atomic session-state and outbox updates must freeze the recipient
  device set, key identities, protocol version, message id, ciphertext and media-key envelopes before
  an RPC can be attempted. A retry reuses that exact committed ciphertext; a changed
  recipient/device/epoch must not retarget an already-attempted client id. Failed persistence and
  process death fail closed, including before media upload.
- **Groups.** Authenticate the membership snapshot, enforce epoch rotation on adds/removals, sign or
  otherwise authenticate senders, fan out to all entitled devices, and reject missing member keys. An
  old client or a direct-message RPC cannot bypass a group cutover. Do not flip `group_e2ee_enabled`
  until staged server acceptance and rollback have been exercised.
- **Every content surface.** Seal text, replies, edits, forwards, ballots, attachments and their file
  keys before upload; keep notifications, chat-list previews, local search and DSAR export on the
  appropriate ciphertext/local-decryption path. Server metadata (participants, time, routing, some
  kind hints) remains visible and must be described honestly.

## Delivery stages and release gates

1. **Architecture/feasibility:** approve the protocol library and license; cross-target build/interop
   spike; threat model including first contact, a malicious directory, device compromise and recovery;
   agree to explicit historical plaintext and multi-device semantics. No production encryption switch.
2. **Parallel protocol implementation:** add versioned device directory, session persistence,
   transport, and server rejection rules *behind a disabled capability*. Preserve old-row reading.
   Write independent security tests and deliberately interrupted database/outbox/restart tests. No
   plaintext dual-write of new content and no client-only feature flag that lets the server accept a
   downgrade.
3. **Two-device + group validation:** Android/iOS/Desktop encrypt/decrypt vectors; asynchronous first
   send; simultaneous sends; skipped/out-of-order messages; offline/restart/restore; key rotation
   during media upload and an RPC retry; linked-device enrollment/revocation; group add/remove during
   sends; malicious/replayed deliveries; SQL/RLS and old-client downgrade tests on a disposable
   Supabase project.
4. **Controlled cutover:** enable new conversations only after both client and server versions are
   compatible. Plan how each legacy direct/group conversation gets a visible boundary between old
   plaintext and new ciphertext; do not label old history encrypted. Rollback must stop sends or
   restore the compatible encrypted protocol, never fall back to plaintext.
5. **UX switch and security sign-off:** only now remove the mandatory first-send QR gate and
   consolidate normal security UI into an unobtrusive indicator plus optional code comparison and
   exceptional key-change warning. Test actual people on physical devices, accessibility,
   support/recovery copy and all targets. Independent AppSec/cryptography approval is required before
   an equivalence-level security claim.

**Evidence required for each gate:** the exact commit, library/version/license decision, automated
test output, staging migration/RLS results, physical-device matrix and reviewer verdict. Passing
`:core:data:jvmTest` verifies neither the new protocol nor a real-device rollout.
