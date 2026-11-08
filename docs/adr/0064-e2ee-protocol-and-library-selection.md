# ADR 0064: E2EE protocol and library selection

- **Status:** Proposed; libsignal path rejected by owner on 2026-11-08; alternative candidate pending (roadmap P00-010/P00-051/P00-053)
- **Date:** 2026-11-08
- **Owners:** security-architect, protocol-engineer, mobile-lead, backend-lead
- **Supersedes:** No accepted ADR yet. If approved, this ADR supersedes the shared-account-key direction in ADR 0052 for new-protocol devices and revises the protocol assumptions in ADRs 0048/0057/0059/0060.
- **Validation:** No build, device test, live deployment, or independent audit is claimed by this document.

## 2026-11-08 owner amendment: libsignal no-go

The owner stopped the libsignal path because AGPL/distribution obligations and upstream's unsupported-external-use posture create unacceptable project risk. This is a project risk decision, not a legal opinion.

Consequences:

- Do not add `signalapp/libsignal`, archived `libsignal-protocol-java`, or archived `libsignal-protocol-c` dependencies.
- Do not describe MetoChat as Signal-compatible or Signal-equivalent.
- Option B as originally written is blocked because no maintained permissive Signal Protocol implementation has been verified for this project.
- The next protocol decision must choose a maintained alternative with acceptable license, mobile binding path, audit/security history, and Supabase delivery-service fit.
- Rejecting libsignal does not reject the Double Ratchet design goal. It rejects this implementation path and any claim that primitive libraries alone are a complete protocol.

Primary alternative candidates recorded for P00-010:

1. **OpenMLS 0.9.2** — MIT, RFC 9420 MLS, independent SRLabs audit, active maintenance; Android/iOS targets are built upstream but not tested, and a project-owned mobile FFI/binding path is required. This would move DMs and groups toward MLS rather than Signal DM + Sender Keys.
2. **Matrix Rust SDK / matrix-sdk-crypto 0.19.1** — Apache-2.0, production-used in Element X, mobile bindings, Olm/Megolm through vodozemac; requires Matrix-shaped event/device semantics and explicit Megolm rotation limits.
3. **vodozemac 0.11.2** — Apache-2.0, audited Olm/Megolm ratchets; lower-level than matrix-sdk-crypto, official old bindings repository is unmaintained, and Megolm by itself lacks post-compromise security.
4. **mls-rs 0.57.0** — Apache-2.0 OR MIT, RFC 9420 conformance claim, active; no full third-party security audit is claimed upstream, so assurance is lower than OpenMLS unless separately reviewed.

No alternative is selected by this amendment. P00-010 remains open until the owner records the exact candidate/version and accepts the protocol/architecture consequences.

**Recommendation for P00-010:** approve **OpenMLS 0.9.2** as the primary feasibility candidate, not as an integrated dependency. It is MIT-licensed, implements RFC 9420, has an independent SRLabs audit, and its recent upstream advisories are patched by 0.9.2. The owner must explicitly accept the protocol pivot from Signal-family Option B to an MLS-based architecture, the project-owned mobile FFI/binding work, the Authentication Service/Delivery Service split, and manual Android/iOS feasibility evidence. If OpenMLS mobile feasibility fails, evaluate `matrix-sdk-crypto` 0.19.1 as the next candidate; do not fall back to libsignal, archived Signal libraries, Wire GPL core-crypto, or homemade primitive composition.

## Problem

MetoChat currently has application-layer content encryption, but the audited protocol does not provide professional direct-message forward secrecy (FS) or post-compromise security (PCS), does not isolate cryptographic devices, and uses a static group epoch key rather than a progressing sender chain. The team needs a protocol/library decision that is explicit enough to implement without guessing, while keeping Supabase as the backend and preserving legacy history read-only.

The decision must separate:

1. **Protocol goals:** asynchronous DM establishment, ratcheting, device authentication, group sender chains, recovery, and metadata limits.
2. **Library choice:** maintained implementation, license, mobile bindings, audit history, and integration risk.
3. **Assurance level:** owner manual validation is not an independent audit, and key history stored only by the operator is not independent key transparency.

## Alternatives

### Option A — Harden the current custom protocol

Keep the current P-256 static ECDH/HKDF/AES-GCM design and add local vault, device metadata, and safer Storage lifecycle.

- **Technical:** Lowest short-term migration effort; no new protocol library.
- **Security:** Does not create DM FS/PCS or a real group sender chain merely by adding vault/RLS. Custom protocol composition remains the dominant risk.
- **Performance:** Good; current messages are small and stateless.
- **KMP:** Fits existing `core:crypto` abstraction.
- **Supabase:** Minimal schema change.
- **Cost:** Low immediate engineering cost, high long-term security assurance cost.
- **Recommendation:** Reject as the professional-security target. It may remain only as a legacy decrypt/read-only path.

### Option B — Signal Protocol DMs + authenticated sender-chain groups

Use a maintained Signal Protocol implementation for DMs and a maintained sender-chain group design for the current small-group ceiling. Add per-device identity, protected local storage, authenticated key directory, generic push, explicit recovery, and registry-backed media lifecycle.

- **Technical:** DMs use established asynchronous establishment and Double Ratchet semantics. Groups use per-sender progressing chains distributed over pairwise authenticated channels. Membership/epoch changes are authenticated and trigger rotation.
- **Security:** Provides a credible path to DM FS/PCS and better group key isolation. It does not by itself hide membership/timing metadata, provide independent key transparency, or erase recipient copies.
- **Performance:** More local state and per-device fan-out than the current static design. Group distribution cost grows with member devices and epoch changes.
- **KMP:** Protocol state should be behind a narrow data/crypto adapter. Android/iOS bindings may be platform-specific; feature modules must not see library types.
- **Supabase:** Remains Auth/Postgres/Realtime/Storage/Edge/RLS backend. It stores public directory material, ciphertext envelopes, delivery metadata, and opaque backup/relay objects; it must not receive plaintext content or private keys.
- **Cost:** Medium/high engineering and manual validation cost. Licensing may be a blocker.
- **Recommendation:** Blocked by the 2026-11-08 libsignal no-go. Retain only as a historical comparison unless the owner later approves a maintained, legally acceptable Signal-family implementation. Do not add libsignal or archived Signal protocol libraries.

### Option C — MLS groups + stronger transparency/metadata architecture

Use MLS (RFC 9420/9750) for groups, with explicit Authentication Service and Delivery Service separation, and consider independent key-transparency witnesses and stronger metadata protections.

- **Technical:** Strong group epoch/TreeKEM model and large-group efficiency. Requires KeyPackage/Welcome/proposal/commit lifecycle and a clear AS/DS split.
- **Security:** Better standardized group PCS/FS properties at scale. Does not automatically solve identity authentication, metadata privacy, or operator rollback unless paired with independent transparency/auditing.
- **Performance:** Better for large groups; higher implementation and state-management complexity for the current product.
- **KMP:** Rust-based candidates require mobile FFI/binding validation.
- **Supabase:** Can act as Delivery Service, but not as the sole trust root for identity authenticity.
- **Cost:** Highest engineering, audit, and migration cost.
- **Recommendation:** Promoted to the primary alternative feasibility path after the libsignal no-go, through OpenMLS 0.9.2, but not selected until P00-010. If the owner approves MLS, DM/group scope, P03/P04 evidence, and P11 deferral boundaries must be explicitly revised rather than silently inherited from Option B.

## Historical technical sketch for Option B (blocked)

This sketch is retained for comparison only. It is not an approved implementation path after the 2026-11-08 libsignal NO-GO.

1. **DM protocol:** Signal Protocol family through a maintained implementation. No legally acceptable maintained candidate is currently approved.
2. **Group protocol:** Authenticated sender chains for the approved small-group ceiling. If P00-010 selects MLS, this group scope must be explicitly replaced/revised rather than silently retained.
3. **Identity:** Per-device cryptographic identity. Account authentication is not device approval. Shared account private-key linking is not the new-protocol model.
4. **Key directory:** Supabase stores public keys/bundles and append-only change history. Clients verify proofs and checkpoint history. First-seen keys remain unverified until the user completes the approved verification ceremony.
5. **Local storage:** Platform-protected key material and encrypted sensitive records. Protocol state and durable outbox/receive commits must be atomic.
6. **Notifications:** Generic remote push for the first new-protocol release. No copied Double Ratchet state in an iOS Notification Service Extension.
7. **Recovery:** Explicit recovery secret/device approval/history-transfer model. Identity recovery and history access are separate.
8. **Legacy:** Existing ciphertext remains readable through an isolated legacy decoder. New writes cannot silently downgrade to legacy/plaintext.

## Security properties and limits

- **FS and PCS are separate.** A protocol/library name is not evidence that MetoChat's integration preserves those properties under crash, retry, multi-device sync, backup, and notification paths.
- **Post-quantum posture is pending.** If PQXDH is selected, it must be through the maintained library and described as post-quantum establishment, not automatically post-quantum authentication. SPQR is not assumed.
- **Group metadata remains visible.** Sender Keys/sender chains do not implement Signal's private group system or MLS membership confidentiality.
- **Key transparency level:** Option B initially targets client-checkpoint tamper-evident history. Independent witness/auditor transparency is Option C unless separately approved.
- **Recipient copies:** Delete-for-everyone, expiration, account deletion, and device revocation cannot guarantee erasure of recipient plaintext exports, screenshots, or backups.

## Performance expectations

The implementation must measure, through owner manual procedures:

- DM send/decrypt latency under weak network and reconnect;
- prekey claim/replenishment behavior;
- group distribution at the approved maximum group size;
- local unlock/startup cost after vault/schema changes;
- media upload/download memory and scratch cleanup;
- push/background behavior without copied ratchet state.

No automated benchmark or CI gate is introduced by this ADR.

## KMP/module impact

- `core:crypto`: narrow protocol primitives/adapters; no feature-facing library types.
- `core:data`: key directory, session store, outbox/receive orchestration, recovery, media registry integration.
- `core:database`: encrypted local records and non-destructive schema evolution.
- `core:domain`: use-case contracts and typed security outcomes.
- `core:network`: Supabase DTOs/RPC/Realtime/Storage boundaries.
- Platform source sets/app extensions: vault, push, widget/share/NSE boundaries.
- Feature modules: security UX only through domain contracts.

## Supabase impact

Supabase remains the backend. Expected additive surfaces include device/public-key directory, prekey claim state, per-device envelopes, signed membership/epoch events, attachment registry, push binding, and recovery/linking metadata. RLS/grants must enforce authorization, but RLS alone does not authenticate cryptographic identity or prove protocol correctness.

## Cost

- Engineering: protocol adapter, vault, directory, group state, media lifecycle, recovery, migration, and manual evidence.
- Legal/licensing: candidate licenses and distribution obligations must be approved before dependency integration.
- Assurance: owner manual validation is required; independent review is a separate owner decision.
- Operational: more metadata rows and fan-out work; Storage cleanup must use registry + Storage API rather than direct SQL deletion.

## Recommendation

Do **not** proceed with libsignal. P00-009 records an owner **NO-GO** for the libsignal path on 2026-11-08. P00-010 must now record the owner's alternative protocol/library decision and exact candidate version.

The recommended primary feasibility candidate is **OpenMLS 0.9.2**. This is a recommendation, not an approved dependency or an integrated protocol. If approved, it changes the architecture toward MLS and requires explicit revision of DM/group scope, AS/DS responsibilities, mobile FFI, and manual evidence. Do not integrate a protocol dependency or enable new-protocol writes until the owner approves:

- P00-010: exact alternative library/version and protocol consequences;
- P00-011/P00-012: project license;
- P00-013: group ceiling and Option C trigger;
- P00-014: generic notifications;
- P00-015: desktop scope;
- P00-016: recovery default;
- P00-017: metadata/security claims;
- P00-018: independent review requirement;
- P00-051/P00-052: post-quantum posture;
- P00-053: group sender-chain implementation/license.

## Why not the alternatives?

Option A cannot meet the professional FS/PCS target without becoming a custom secure-messaging protocol. Original Option B is blocked because the maintained Signal implementation carries AGPL/distribution and unsupported-external-use risk that the owner rejected. Option C/MLS is now the primary alternative feasibility path because OpenMLS is MIT-licensed, RFC 9420-based, independently audited, and actively maintained; it is not automatically approved, and its mobile binding/storage/AS/DS costs remain explicit gates. Matrix `matrix-sdk-crypto` is the secondary candidate because it is Apache-2.0 and production-used on mobile, but it brings Matrix-shaped semantics and Megolm rotation limits. `vodozemac` alone is lower-level and its old official bindings repository is unmaintained. `mls-rs` is permissively licensed but lacks a full third-party audit claim. Wire `core-crypto` is GPL-3.0 and does not satisfy the owner's current copyleft-avoidance direction.

## Migration and rollback consequences

- Expand schema before enabling new writes.
- Capability-gate conversation cutover.
- Preserve legacy history read-only.
- A rollback may stop new writes; it must not rewrite new history into legacy/plaintext or delete the migration ledger.
- Deployment is a separate owner action; a Git commit is not a live Supabase migration.

## Manual acceptance references

Roadmap gates M00–M10, especially P00 feasibility/decision tasks, P03 DM protocol evidence, P04 group evidence, P07 notification boundary evidence, and P08 recovery evidence.
