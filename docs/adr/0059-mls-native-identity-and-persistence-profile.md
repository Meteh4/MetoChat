# ADR 0059: Proposed native MLS identity and storage profile

- **Status:** Proposed for implementation and security review; **not approved for release**.
- **Context:** ADR 0058 selects protocol-first automatic E2EE as a target, not permission to ship an
  experimental MLS ABI or remove `verify_before_send`. `E2EE_COMPLETION_TASKS.md` T01 is still open.
- **Scope:** One installation of one signed-in owner, direct/group MLS sessions, three app targets.

## Candidate dependencies and license boundary

OpenMLS 0.9.0 is a MIT-licensed Rust MLS implementation; SQLCipher is BSD-3-Clause; the evaluated
`signalapp/libsignal` repository is AGPL-3.0 and excluded by the closed-source/permissive-license
choice. These **repository license identifiers** were rechecked with the GitHub API on 2026-11-01:
`openmls/openmls` = MIT, `sqlcipher/sqlcipher` = BSD-3-Clause,
`signalapp/libsignal` = AGPL-3.0. This does not audit transitive crate/native licenses, the
vendored OpenSSL configuration, binary notices, patents, maintenance, or the app's use of the
library. T01 needs documented candidate versions and an independent **design** review of the
first-contact and license assumptions. `core/mls-native` now contains a SQLCipher-only signer/KeyPackage store, transactional epoch-1
Welcome, application outbox/receive/history/draft code and a versioned C session ABI. Android,
iOS and Desktop product bridges are registered in source; isolated native smoke tests ran on
Android and macOS, and a signed iOS simulator suite passed. Cross-installation product flows,
release artifacts, ordered Commits and independent identity verification are still unaccepted.
T03 must pin its resolved dependencies in `Cargo.lock` and inventory transitive/native licenses;
T20 requires a separate review of the actual implementation. Neither review blocks writing code, but both block
release. Do not ship a plaintext SQLite feature even in debug builds that can touch real account
data.

**Candidate versions for the design review (not resolved production pins):** the isolated
`tools/openmls-feasibility/Cargo.toml` currently uses `openmls =0.9.0`,
`openmls_basic_credential =0.6.0`, `openmls_rust_crypto =0.6.0`,
`openmls_sqlite_storage =0.3.0`, `rusqlite =0.37.0` and Rust 1.91+. It enables
`rusqlite/bundled-sqlcipher-vendored-openssl` only in an optional experimental feature;
that unsafe default must not carry into the production crate. `core/mls-native/Cargo.toml`
requires this SQLCipher feature unconditionally and pins those five direct versions plus base64
0.22.1 (MIT OR Apache-2.0, subject to transitive audit). Native Android, iOS simulator and
macOS Desktop artifacts built in manual smoke runs, but the production dependency graph is
NOT locked, audited or release-approved yet. The test code uses MLS 1.0 and
`MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519`, with the ratchet-tree extension. Review the
suite, credential encoding, wire format and native build dependencies before fixing a shipping
profile. There is no committed native `Cargo.lock` or resolved SQLCipher/OpenSSL version yet.

## Proposed protocol and trust decisions (review pending)

1. **Per-installation owner binding.** A native signer, MLS credential, KeyPackages, group ratchets,
   trusted pins, outbox, receive cursor, draft and sealed local history belong to one authenticated
   owner and one installation. Use an OS-protected random key for an owner-bound SQLCipher store;
   missing key, missing file, wrong owner, changed installation, corruption, stale revision or
   interrupted migration must not create a replacement identity silently. Room holds only public
   routing/retry IDs, never MLS secrets, plaintext MLS drafts or native sent history.
2. **Wire binding.** Version the application payload. Bind account ID, device ID, group/conversation
   ID, client message ID, epoch, inner content kind and sender identity in authenticated native
   data. Compare claimed package reference and signer to OpenMLS-validated bytes; a server row,
   Welcome ACK or session flag is not proof of a valid encrypted group. Replays and inconsistent
   server delivery order fail closed.
3. **Normal first contact.** After the cross-platform protocol and security gates pass, a user may
   start a chat without scanning a QR **for every conversation**. A first unverified key may be
   pinned as *first observed* (TOFU) under an explicitly reviewed policy; it must never be labelled
   *independently verified*. The optional safety-number/QR comparison changes only the latter
   identity-assurance state. A new own installation can use a one-time device-link/recovery
   ceremony without creating a per-chat prompt.
4. **Untrusted key directory.** A compromised Supabase directory can substitute a first-contact
   key and read that conversation's later content if a user never verifies it independently.
   TOFU, an Ed25519 signature on a KeyPackage and transport TLS do **not** prevent this attack.
   A stronger claim requires an independently witnessed, auditable key-transparency scheme and
   consistency checks, not a log controlled solely by the same server. Decide whether TOFU's
   residual risk is acceptable for the product and describe it accurately **before** making
   verification optional. This ADR does not itself approve that relaxation.
5. **Subsequent changes.** Pin the observed signer and complete device roster locally; record
   revisions and reject unexpected replacement, disappearance, new devices, stale snapshots,
   reordered Commit/Welcome and retargeted pending sends. An authenticated new device, membership
   add/remove or revocation requires an ordered MLS Commit and new epoch; until that exists, stop
   sends instead of delivering under the old roster. A removed installation cannot decrypt future
   epochs, but deletion cannot recall plaintext/ciphertext already saved on it.
6. **Crash/recovery.** The MLS ratchet, immutable outgoing wire, encrypted sender history and
   receive advancement commit atomically. A retry publishes the exact committed wire or refuses;
   it never repeats the ratchet step under the same client ID. SQLCipher encryption does not by
   itself prevent full-database rollback: use an OS-protected monotonic anchor or a reviewed
   equivalent and compare remote epoch/order on reopen. Recovery/backup of past content must be
   explicitly encrypted to user-controlled secrets, not silently copied to a new account device.
7. **Privacy limits.** Membership, account/device IDs, timestamps, delivery order, some type/routing
   metadata, public profile/avatar, and a separately scoped personal sticker-library backup may
   remain server-visible unless the product explicitly expands its E2EE promise. Server Storage
   authorization cannot prove opaque uploaded bytes are encrypted; native/client code must encrypt
   before upload, and a malicious client can deliberately publish plaintext as opaque bytes.

## Threat cases that must become executable tests

- Malicious/old server returns a substituted signer on first contact, then rotates/drops a device,
  replays an older KeyPackage/Welcome/Commit, withholds a message or sends mismatched outer fields.
- Two offline installations send concurrently; a group add/remove or revoked device races an
  upload, a pending ciphertext retry or a native write; the next client restart loses a response.
- An attacker copies/restores an old SQLCipher file, provides a wrong OS key, changes account,
  deletes local history, or poisons a local draft/cache/backup; native startup cannot fall back.
- An old client invokes a legacy plaintext RPC, group-photo upload, server unfurl, search, reaction
  or edit against an MLS-from-birth conversation; server and app both refuse where applicable.

**T01 design gate:** record candidate versions, proposed cipher suite and wire/credential format,
target OS key-vault choices and first-contact risk acceptance; have an independent AppSec/MLS
reviewer assess those design decisions, record the review and product owner's acceptance, then
change this ADR's status. Pin and audit the *resolved production* dependency graph in T03 and
review the implementation independently in T20. This proposal does not assert that an OpenMLS
binary has been built, audited or integrated.
