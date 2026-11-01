# ADR 0058: Protocol-first pre-release replacement for automatic E2EE

- **Status:** Proposed architecture; product direction selected 2026-10-31 and clarified before launch. No protocol library, release, or security sign-off has been approved yet.
- **License direction:** Preserve the option to keep MetoChat closed-source. Use a reviewed, permissively licensed protocol library; do not add AGPL/copyleft code without a new explicit decision and legal review. OpenMLS is a candidate, not an approved integration.
- **Release contract:** MetoChat is not publicly released. There are no production legacy groups to migrate. At first public release, every direct chat and group must encrypt all user-generated content end-to-end by default; no plaintext conversation mode is offered.
- **Current behavior:** ADR 0048's `verify_before_send` and ADR 0052's shared-account-key linking remain in force in pre-release builds until the replacement has passed the gates below. This ADR must not be interpreted as permission to bypass them today.
- **Scope:** Android, iOS, Desktop, direct chats, groups, media, edits, polls, outbox, search, previews, backup/recovery, and linked devices.
- **Supersession at cutover, not today:** The target user journey replaces mandatory first-message safety-number verification. A reviewed per-device protocol may replace ADR 0052's shared-key linking. Pre-release test data is not a production migration obligation; any cleanup/reset requires separate explicit authorization and is **not** part of this ADR's implementation.

## Problem and product decision

A mandatory QR/32-character safety-number comparison before a first direct message is not the intended
everyday product experience. It was chosen as a conservative response to the server's unauthenticated
*first* device-key answer, but it makes the user operate the protocol. Simplifying only the dialog
would leave the current stateless P-256 construction, identity-key-as-history-master-secret,
non-independent linked-device keys, and pre-release plaintext code paths unchanged (ADR 0048
§§2.1–2.3, ADR 0052). Group encryption is not yet enabled across the app (ADR 0057); the existence
of sender-key code does not prove that every group is encrypted.

**Selected order:** build, integrate, and validate a reviewed protocol first; change the everyday UI
only when the new send/receive paths and downgrade protections work on all targets. Do not claim
WhatsApp wire compatibility or perfect security. The target is a comparably unobtrusive *user journey*
and independently reviewed security properties, not a claim that the present scheme is equivalent.

### Target user journey (not shipped yet)

1. Every direct chat and group offered at first public release encrypts all user-generated content
   by default. A user opens a chat and sends normally; no per-chat QR scan, security-number entry,
   or mandatory setup on first send. If recipient keys are unavailable, sending stops clearly;
   plaintext is never a fallback.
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
5. Pre-release plaintext test messages cannot become private retroactively, but there is no
   production history to preserve. Before launch, remove or explicitly dispose of non-E2EE test
   conversations/data with separate approval; do not present them as encrypted or ship a dual-mode
   history reader. Previously installed test clients must update or be refused by the server.

**Non-negotiable:** no change to today's `verify_before_send` gate, no silent key acceptance, no
group-enable flag change, and no "all chats encrypted" copy until the replacement and rollout have
passed their gates. Optional verification at the target UX stage is a deliberate relaxation of
first-contact *identity assurance*, not a cryptographic substitute for it.

## Library and feasibility gate (no dependency selected)

| Candidate | Verified upstream fact | Decision still needed |
| --- | --- | --- |
| [Signal libsignal](https://github.com/signalapp/libsignal) | Rust protocol implementation with Java/Swift APIs and Double Ratchet; upstream says external use is unsupported and APIs/bridges may change. Repository license is **AGPL-3.0**. | **Excluded under the selected permissive-license policy.** Do not vendor or ship it without a new license decision and legal review. |
| [OpenMLS](https://github.com/openmls/openmls) | MIT-licensed Rust implementation of MLS (RFC 9420; 0.9.0 release evaluated). Android and iOS targets are built but not tested in upstream CI; its README does not provide the Java/Swift/Compose bindings this project needs. | A native interop and persistent-state proof on all targets. MLS is **not** WhatsApp's Signal/Double-Ratchet wire protocol; suitability for both direct chats and groups, audit scope, and lifecycle semantics require review. |

Sources: the upstream READMEs, GitHub license metadata, and OpenMLS 0.9.0 book chapters on
[application messages](https://github.com/openmls/openmls/blob/openmls-v0.9.0/book/src/user_manual/application_messages.md),
[persistence](https://github.com/openmls/openmls/blob/openmls-v0.9.0/book/src/user_manual/persistence.md)
and [identity](https://github.com/openmls/openmls/blob/openmls-v0.9.0/book/src/user_manual/identity.md),
checked on 2026-10-31. These are candidates, **not** approved integrations. Before selecting a
reviewed, permissively licensed implementation, produce an Android↔iOS↔Desktop ciphertext
interoperability spike, a documented license decision, and an upstream maintenance/support assessment. An independent security review of
the *application's use* of the selected library is required before cutover. Do not write another
home-grown ratchet to avoid these gates. If no candidate passes, pause the UX switch instead of
weakening existing guarantees.

## Replacement architecture requirements

- **Versioned, fail-closed transport.** Version the new protocol for safe future upgrades, not to
  preserve pre-release plaintext histories. Add *new* SQL migrations; do not silently rewrite
  deployed schemas or erase test data. At launch, database-level guards must reject plaintext
  user-generated content in **every** direct chat and group, regardless of client version, RPC, or
  a per-group flag. Legacy/unknown clients must be refused. Version/recipient/epoch are authenticated
  inside ciphertext; an unsupported version is an error, never plaintext fallback.
- **Device and identity directory.** Publish authenticated per-device keys and asynchronous
  session-establishment material with expiry, uniqueness, single-use rules where applicable, and
  owner/participant-scoped access. Device-list changes and revocations need replay protection and an
  independent-verification story; Supabase is a transport, not a trusted issuer of a person's
  identity. Choose the multi-device key model explicitly, including a migration away from the
  shared-key limitation of ADR 0052 if independent device revocation is required.
- **Durable stateful sessions and history.** Persist MLS/ratchet, identity, replay and allowed
  out-of-order state with crash consistency and rollback detection. OpenMLS explicitly trusts its
  storage provider and deletes old secrets for forward secrecy; keeping every past MLS chain key to
  re-open the timeline would undo that property. A sender cannot decrypt their own MLS application
  ciphertext after sending. Design a protected local decrypted-history cache and explicit encrypted
  own-device sync/backup for recovery, never a plaintext server copy or a static-identity history
  key. Test restore, rollback and key loss before promising full-history access.
- **Transactional send and outbox.** Atomic session-state and outbox updates must freeze the recipient
  device set, key identities, protocol version, message id, ciphertext and media-key envelopes before
  an RPC can be attempted. A retry reuses that exact committed ciphertext; a changed
  recipient/device/epoch must not retarget an already-attempted client id. Failed persistence and
  process death fail closed, including before media upload.
- **Groups.** Authenticate the membership snapshot, enforce epoch rotation on adds/removals, sign or
  otherwise authenticate senders, fan out to all entitled devices, and reject missing member keys.
  Before release, group creation must default to E2EE and no group may remain plaintext-capable. An
  old client or a direct-message RPC cannot bypass the database guard. Do not enable the existing
  `group_e2ee_enabled` scaffold as if it were a completed group protocol.
- **Every content surface.** Seal text, replies, edits, forwards, ballots, reactions and attachments
  and their file keys before upload; keep notifications, chat-list previews, local search and DSAR
  export on the appropriate ciphertext/local-decryption path. Server metadata (participants, time,
  routing, some kind hints) remains visible and must be described honestly.

## Interim pre-release send hardening (not a release gate substitute)

The existing group rollout remains a dual-mode scaffold, not the selected protocol. The client now
requires a known local conversation kind and a definite group flag before uploading media or sending
a plaintext group message: missing/failed state is unknown and stops the attempt, while a known
direct chat stays on its existing path. An enabled answer is cached; a disabled answer is re-read.
An encrypted group intent is persisted before uploads, so a retry after a restart or server rollback
cannot silently turn that same attempt into plaintext. If an old attempted ciphertext is missing,
retrying its client ID is refused and the UI explains the uncertain delivery status. An RPC
response is also checked against the exact durable ciphertext, signer and (for groups) signature
and epoch before clearing the outbox. A deduplicated older plaintext or different ciphertext row
cannot confirm a sealed send; it remains a visible, non-retriable uncertain-delivery failure.
A timeline refresh keeps the failed attempt and the older row as distinct bubbles instead of
hiding the warning behind a shared client id.

An explicitly disabled group may still send pre-release plaintext content that requires no upload
(including text, polls, locations, and bundled stickers). The client rejects any such group's
file-bearing draft before its first Storage upload; on an explicit retry following group enablement,
uploads are sealed instead. A known direct chat retains its existing pre-release path. Unknown
conversation kinds and failed/missing group answers also stop before any upload. These are
client-side mitigations, not a Storage or database policy: old clients and other writers can still
upload plaintext, and the server still accepts some plaintext user content.

**This is still not default E2EE.** Neither this gate nor a client-only check meets the first-release
contract; universal ciphertext-only server rules, encrypted group creation and media flow, an
approved protocol and cross-platform validation remain release blockers. Do not turn on or reset
any group/test data as a side effect of this hardening.

### Isolated database write hardening

The group acceptance guard originally checked **INSERT only**. The isolated PostgreSQL fixture
reproduced an old client's plaintext `body` UPDATE to a pre-rollout row after its group was enabled;
the existing `edit_message` RPC makes this same update. It also allowed a privileged writer to move
a direct plaintext row into that group, or store signed group ciphertext alongside cleartext
coordinates or a server-visible link preview. A forward-only migration,
`20261130120000_message_security_write_guard.sql`, adds an UPDATE guard and tightens INSERT: in an
enabled group a legacy plaintext user row cannot acquire new body, coordinates, preview or reply
content. Message identity and the encryption marker are immutable: a direct plaintext row cannot
be moved into an enabled group or upgraded to appear retroactively encrypted, and a user row cannot
be relabelled as `system`. Existing ciphertext cannot be converted to plaintext or stripped of its
group seal, even after the group flag is disabled. It serializes the INSERT flag
check with rollout, leaving a content-clearing delete, harmless metadata changes and server-owned
membership events possible; it also allows quote-link erasure during account deletion. The trigger
locks a conversation only for an edit that would add/change plaintext in a group. If another
writer already holds that row (for example a reply send waiting on the edited message), the edit
fails closed with PostgreSQL `55P03` rather than waiting in opposite lock order; the caller may
retry. Metadata changes and deletions need no group flag lock.

The fixture loads the actual migration into PGlite and checks both the original leak and refusal
afterward, along with signed edits, tombstones, disabled groups and direct chats. **No live database,
rollout flag, or existing rows were modified.** This is not a concurrent-writer, RLS, Storage or
full-schema Supabase integration test; the lock ordering still needs staging concurrency tests.
The earlier `messages_location_by_kind` constraint required server-visible coordinates for *every*
live `location`, even though the client already seals the complete `MessageContent.Location` and the
encrypted send RPCs transmit only ciphertext. The guard refused mixed-content group INSERTs, so an
encrypted group location failed instead of leaking. The forward-only
`20261201120000_encrypted_location_shape.sql` makes a sealed `location` row coordinate-free in both
chat types, while keeping coordinates mandatory for pre-release plaintext locations. It rejects
server-visible location fields on every sealed row. Its atomic constraint replacement **fails on
existing sealed rows that already carry coordinates**; review these on staging and obtain separate
approval before any test-data cleanup. PGlite covers both the old failure and new shape, and
repository tests check that the current client transports no plaintext coordinates and opens the
sealed location. JVM/real-device results are still required. Neither change selects a protocol or
makes location messages safe to ship under an unreviewed stateless cipher. Media objects/attachment
metadata, ballots, reactions, direct chats, disabled groups and old clients remain separate
first-release gates; this is not universal plaintext rejection.

## Delivery stages and release gates

1. **Architecture/feasibility:** approve the protocol library and license; cross-target build/interop
   spike; threat model including first contact, a malicious directory, device compromise and recovery;
   agree to multi-device/recovery semantics. No production encryption switch. Pre-release test-data
   cleanup can be decided later; it is not a production legacy-group migration.
2. **Isolated protocol implementation:** build the versioned device directory, session persistence,
   transport and universal server rejection of plaintext user content in an isolated development
   environment. Keep today's verification gate in the current build until cutover. No release-path
   old-row reader is required. Write security and interrupted database/outbox/restart tests. No
   plaintext dual-write of new content or client-only flag that lets the server accept a downgrade.
3. **Two-device + group validation:** Android/iOS/Desktop encrypt/decrypt vectors; asynchronous first
   send; simultaneous sends; skipped/out-of-order messages; offline/restart/restore; key rotation
   during media upload and an RPC retry; linked-device enrollment/revocation; group add/remove during
   sends; malicious/replayed deliveries; SQL/RLS, *every* chat type and old-client downgrade tests on
   a disposable Supabase project.
4. **Pre-release clean cutover:** after explicit approval for any development/test-data cleanup,
   ensure there are no remaining plaintext user messages or groups at launch. Require encrypted
   creation and sends for every direct chat and group at the database boundary; disable/revoke
   obsolete plaintext RPCs and reject old clients. Test a fresh installation and staging data audit
   before release. No production legacy-history migration or mixed-security UI is required. Rollback
   must stop sends or restore the compatible encrypted protocol, never fall back to plaintext.
5. **UX switch and security sign-off:** only now remove the mandatory first-send QR gate and
   consolidate normal security UI into an unobtrusive indicator plus optional code comparison and
   exceptional key-change warning. Test actual people on physical devices, accessibility,
   support/recovery copy and all targets. Independent AppSec/cryptography approval is required before
   an equivalence-level security claim.

**Evidence required for each gate:** the exact commit, library/version/license decision, automated
test output, staging migration/RLS results, physical-device matrix and reviewer verdict. Passing
`:core:data:jvmTest` verifies neither the new protocol nor a real-device rollout.
