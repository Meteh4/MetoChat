# ADR 0064: E2EE protocol and library selection

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** Accepted for protocol/library selection (owner decision, 2026-11-08): **MLS (RFC 9420) through OpenMLS 0.9.2**. Protocol parameters accepted under owner delegation on 2026-11-08 (P00-075, see below). Downstream design ADRs 0065–0073 and the remaining P00 sub-decisions stay unapproved.
- **Date:** 2026-11-08
- **Owners:** security-architect, protocol-engineer, mobile-lead, backend-lead
- **Roadmap tasks:** P00-009 (libsignal NO-GO), P00-010 (this decision), P00-053 (group implementation), P00-051/P00-052 (post-quantum posture)
- **Supersedes:** For new-protocol devices, this ADR supersedes the shared-account-key direction in ADR 0052 and revises the protocol assumptions in ADRs 0048/0057/0059/0060. It also retires the earlier "Option B = Signal DMs + Sender Keys" baseline of this same ADR.
- **Validation:** No build, device test, live deployment, dependency integration, or independent audit of MetoChat is claimed by this document. Selecting a library is not integrating it.

## Decision

MetoChat's new end-to-end encryption protocol is **MLS (RFC 9420)**, implemented with **OpenMLS 0.9.2** (MIT), reached through a project-owned Rust core and mobile FFI boundary.

- **Direct messages and groups use the same protocol.** A conversation is an MLS group; every approved cryptographic device is a separate leaf. There is no separate Signal-style pairwise DM protocol and no Sender Keys group layer.
- **Supabase is the Delivery Service (DS), not the Authentication Service (AS).** Identity authenticity comes from the device credential/verification design in ADR 0065, not from the fact that Supabase returned a row.
- **libsignal is rejected** and must not be added, vendored, or used as a fallback.
- **No protocol dependency is added by this ADR.** Integration starts only after the P00 sub-decisions and owner feasibility gates are recorded.

## Context

The audited implementation provides application-layer content encryption but no professional DM forward secrecy (FS) or post-compromise security (PCS), no cryptographic device isolation, and a static group epoch key instead of a progressing key schedule.

The first remediation baseline proposed Signal-family DMs plus sender-chain groups (historical "Option B"). On 2026-11-08 the owner rejected the libsignal path because AGPL/distribution obligations and upstream's unsupported-external-use posture create unacceptable project risk. That is a project risk decision, not a legal opinion. With libsignal removed, no maintained, permissively licensed, mobile-ready Signal Protocol implementation was verified for this project, so the Signal-family baseline was abandoned rather than reimplemented from primitives.

## Alternatives considered

### Option A — Harden the current custom protocol

- **Technical:** Lowest short-term effort; no new protocol library.
- **Security:** Does not produce FS/PCS or a real group key schedule. Custom composition remains the dominant risk.
- **Performance:** Good.
- **KMP:** Fits the existing `core:crypto` abstraction.
- **Supabase:** Minimal schema change.
- **Cost:** Low immediate, high long-term assurance cost.
- **Verdict:** Rejected as a security target; retained only as a read-only legacy decoder.

### Option B — Signal Protocol DMs + authenticated sender-chain groups (historical)

- **Technical:** Mature asynchronous establishment and Double Ratchet semantics; per-sender group chains distributed over pairwise channels.
- **Security:** Credible DM FS/PCS; group metadata still visible.
- **Performance:** Per-device fan-out for every message and every group distribution.
- **KMP:** Platform-specific bindings; adapter isolation required.
- **Supabase:** Fits as an untrusted store/relay.
- **Cost:** Medium/high, plus licensing risk.
- **Verdict:** **Blocked and retired.** The only maintained implementation identified was `signalapp/libsignal` (AGPL-3.0, external use unsupported). Archived `libsignal-protocol-java` / `libsignal-protocol-c` are unmaintained. Writing X3DH/Double Ratchet/Sender Keys by hand over `cryptography-kotlin` is explicitly rejected: primitive access is not a protocol.

### Option C — Matrix Olm/Megolm (`matrix-sdk-crypto`, `vodozemac`)

- **Technical:** `matrix-sdk-crypto` 0.19.1 is a no-network-IO encryption state machine; production-used by Element X iOS/Android; Kotlin/Swift binding paths exist.
- **Security:** Olm gives pairwise FS/PCS. **Megolm by itself has no post-compromise security** and only partial forward secrecy; application-level session rotation and history-drop policy are mandatory.
- **Performance:** Efficient group ratchet; rotation cost is application-driven.
- **KMP:** Best-in-class existing mobile bindings among the candidates.
- **Supabase:** Requires Matrix-shaped sync/to-device/device-list semantics to be reimplemented or adapted.
- **Cost:** Medium; Apache-2.0.
- **Verdict:** Strong runner-up, not selected. Rejected because it imports Matrix event/device semantics into a non-Matrix backend and because Megolm's PCS gap is weaker than MLS's standardized epoch PCS. `vodozemac` alone is lower level and its old official bindings repository is marked unmaintained.

### Option M — MLS through OpenMLS 0.9.2 (**selected**)

- **Technical:** One standardized protocol for DMs and groups. KeyPackage/Welcome/proposal/commit lifecycle, TreeKEM epoch key schedule, per-leaf device identity, exporter secrets, external commits for state-loss recovery.
- **Security:** Standardized FS and PCS at epoch granularity, authenticated membership transitions, and explicit credential-validation obligations. Does not hide membership/timing metadata from the DS, and does not by itself provide independent key transparency.
- **Performance:** One ciphertext per group message instead of per-recipient fan-out; commit cost grows with membership churn and tree size; local state and past-epoch storage are larger than the current design.
- **KMP:** Rust core plus a project-owned FFI layer (UniFFI or hand-written C ABI). No official maintained Kotlin/Swift OpenMLS binding exists; this is a real, accepted cost.
- **Supabase:** Acts as DS — KeyPackage directory, ordered commit/proposal log, Welcome delivery, application-message relay. Must not be the sole identity trust root.
- **Cost:** Highest protocol-engineering cost of the permissive options, offset by a single protocol for both conversation types and a permissive license.
- **Verdict:** **Selected by the owner on 2026-11-08.**

### Option X — Other MLS implementations / Wire core-crypto

- `awslabs/mls-rs` 0.57.0 (Apache-2.0 OR MIT): active and RFC-conformance-oriented, but upstream claims no full third-party security audit. Kept as a fallback only if OpenMLS mobile feasibility fails.
- `wireapp/core-crypto` v11.0.0: **GPL-3.0**, rejected under the owner's copyleft-avoidance direction.
- Deprecated `libolm`: unmaintained, rejected.

## Selected stack (exact versions to be pinned at integration time)

| Crate | Version at tag `v0.9.2` | License | Role |
| --- | --- | --- | --- |
| `openmls` | `0.9.2` | MIT | MLS protocol implementation |
| `openmls_traits` | `0.6.0` | MIT | Crypto/storage provider traits |
| `openmls_rust_crypto` | `0.6.0` | MIT | RustCrypto provider (default choice) |
| `openmls_basic_credential` | `0.6.0` | MIT | Basic credential type (subject to P00 credential decision) |
| `openmls_memory_storage` | `0.6.0` | MIT | Reference/test storage; **not** a production persistence choice |
| `openmls_sqlite_storage` | `0.3.0` | MIT | Candidate production storage provider (subject to P00 storage decision) |

Binding/build tooling (`uniffi` MPL-2.0, JNA `Apache-2.0 OR LGPL-2.1-or-later`, `cargo-ndk`, Rust toolchain) is inventoried separately in `docs/security/dependency-license-inventory.md`. The core crate's nine **non-optional** dependencies — compiled in regardless of the selected provider or features — are inventoried in §2.1a of that document (P00-114), which separates runtime linkage from build-time proc-macro crates for the P00-012 notice assessment. The OpenMLS workspace declares `rust-version = 1.91.0` at tag `v0.9.2`; the owner must pin and verify an exact toolchain rather than assume the README badge value.

**Feature-flag hazards:** `crypto-debug`, `content-debug`, `test-utils`, `generate-kats`, and draft features (`extensions-draft`, `draft-ietf-mls-pq-ciphersuites`, `virtual-clients-draft`, `targeted-messages-draft`) must not be enabled in shipped builds. Debug features log key material or plaintext by design.

**Advisory status observed 2026-11-08:** GHSA-rrmv-c79f-cf5r and GHSA-w62v-gv48-63rh are patched in 0.9.0; GHSA-gc79-23g3-8g52 in 0.9.1; GHSA-94v4-rg25-x625 and GHSA-p276-g3f3-wwgh in 0.9.2. 0.9.2 covers all five. Re-check the advisory list at the exact pinned version before integration and at each upgrade.

**Audit scope:** an independent SRLabs audit of OpenMLS exists. It audits the library, not MetoChat's FFI boundary, storage provider, DS ordering, credential policy, or product claims.

## Selected protocol parameters (P00-075, decided 2026-11-08)

**Decision authority:** the owner delegated this choice in chat on 2026-11-08 ("en uygun yolu seç ve başla" — choose the most appropriate path and start) after the agent recommended starting with ciphersuite, storage, and FFI. The selection below is the agent's engineering recommendation adopted under that delegation. It is reversible: changing it before integration costs a document edit; changing it after groups exist costs a protocol migration.

All symbols and code points below were read from the `v0.9.2` tag, not from memory or from a newer `main`.

### Ciphersuite

**Selected:** `Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519` (`0x0001`).

- It is the RFC 9420 mandatory-to-implement suite and the value in `MlsGroupCreateConfig::default()` at this tag, so it has the widest conformance/KAT coverage.
- X25519 + Ed25519 give small keys and signatures, which matters because every device is a leaf and commit size grows with membership churn.
- AES-128-GCM is hardware-accelerated on the ARMv8 cores targeted by this app's Android and iOS floor.

| Alternative (code point) | Why not selected |
| --- | --- |
| `MLS_128_DHKEMX25519_CHACHA20POLY1305_SHA256_Ed25519` (`0x0003`) | Better on cores without AES acceleration, but not MTI. A group has exactly one ciphersuite, so this cannot be a per-message fallback; adopting it later is a group migration. Revisit only if owner measurements show an AES penalty on a supported device. |
| `MLS_128_DHKEMP256_AES128GCM_SHA256_P256` (`0x0002`) | P-256/ECDSA is for FIPS-constrained deployments. No such requirement here; larger signatures and slower signing than Ed25519. |
| `MLS_256_DHKEMP384_AES256GCM_SHA384_P384` (`0x0007`) | Higher margin, but larger leaves/commits and more CPU per membership change. Not justified at the current conversation ceiling. |
| `0x0004` / `0x0005` / `0x0006` (X448, P521, Ed448) | Large payloads, weak ecosystem coverage, no requirement. |
| Any PQ/hybrid suite (`0x004D`, `0x004F`, `0x004E`, `0xF042`, `0x0050`, `0x0042`, `0x0052`, `0x0051`, `0x0906`, `0x0907`) | All are gated behind `draft-ietf-mls-pq-ciphersuites` and several use **provisional code points** that upstream explicitly documents as subject to change. Enabling them risks wire-incompatible groups. Excluded from shipped builds regardless of how P00-051 is later decided. |

**Consequence:** the first release is **classical-only**. No post-quantum claim may be made. P00-051/P00-052 remain open owner items; this decision only fixes the shipped feature set.

### Credential type

**Selected:** `BasicCredential` from `openmls_basic_credential` `0.6.0`, carrying a TLS-serialized identity binding of account ID, device ID, credential version, and ciphersuite, signed by the leaf signature key (Ed25519, `SignatureScheme::ED25519` = `0x0807`).

- X.509 credentials were rejected: they require a CA and certificate lifecycle that this product does not have, and Supabase must not become that CA (P00-077).
- A `BasicCredential` is **not self-authenticating**. Authenticity comes entirely from the application validation policy in ADR 0065 / P02-056…P02-062, applied on join and on every Add/Update in a staged commit. Selecting BasicCredential therefore makes that validation mandatory, not optional.

### Wire format

**Selected:** `PURE_CIPHERTEXT_WIRE_FORMAT_POLICY` (the upstream `WireFormatPolicy::default()` at this tag). Handshake messages are encrypted as well as application messages.

| Alternative | Why not selected |
| --- | --- |
| `MIXED_PLAINTEXT_WIRE_FORMAT_POLICY` / `PURE_PLAINTEXT_WIRE_FORMAT_POLICY` | Would expose proposal/commit contents to the Delivery Service. That would let the server inspect membership deltas, but it directly contradicts the metadata-minimization goal. |
| `MIXED_CIPHERTEXT_WIRE_FORMAT_POLICY` | Splits behavior by message type and gives the server partial visibility with no compensating benefit for this design. |

**Consequence:** because the DS cannot read commit contents, server-side checks are limited to authenticated routing metadata, membership authorization, and ordering. Semantic validation of a membership change stays on the client. This is consistent with, and a precondition for, P00-077.

**Residual leakage (unchanged):** group ID, epoch, sender leaf, message size buckets, and timing remain visible to the DS.

### Padding

`padding_size` is set to a non-zero bucket size, initially **256 bytes**, so payload lengths are bucketed rather than exact. The value is a privacy/bandwidth trade-off and must be confirmed by owner measurement (P00-081, and P11-006 if stronger metadata protection is pursued). Padding reduces size correlation; it does not hide timing or membership.

### Feature-flag allowlist for shipped builds

Verified against `openmls/Cargo.toml` at `v0.9.2`.

**Enabled:** `fork-resolution` only. It is a plain `cfg` gate with no dependency side effects and is required by the bounded fork-recovery work in P04-059. (Note: the feature is named `fork-resolution`, not `fork-resolution-helpers`.)

**Explicitly disabled:**

| Feature | Reason |
| --- | --- |
| `crypto-debug` | Upstream marks it as logging sensitive cryptographic information. |
| `content-debug` | Upstream marks it as logging sensitive message content. |
| `unchecked-conversions` | Bypasses verification/validation on types that require it. |
| `test-utils`, `all-ciphersuites`, `generate-kats`, `backtrace` | Test/KAT/diagnostic surface; pulls test-only dependencies. |
| `draft-ietf-mls-pq-ciphersuites`, `extensions-draft`, `virtual-clients-draft`, `targeted-messages-draft` and their `*-test-dependencies` variants | Draft wire formats and provisional code points. |
| `sqlite-provider`, `libcrux-provider` | Not the selected storage/crypto path (see P00-078). |
| `0-8-1-storage-format`, `migration-import` | Legacy-format compatibility; not needed for a greenfield store and would widen the parsing surface. |
| `js`, `js-test` | WASM targets; not a MetoChat target. |

The allowlist must be asserted against the resolved dependency graph at pin time (P00-083), because Cargo features are additive across the graph — a transitive dependency enabling a debug feature would silently defeat this list.

### Parameters deliberately left to their own decisions

`past_epoch_deletion_policy`, `sender_ratchet_configuration`, `number_of_resumption_psks`, `use_ratchet_tree_extension`, and KeyPackage `Lifetime` were **not** fixed by P00-075. They are now decided in ADR 0078 §1–§2 (P00-080/P00-081) and must be set explicitly rather than inherited, because the upstream defaults are not suitable for offline-tolerant mobile delivery.

## Selected MLS storage provider (P00-078, decided 2026-11-08)

**Decision authority:** owner delegation, same instruction as P00-075. Reversible before integration; after groups exist it becomes a state-migration project.

### The constraint that drives this decision

OpenMLS treats its `StorageProvider` as **trusted**. It does not re-authenticate persisted group state when loading it, and forward secrecy only holds if deleted secrets are actually unrecoverable. The provider is therefore inside the trust boundary, not outside it (SR-01, SR-38).

Two facts were verified at tag `v0.9.2`:

- `openmls_traits::storage::CURRENT_VERSION` is `1`, and `StorageProvider<const VERSION: u16>` declares **72 methods** (23 write/append/queue, 23 delete/remove/clear, 25 readers, plus `version()`).
- `openmls_memory_storage` `0.6.0` implements all 72 as thin delegations to a handful of generic `(label, key) -> value` helpers in **1343 lines**. The surface is wide but mechanically shallow.

### Options considered

| Option | Assessment |
| --- | --- |
| **S1 — `openmls_sqlite_storage` 0.3.0 with the default codec** | Writes a separate SQLite file with plaintext values via `rusqlite` (`bundled`). Directly violates SR-01/SR-38. **Rejected for production.** Permitted only for the owner's throwaway feasibility spike (P00-083/P00-040/P00-041) with synthetic keys and disposable data. |
| **S2 — `openmls_sqlite_storage` with a custom encrypting `Codec`** | Superficially attractive: the crate exposes `pub trait Codec` and `SqliteStorageProvider<C: Codec, ConnectionRef>`. **Rejected** for three concrete reasons found in the source: (1) `Codec: Default` declares **static** `to_vec`/`from_slice` with no `&self`, so the encryption key would have to be process-global, defeating per-owner isolation and clean zeroization; (2) `KeyRefWrapper` runs the *same* codec over SQL key columns used in `WHERE` clauses, so randomized AEAD would break equality lookups and force deterministic/SIV encryption of everything; (3) it is still a second database file, so the cross-store atomicity problem with the Room outbox remains. |
| **S3 — Custom `StorageProvider<1>` over the P01 vault-backed record store** | **Selected.** See below. |
| **S4 — SQLCipher or another encrypted SQLite engine** | New dependency, new license/audit surface, still two stores and two transaction domains. Rejected; also barred by the inventory rule against silently adding a crypto/persistence dependency. |
| **S5 — One serialized blob per group** | Loses the granular per-epoch and per-KeyPackage delete operations the trait exposes, which are exactly what makes FS real. Rejected. |

### Decision

Implement a **project-owned `StorageProvider<CURRENT_VERSION>`** whose backing store is the P01 vault-protected record store, held in **the same Room database and transaction domain as the message table and durable outbox**.

Rationale, in priority order:

1. **Atomicity is the deciding factor.** P03-027/P03-030/P03-039 require group state and the canonical message/outbox row to commit together. Two separate database files cannot give that without a bespoke two-phase protocol and a crash-recovery journal. One transaction domain removes the problem instead of managing it.
2. **Per-owner keys.** Each record is encrypted under an owner-scoped vault key with randomized AEAD and associated context (owner, label, key, schema generation). No process-global key, unlike S2.
3. **Bounded cost.** The 72 methods are one-line delegations over roughly six primitives (`read`, `read_list`, `write`, `append`, `delete`, `delete_list`), using `openmls_memory_storage` as the structural reference. This is a wide but shallow adapter, not 72 designs.
4. **No second SQLite engine.** Avoids the `rusqlite` `bundled` duplicate engine and its size/update surface.

### Obligations this creates

- **Tamper detection before load.** Because OpenMLS trusts loaded state, the adapter must authenticate every record and fail closed on mismatch. A decrypted-but-unauthenticated record must never reach the library.
- **Real deletion.** Provider deletes must hard-delete rows. SQLite does not guarantee physical erasure of freed pages, so `secure_delete` and WAL/checkpoint behavior must be handled explicitly, and the ultimate erasure guarantee is destruction of the owner record key. This residual must be stated, not assumed away.
- **Version discipline.** The adapter pins storage version `1` and must fail closed on an unknown version rather than reinterpreting bytes. An OpenMLS upgrade that bumps `CURRENT_VERSION` is a migration task, not a dependency bump. `0-8-1-storage-format` and `migration-import` stay disabled.
- **Upgrade coupling.** The trait is large; an upstream release may add methods. Budget adapter maintenance at every OpenMLS upgrade.

### What this does not decide

The vault key hierarchy, record envelope format, locked-device behavior, and scratch-file policy remain ADR 0066 / P01-001, which is still open. This decision fixes *where OpenMLS state lives*, not the full vault design.

### Manual acceptance

Owner procedures under P01 (vault/locked-device), P03-025a…P03-025e (adapter), and P03-065 (crash at the receive commit boundary). No part of this is validated by writing the decision down.

## Architecture consequences

1. **Conversation model (decided 2026-11-08, P00-074):** one MLS group per conversation; each approved device is a leaf. A "DM" is a group whose members are the approved devices of two accounts. Adding/removing a device is an Add/Remove proposal plus commit, not a silent fan-out change. See the dedicated section below for the costs this creates.
2. **Identity and credentials:** per-device signature key pair and MLS credential. Credential validation is an application obligation, performed when joining from a Welcome/external commit and when processing Add/Update proposals in a staged commit. Account login is not credential validity.
3. **Delivery Service ordering:** the DS must give a consistent, ordered view of commits per group. Without it, members merge different commits and the group forks. Supabase must therefore provide an authoritative per-group commit sequence, and Welcome messages must only be delivered after the corresponding commit is accepted.
4. **Fork handling:** fork detection and a bounded recovery procedure (re-add or group reboot) must be designed explicitly. A fork is a correctness and availability event, not something to hide behind a generic retry.
5. **Local state:** OpenMLS treats its `StorageProvider` as trusted and does not re-verify persisted group state on load. The provider must therefore be integrity-protected and encrypted at rest through the P01 vault design, and deletions must be irrevocable for FS to hold.
6. **Epoch/key retention:** past-epoch deletion policy and out-of-order tolerance are explicit product decisions balancing FS against offline catch-up.
7. **Notifications:** generic remote push first. No MLS group state, leaf private keys, or KeyPackage private keys may be copied into an iOS Notification Service Extension.
8. **Recovery/linking:** a new device joins by Add + Welcome (or external commit where approved). Live group state is never cloned to a second device as a shortcut. History access remains a separate, explicit package.
9. **Legacy:** existing ciphertext stays readable through an isolated legacy decoder. New writes cannot silently downgrade to legacy or plaintext.

## Security properties and limits

- **FS and PCS are separate and epoch-scoped.** Deleting past-epoch secrets is what makes FS real; PCS after compromise requires a fresh update/commit that the attacker cannot influence. A happy-path chat is not evidence of either.
- **Metadata is not hidden.** The DS sees group identifiers, membership leaves, commit/message timing, and sizes. MLS is not a metadata-hiding system.
- **Post-quantum posture: classical-only for the first release** (decided 2026-11-08, P00-051/P00-052). No post-quantum property is claimed. See the dedicated section below for the separated establishment, authentication, and key-schedule analysis.
- **Key transparency level:** client-checkpoint tamper-evident history only. Operator-controlled append-only tables are not independent transparency.
- **Recipient copies:** delete-for-everyone, expiration, account deletion, and device revocation cannot erase recipient plaintext, exports, screenshots, or backups.
- **FFI is a new attack surface.** Secret zeroization across the Rust/Kotlin/Swift boundary, panic containment, and untrusted-input deserialization limits are MetoChat's responsibility, not the library's.

## Conversation-as-group model (P00-074, decided 2026-11-08)

**Decision authority:** owner delegation. This is the direct consequence of selecting MLS (P00-010) together with per-device identity; it is recorded explicitly because it has product-visible costs.

**Decision:** every conversation is one MLS group. Every approved cryptographic device is a separate leaf. A direct message is a group whose leaves are the approved devices of exactly two accounts — there is no separate pairwise protocol.

### What this buys

- **One ciphertext per message**, regardless of how many devices the participants own. The DS fans out identical bytes. The Signal-style per-recipient envelope encryption that the retired Option B required disappears entirely.
- **One protocol to implement, audit, and migrate.** DMs and groups share the adapter, storage provider, credential validation, and epoch semantics.
- **Device-level revocation is cryptographic**, not a directory flag: a removed leaf cannot derive the next epoch's secrets.
- **Asynchronous delivery is native.** An offline device is added via its published KeyPackage and catches up from the DS later.

### What this costs — the parts that must not be discovered later

1. **Starting a chat becomes a cryptographic establishment.** The creator must claim a KeyPackage for *every* eligible device of the peer account and commit the Adds. If a peer device has exhausted its stock, creation either uses that device's last-resort package (ADR 0078 §1) or blocks with a typed state. The UI needs a genuine "establishing…" state; this is no longer an instant local row insert.
2. **Device changes are conversation-wide commits.** Adding or removing one device changes the epoch in **every conversation that device belongs to**. A user with 50 conversations who revokes a lost phone triggers 50 commits, each of which every other member must process. P02-027 must therefore be a durable, resumable, rate-aware background operation — not a single fire-and-forget call. This is the largest new operational cost of the model.
3. **The group ceiling counts leaves, not accounts.** Fifty accounts with three devices each is a 150-leaf group, and commit size grows with leaf count. P00-013 must be decided in leaves; an account-based ceiling would silently understate the real cost by the device multiplier.
4. **A leaf is not an account.** Verification, safety numbers, and the member list must show devices. "I verified Alice" is not a meaningful statement when Alice has three leaves with independent credentials (P02-058).
5. **History does not follow a new device.** A newly linked device joins as a new leaf at the current epoch. Past messages require the explicit transfer path in P08, never a cloned group state.

### Alternatives rejected

- **Per-account leaves with shared key material across devices.** Smaller trees and cheaper commits, but it reintroduces exactly the shared-account-private-key model that MC-005 identified and that ADR 0065 supersedes. Revoking one device would not remove its access.
- **A separate pairwise protocol for DMs plus MLS for groups.** Two protocols, two storage models, two audits, and per-device fan-out for DMs. This was the retired Option B shape and is the complexity MLS was chosen to remove.
- **One group per device pair.** Produces a combinatorial number of groups per conversation and makes "the conversation" have no single cryptographic identity or ordering.

### Manual acceptance

P03-059…P03-061 (two-account, multi-device delivery), P04-040 (group creation with multiple devices), P04-045 (revoking one device while another remains), P02-062 (credential replacement). All remain open owner procedures.

## Post-quantum posture (P00-051/P00-052, decided 2026-11-08)

**Decision authority:** owner delegation, consistent with P00-075/P00-078/P00-079. Reversible, but adopting a different ciphersuite after groups exist is a group migration, not a config flip.

**Decision: the first release is classical-only.** The `draft-ietf-mls-pq-ciphersuites` feature stays disabled, which the P00-075 allowlist already enforces. No product surface may claim post-quantum protection.

### The three properties are not the same

The selected suite is `MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519`. Its components have different quantum exposure:

| Component | Primitive | Quantum exposure |
| --- | --- | --- |
| KeyPackage / Welcome establishment and TreeKEM path encryption | **X25519 HPKE KEM** | Broken by a sufficiently large quantum computer. **Retroactive:** traffic recorded today can be decrypted later (harvest-now-decrypt-later). |
| Leaf signature authentication | **Ed25519** | Also broken by such a machine, but **not retroactive**. Forging a signature requires the quantum computer to exist *at attack time*; recorded signatures do not become forgeable after the fact. |
| Epoch key schedule | HKDF-SHA256 over HPKE-derived secrets | Inherits the X25519 weakness transitively; the KDF itself is not the weak link. |
| Content encryption / hashing | AES-128-GCM, SHA-256 | Symmetric. Grover-style speedups reduce effective strength but do not break these at the chosen sizes; no urgent change is indicated. |

**The honest claim:** recorded MetoChat traffic could be decrypted in the future if a large enough quantum computer is built. Past membership authenticity cannot be retroactively forged. These are different statements and must not be collapsed into "quantum-safe" or "not quantum-safe".

### Alternatives rejected

- **Enable the draft PQ/hybrid suites now.** Several use provisional code points that upstream documents as subject to change (`0x004D`, `0x004F`, `0xF042`, …). Groups created on a provisional code point can become wire-incompatible with the final standard, and the draft path has no audit coverage for this project. Rejected.
- **Delay the release until standardized PQ MLS exists.** Indefinite delay against an unbounded timeline, while the current implementation has *no* professional FS/PCS at all. Shipping classical MLS is a strict improvement over the audited status quo. Rejected.
- **Compose a homemade hybrid KEM outside MLS.** Rejected by the standing rule against composing primitives into a protocol.

### Re-evaluation trigger

Revisit under **P11-003** only when both hold: `draft-ietf-mls-pq-ciphersuites` has progressed to a published RFC, and OpenMLS ships the suite **without** the draft feature gate. At that point the migration cost must be planned explicitly: an MLS group has one ciphersuite, so moving an existing conversation requires reinitialization or a new group, not a per-message switch.

## Performance expectations (owner-measured, no CI)

- KeyPackage generation/upload/replenishment cost and stock behavior.
- Commit latency and payload size at the approved group ceiling and device count.
- Application-message send/decrypt latency under weak network and reconnect.
- Local unlock/startup cost with an encrypted MLS storage provider.
- Past-epoch storage growth and catch-up behavior after long offline periods.
- Media upload/download memory and scratch cleanup.
- Push/background behavior without copied group state.

## KMP/module impact

- New Rust core crate owning OpenMLS; feature modules never see library types.
- `core:crypto`: narrow MLS adapter contracts and typed failures.
- `core:data`: group lifecycle, KeyPackage directory client, commit/proposal orchestration, outbox/receive atomicity, recovery.
- `core:database`: encrypted MLS-adjacent records, non-destructive schema evolution, coordination with the MLS storage provider.
- `core:domain`: use-case contracts and typed security outcomes.
- `core:network`: Supabase DS DTOs/RPC/Realtime/Storage boundaries.
- Platform source sets: vault, FFI loading, push, widget/share/NSE boundaries.
- Build: owner-run Rust cross-compilation for Android ABIs and an iOS XCFramework; no CI pipeline is introduced.

## Supabase impact

Additive surfaces are expected for: device credential directory and key-change history; KeyPackage publication and single-use claim; per-group ordered commit/proposal log; Welcome delivery; application-message relay and dedupe; attachment registry; push binding; recovery/linking metadata. RLS/grants enforce authorization but do not authenticate cryptographic identity, order commits correctly by themselves, or prove protocol correctness.

## Cost

- **Engineering:** Rust core + FFI, MLS lifecycle, DS ordering, vault-backed storage provider, credential validation, fork recovery, migration, and manual evidence.
- **Legal:** MIT library plus MPL-2.0/Apache-2.0 binding tooling; notices and the project `LICENSE` decision are still open (P00-011/P00-012).
- **Assurance:** owner manual validation is required; an independent review of MetoChat's integration is a separate owner decision (P00-018).
- **Operational:** more metadata rows, commit ordering work, and KeyPackage stock management.

## Open sub-decisions that still gate implementation

- Conversation-as-group / per-device-leaf model approval.
- ~~Ciphersuite, credential type, and wire-format policy.~~ Decided 2026-11-08 (P00-075); see "Selected protocol parameters".
- ~~AS/DS split and the Supabase commit-ordering guarantee.~~ Decided 2026-11-08 (P00-077); see ADR 0077.
- ~~Storage provider and encrypted-at-rest approach.~~ Decided 2026-11-08 (P00-078); the vault envelope itself remains ADR 0066.
- ~~Rust/UniFFI toolchain and owner-run mobile build procedure.~~ Decided 2026-11-08 (P00-079); see ADR 0076.
- ~~KeyPackage lifetime, last-resort, and replenishment policy.~~ Decided 2026-11-08 (P00-080); see ADR 0078 §1.
- ~~Past-epoch retention, out-of-order tolerance, and fork-resolution policy.~~ Decided 2026-11-08 (P00-081); see ADR 0078 §2.
- ~~Attachment key derivation (per-message content key vs MLS exporter).~~ Decided 2026-11-08 (P00-082); see ADR 0078 §3.
- Post-quantum posture, group ceiling, desktop scope, recovery default, notification trade-off, metadata claims, and independent-review requirement.

These are tracked as P00 tasks in `MetoChat_E2EE_Remediation_Roadmap.md`. None of them is implicitly approved by selecting OpenMLS.

## Migration and rollback consequences

- Expand schema before enabling new writes.
- Capability-gate conversation cutover; a conversation moves to MLS only when all participating devices support it.
- Preserve legacy history read-only; MLS group creation does not re-encrypt old messages.
- Rollback may stop new writes; it must not rewrite MLS history into legacy/plaintext or delete the migration ledger.
- Deployment is a separate owner action; a Git commit is not a live Supabase migration.

## Manual acceptance references

Roadmap gates M00–M10, especially P00 MLS feasibility, P02 credential/directory evidence, P03 MLS conversation evidence, P04 membership/epoch/fork evidence, P07 notification-boundary evidence, and P08 recovery evidence.
