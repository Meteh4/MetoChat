# ADR 0067: MLS conversation adapter and legacy boundary

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** Draft — architecture synthesis for P03-001; no production adapter, dependency, schema, or server change is implied.
- **Date:** 2026-11-09
- **Owners:** mobile-lead, protocol-engineer, security-architect
- **Roadmap task:** P03-001
- **Depends on:** ADR 0064 (OpenMLS 0.9.2, suite, credential, wire format and storage-provider choice), ADR 0066 (vault-protected record contract), ADR 0076 (Rust/UniFFI boundary), ADR 0077 (AS/DS split and commit ordering), ADR 0078 (epoch/key-package policy)
- **Related requirements:** SR-01, SR-04, SR-05, SR-24, SR-36…SR-41
- **Primary upstream reference:** OpenMLS tag [`v0.9.2`](https://github.com/openmls/openmls/tree/v0.9.2); the API names below are anchored to this tag, not a floating branch.

## 1. Decision summary

This ADR composes already accepted protocol decisions into the application boundary; it introduces no new cipher, credential, storage, or delivery-service decision.

1. A conversation is represented by one long-lived MLS group. Every approved device is a distinct leaf; a direct conversation is still an MLS group (ADR 0064 / P00-074).
2. The adapter uses `MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519` (`0x0001`), `BasicCredential` with the signed account/device/version/ciphersuite binding, and `PURE_CIPHERTEXT_WIRE_FORMAT_POLICY` (ADR 0064 / P00-075).
3. There is no independent wall-clock group expiry. The group follows its conversation lifecycle; membership changes and self-updates advance its MLS epoch. Epoch retention and self-update cadence follow ADR 0078. Conversation deletion, account erasure, and the residual limits on recipients' copies remain governed by their own decisions; deleting a local group is not evidence that other members erased theirs.
4. OpenMLS is reachable only inside the Rust core through a narrow, opaque UniFFI surface. Feature code, Kotlin, and Swift never receive `MlsGroup`, OpenMLS provider/storage types, credential private material, or epoch secrets.
5. The production storage provider is the project-owned `StorageProvider<CURRENT_VERSION>` (currently version 1), over vault-protected records in the same Room/transaction domain as message and outbox persistence (ADR 0064 / P00-078). The SQLite provider is not a production fallback.
6. Existing legacy ciphertext remains readable by its isolated legacy decoder. A protocol discriminator selects one decoder; an MLS parse, credential, or authentication failure never falls through to legacy decryption or plaintext.

## 2. Adapter boundary

### Rust owns protocol state and mutable operations

The Rust core owns the OpenMLS crypto provider, `MlsGroup`, pending/staged commits, KeyPackage private bundles, leaf signing keys, and exporter/epoch secrets. These are reconstructed or loaded inside one serialized group operation from the authenticated storage provider. No mutable group handle is cached in UI state or shared between concurrent calls.

The version-pinned OpenMLS operations that the adapter wraps are:

| Application operation | OpenMLS v0.9.2 boundary | Application-side obligation |
| --- | --- | --- |
| Create a group | `MlsGroup::new` with an explicit `MlsGroupCreateConfig` | Force the accepted suite, wire format, padding and ADR 0078 policies; never inherit a future default silently. |
| Add or remove device leaves | `MlsGroup::add_members` / `MlsGroup::remove_members`, followed by the appropriate pending-commit lifecycle | Validate each credential against ADR 0065/P02-056…059; serialize and submit the commit through the ordered DS contract; do not equate directory state with committed membership. |
| Self-update | `MlsGroup::propose_self_update` / `MlsGroup::self_update` and pending-commit merge as appropriate to the pinned API | Follow ADR 0078 cadence and require a clean update for PCS; distinguish proposal from a committed epoch change. |
| Send application data | `MlsGroup::create_message` and `MlsMessageOut::to_bytes` | Use authenticated application context/AAD from P03-007…009; persist the canonical ciphertext and changed group state with the durable outbox before network delivery. |
| Receive application or handshake data | exact TLS decoding (`MlsMessageIn::tls_deserialize_exact`), `try_into_protocol_message`, then `MlsGroup::process_message` | Enforce size bounds before decode; validate staged membership changes before merge; do not expose plaintext until the resulting local transaction commits. |
| Join from Welcome | `StagedWelcome::new_from_welcome`, then `into_group` only after application validation | Bind Welcome to the exact ordered commit/hash per ADR 0077; validate the credential and group context before installing state. |
| Merge a locally created or received commit | `merge_pending_commit` / `merge_staged_commit` as appropriate | Only merge the commit that won DS ordering and passed client-side MLS/credential checks; persist group state, sequence cursor, and related outbox/inbox effects atomically. |
| Retention and consistency facts | `delete_past_epoch_secrets`, `epoch`, and `epoch_authenticator` | Enforce ADR 0078 retention and use authenticator/commit echoes only as fork-detection signals, never as independent identity proof. |

The table names the pinned API boundary, not a promise that the application has implemented it. Any upstream API incompatibility must be resolved against the pinned tag and recorded; no adapter may replace a missing OpenMLS operation with custom cryptographic primitives while still calling the result MLS.

### Only data crosses UniFFI

The public boundary consists of opaque service/group identifiers, bounded byte arrays for protocol messages and plaintext, public credential/leaf metadata, explicit configuration values, and typed error enums. The generated Kotlin/Swift API must not expose Rust generics, OpenMLS types, storage handles, or references to mutable Rust-owned state. Plaintext crosses only to render a message and has the bounded lifetime/zeroization limitations recorded by ADR 0076; secret keys and group state do not cross.

Minimum error categories are protocol-invalid or malformed input, wrong conversation/group, unsupported suite/version, untrusted credential, wrong/stale DS sequence, fork or commit conflict, unavailable/locked/corrupt owner storage, and retryable transport uncertainty. Their stable product mapping belongs to P03-011; callers must never collapse a permanent authentication failure into a retry, or transport uncertainty into a successful merge.

## 3. Persistence and transaction contract

The provider implements OpenMLS `StorageProvider<CURRENT_VERSION>` using the P01 protected-record API. Each record is context-bound to the authenticated owner, local installation, conversation/group, record kind/key, provider schema generation, and envelope version. The vault authenticates a record before any decoded value reaches OpenMLS. Unknown provider versions, corrupt envelopes, owner mismatch, or locked storage fail closed; there is no plaintext/provider fallback.

A per-group operation lock serializes mutation. A committed MLS state change is not published independently of the durable application effects that depend on it:

- **Outgoing application message:** persist the post-operation group state and canonical ciphertext/outbox row in the same Room transaction; network delivery begins only after that local write is durable.
- **Incoming application message:** persist the authenticated state/receive cursor and canonical inbox row together; release plaintext to the UI only after commit.
- **Commit/proposal:** DS sequence is an ordering coordinate, not the MLS epoch. The adapter stores pending work durably, applies only the ordered/validated commit, and couples Welcome release to the accepted commit hash. Crash recovery and idempotency are specified by the relevant P03/P04 tasks and ADR 0077; an in-memory happy path is not sufficient.

The storage provider must implement all methods required by the pinned `StorageProvider<1>` interface, preserve lookup semantics under randomized authenticated encryption, hard-delete records requested by OpenMLS, and fail rather than reinterpret unknown rows. SQLite page/WAL erasure limitations and crypto-erasure through the owner RMK remain as stated in ADRs 0064 and 0066; this ADR does not claim physical erasure of freed pages.

### Protected-row address and deletion boundary

The six primitive calls carry `label`, `key`, and value as byte arrays. OpenMLS serialized keys are not text and must not be decoded as UTF-8. The Kotlin/Room boundary stores each address component as lower-case hexadecimal, preserving every byte without Unicode normalization, NUL truncation, or delimiter ambiguity. This address projection is protected-record schema generation 2; generation 1 rows from the pre-bridge text contract are refused rather than reinterpreted. `item_index` is the only list-order column; a singleton is index zero, and list deletion authenticates the candidate before deleting that exact row.

Room is configured with one connection, explicit `WRITE_AHEAD_LOGGING`, and an `onOpen` callback that enables `PRAGMA secure_delete = ON` and sets the auto-checkpoint threshold. A protected-row delete or replacement then runs `PRAGMA wal_checkpoint(TRUNCATE)` on the writer after its transaction commits. The checkpoint is a containment measure: active readers, filesystem snapshots, backups, and platform storage copies can still retain historical bytes. The owner record master key remains the cryptographic erasure boundary; account erase must delete and verify that key through the vault manifest before reporting completion. None of these controls is a claim that recipient copies or old SQLite pages have been physically erased.

## 4. Group lifetime and membership

A group is born for a conversation and has no time-to-live independent of that conversation. Each member is a device credential, not an account. Adds, Removes, updates, and self-updates are MLS state transitions that take effect only when a valid commit is ordered and merged. A revoked directory row is therefore an input to the application’s removal workflow, not proof that the leaf has been removed from existing epoch secrets (P02-026/027).

Group reinitialization/reboot is a distinct recovery event with a new group ID and explicit member re-establishment; it is not a hidden fallback after parse failure. Conversation deletion or account erasure must run their separately specified cleanup paths. Past-epoch key deletion, offline tolerance, KeyPackage lifetime, and self-update cadence are not redefined here; ADR 0078 is authoritative.

## 5. Legacy separation and migration boundary

The existing direct/group ciphertext paths remain a **legacy read path** during migration. The stored/transport envelope must contain or imply an explicit protocol/version discriminator before parsing (designed in P03-007…010):

- legacy discriminator → the existing legacy decoder only;
- MLS discriminator → bounded MLS parser and OpenMLS processing only;
- absent/unknown discriminator → typed refusal; do not guess from payload shape;
- MLS parse/authentication/credential failure → typed refusal; never retry the bytes through the legacy decoder or show them as plaintext.

A durable MLS envelope in the outbox makes a send **MLS-bound**: the same rule applies to it on the way out, in one decision (`outgoingMlsRoute` in `core:data`) consulted both before file work and before the RPC, so an unavailable MLS route blocks the message with `MessageError.GroupUnresolved` instead of falling back to the legacy group cipher or to plaintext (P03-048). The canonical client id of an MLS-bound row belongs to one group epoch; re-encrypting it under another route would make that id name two different messages.

New MLS commits/messages use the MLS ciphersuite and wire format above. This ADR does not rewrite historical ciphertext, define all database columns, or change the rollout/cutover policy; those remain P03-007…010 and P09 migration decisions. A primitive-only or sender-key message is never labeled MLS.

## 6. Non-decisions and implementation gates

This draft does not add a Cargo dependency, UniFFI interface, database schema, SQL RPC, or Supabase migration. It does not change the accepted DS consistency model, credential policy, key schedule, or product claims. It does not claim forward secrecy, post-compromise security, fork freedom, or physical erasure until their separate implementation and owner acceptance tasks pass.

Required follow-through remains explicit:

- P03-002 pins and asserts the OpenMLS stack/feature allowlist; P03-003 defines typed adapter contracts.
- P03-004…006 build/load the same Rust core on supported platforms; P03-008 bounds untrusted decoding.
- P03-025a…e implement and test the vault-backed storage provider; P03-027/030/039 implement atomic message/group/outbox boundaries.
- P03-007…010 implement the transport envelope and legacy discriminator; P03-011 completes error vocabulary.
- P02-056…059 validate credentials before join/Add/Update; P02-026/027 then implement real durable MLS device removal.
- P04 implements ordered commit handling, recovery, and fork acceptance; ADR 0077 remains the DS contract.

Nothing in this design closes those implementation or owner-manual tasks.

## 7. Source anchors

- Project decisions: `docs/adr/0064-e2ee-protocol-and-library-selection.md` §§Selected MLS parameters, Selected MLS storage provider, Conversation-as-group model; ADRs 0065, 0066, 0076, 0077, 0078.
- Version-pinned API examples: `docs/qa/manual-spikes/openmls-host-flow.rs` and `openmls-two-peer.rs` (synthetic host feasibility artifacts only; neither is production code or mobile acceptance).
- Upstream API/tag: [OpenMLS `v0.9.2` group module](https://github.com/openmls/openmls/blob/v0.9.2/openmls/src/group/mls_group/mod.rs), [upstream book flow](https://github.com/openmls/openmls/blob/v0.9.2/openmls/tests/book_code.rs).
