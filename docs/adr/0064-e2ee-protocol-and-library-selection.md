# ADR 0064: E2EE protocol and library selection

- **Status:** Proposed; owner decision pending (roadmap P00-009/P00-010/P00-051/P00-053)
- **Date:** 2026-11-08
- **Owners:** security-architect, protocol-engineer, mobile-lead, backend-lead
- **Supersedes:** No accepted ADR yet. If approved, this ADR supersedes the shared-account-key direction in ADR 0052 for new-protocol devices and revises the protocol assumptions in ADRs 0048/0057/0059/0060.
- **Validation:** No build, device test, live deployment, or independent audit is claimed by this document.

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
- **Recommendation:** Preferred target, subject to owner approval of license, group library, group ceiling, notification trade-off, recovery model, and manual feasibility results.

### Option C — MLS groups + stronger transparency/metadata architecture

Use MLS (RFC 9420/9750) for groups, with explicit Authentication Service and Delivery Service separation, and consider independent key-transparency witnesses and stronger metadata protections.

- **Technical:** Strong group epoch/TreeKEM model and large-group efficiency. Requires KeyPackage/Welcome/proposal/commit lifecycle and a clear AS/DS split.
- **Security:** Better standardized group PCS/FS properties at scale. Does not automatically solve identity authentication, metadata privacy, or operator rollback unless paired with independent transparency/auditing.
- **Performance:** Better for large groups; higher implementation and state-management complexity for the current product.
- **KMP:** Rust-based candidates require mobile FFI/binding validation.
- **Supabase:** Can act as Delivery Service, but not as the sole trust root for identity authenticity.
- **Cost:** Highest engineering, audit, and migration cost.
- **Recommendation:** Defer unless group scale, assurance requirements, or product metadata goals justify it. Do not silently include MLS in the Option B release.

## Technical decision proposed for Option B

1. **DM protocol:** Signal Protocol family through a maintained implementation. The exact library/version is not selected by this ADR until P00-009/P00-010 are approved.
2. **Group protocol:** Authenticated sender chains for the approved small-group ceiling. The exact group implementation/version is not selected until P00-053 is approved.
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

Proceed with **Option B as the proposed target**, but do not integrate a protocol dependency or enable new-protocol writes until the owner approves:

- P00-009: libsignal/AGPL or alternative candidate go/no-go;
- P00-010: exact DM library/version;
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

Option A cannot meet the professional FS/PCS target without becoming a custom secure-messaging protocol. Option C is stronger for large groups and advanced assurance but is too broad for the current release unless the owner explicitly changes scope. Option B gives the clearest dependency-aware path while preserving Supabase and legacy history.

## Migration and rollback consequences

- Expand schema before enabling new writes.
- Capability-gate conversation cutover.
- Preserve legacy history read-only.
- A rollback may stop new writes; it must not rewrite new history into legacy/plaintext or delete the migration ledger.
- Deployment is a separate owner action; a Git commit is not a live Supabase migration.

## Manual acceptance references

Roadmap gates M00–M10, especially P00 feasibility/decision tasks, P03 DM protocol evidence, P04 group evidence, P07 notification boundary evidence, and P08 recovery evidence.
