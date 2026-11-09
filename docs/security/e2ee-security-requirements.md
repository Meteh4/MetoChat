# E2EE security requirements and finding traceability

- **Roadmap task:** P00-048
- **Date:** 2026-11-08
- **Status:** Requirement IDs are stable; wording revised 2026-11-08 for the owner-selected MLS baseline (OpenMLS 0.9.2, P00-010). Implementation and owner acceptance are tracked separately in `MetoChat_E2EE_Remediation_Roadmap.md`. Nothing here is implemented or validated.
- **Rule:** A requirement is not closed by source inspection, a commit, or an unchecked owner procedure. It closes only when the mapped implementation tasks and owner manual gate evidence are complete.

## 1. Ambiguous audit-title resolution

The original chat audit used MC identifiers. Two rows had uncertain retained titles. They are explicitly replaced by verified subject rows rather than inventing historical wording:

| Audit ID | Verified subject used for closure | Reason |
| --- | --- | --- |
| MC-017 | Link-preview/auxiliary metadata exposure | The verified code path is `UnfurlLinkUseCase` / `unfurl-link` and protected-chat URL handling. Closure is by the link-preview/metadata policy tasks, not by an invented old title. |
| MC-019 | Local erase/expiration/cache lifecycle | The verified subjects are owner erase, expiration, scratch/cache cleanup, and stale local previews. Closure is by P01/P05/P06 lifecycle tasks. |

MC-021 remains corrected: `SignOutScope.LOCAL` attempts current-session remote logout; the remaining work is offline/best-effort cleanup assurance and separate cryptographic device revocation.

## 2. Frozen security requirements

| SR ID | Requirement | Primary findings | Implementation tasks | Owner gate |
| --- | --- | --- | --- | --- |
| SR-01 | Private keys and sensitive local records are not persisted in plaintext; vault failure is fail-closed. | MC-006 | P01-001…P01-025 | M01 |
| SR-02 | New-protocol cryptographic identity is per-device (one MLS leaf credential/signature key per device), not a shared account private key. | MC-005 | P02-001…P02-008 | M02 |
| SR-03 | First-seen and changed keys are authenticated or explicitly unverified; silent trust substitution is blocked. | MC-004 | P02-009…P02-023 | M02 |
| SR-04 | Conversation history is protected by forward secrecy under the MLS epoch model, including actual deletion of past-epoch secrets. | MC-002 | P03-001…P03-034, P03-070a | M03 |
| SR-05 | Future communication recovers post-compromise security only after a clean update/commit round-trip the attacker cannot influence; FS is not treated as PCS. | MC-002 | P03-001…P03-034, P03-070b | M03 |
| SR-06 | MLS KeyPackages are claimed atomically for single use, expire, and are replenished without private-key upload; any last-resort reuse is explicit. | MC-002 | P03-012a…P03-023 | M03 |
| SR-07 | Serialized MLS ciphertext and group state commit atomically; unknown delivery never re-encrypts the same canonical ID at a different epoch. | MC-002, MC-024 | P03-035…P03-048 | M03 |
| SR-08 | Incoming messages/events deduplicate before a second protocol-state mutation and survive crash/reconnect. | MC-002 | P03-024…P03-034, P03-049…P03-056 | M03 |
| SR-09 | Group messages use the MLS epoch key schedule and per-message sender ratchet rather than a static epoch-wide content key. | MC-003 | P04-001…P04-010 | M04 |
| SR-10 | Group membership/epoch transitions are authorized by policy and cryptographically authenticated by the MLS commit plus client credential validation. | MC-007 | P04-004, P04-011…P04-020, P02-056…P02-059 | M04 |
| SR-11 | Removed or revoked leaves cannot derive future epoch secrets in any conversation, including DMs. | MC-005, MC-007 | P02-024…P02-027, P04-010, P04-016…P04-017 | M02, M04 |
| SR-12 | Wrong-epoch, commit-conflict, not-member, and untrusted-credential refusals remain typed and recover only within safe serialization boundaries. | MC-024 | P04-021…P04-030 | M04 |
| SR-13 | Group history/pin bootstrap distinguishes continuous membership, deleted past-epoch secrets, linking as a new leaf, and unavailable old epochs. | MC-018 | P04-031…P04-039, P08-040 | M04, M08 |
| SR-14 | Edit/delete/reaction/receipt/reply/forward/pin/poll/expiration actions are authenticated and audience-bound. | MC-013, MC-014, MC-019 | P05-001…P05-019 | M05 |
| SR-15 | Typing/presence-like ephemeral sender identity cannot be spoofed by another authorized participant. | MC-025 | P05-020…P05-022 | M05 |
| SR-16 | Protected message-content search stays local and does not send query text to Supabase. | MC-016 | P05-023…P05-027 | M05 |
| SR-17 | Link-preview and location external requests follow explicit privacy consent/default policy. | MC-017 | P05-028…P05-031, P05-048…P05-049 | M05 |
| SR-18 | Every retained protected media object has a durable registry reference before message/conversation commit. | MC-001 | P06-001…P06-011 | M06 |
| SR-19 | Encrypted attachment streams detect truncation/reorder/tampering and bind per-object content keys to the message audience; the media-FS asymmetry is disclosed rather than implied away. | MC-001 | P06-012…P06-021, P06-065 | M06 |
| SR-20 | Physical Storage deletion uses the Storage API with per-object confirmation, retry, and no direct SQL sweep. | MC-001 | P00-032, P00-086…P00-088, P06-022…P06-035 | M06 |
| SR-21 | Account deletion and DSAR cleanup use the same safe object lifecycle and disclose recipient-copy limits; catalog-row deletion is never reported to the user as erasure of physical bytes. | MC-001 | P00-092…P00-094, P06-036…P06-042 | M06 |
| SR-22 | MLS remote push payloads are generic and contain no protected content, display name, media key, or group state. | MC-015 | P07-009…P07-017 | M07 |
| SR-23 | Push registration is bound to account/device/installation and cannot be moved by token possession alone. | MC-015, MC-022 | P07-002…P07-008 | M07 |
| SR-24 | iOS NSE/widgets/share surfaces do not receive copied MLS group state, leaf private keys, KeyPackage private keys, or private identity keys. | MR-01, MC-015 | P07-018…P07-029, P07-043 | M07 |
| SR-25 | Backup/restore validates version, KDF parameters, account binding, key pair, and generation before activation. | MC-012, MC-023 | P08-001…P08-024, P08-058…P08-060 | M08 |
| SR-26 | Device linking approves a fresh device identity and adds a new MLS leaf without transferring an account private identity key. | MC-011, MC-005 | P08-025…P08-034 | M08 |
| SR-27 | History transfer is explicit, destination-bound, idempotent, and does not import live MLS group state. | MC-012, MC-018 | P08-035…P08-044 | M08 |
| SR-28 | Account switch/local erase is owner-scoped and fail-closed; stale work cannot write into a new owner. | MC-020, MC-019 | P01-026…P01-034 | M01 |
| SR-29 | Normal logout attempts current-session remote revoke, preserves other sessions, and retries failed cleanup under the original authority. | MC-021 | P02-029…P02-035 | M02 |
| SR-30 | Directory, KeyPackage, commit/proposal, message, action, push, backup, pairing, and Storage paths have server-side abuse bounds. | MC-022 | P02-036…P02-039, P03-023, P03-055, P04-030, P05-033, P06-021, P07-008, P07-017, P08-011, P08-032 | M09 |
| SR-31 | Room/schema evolution is non-destructive; unsupported downgrade fails visibly instead of dropping history. | MC-008 | P01-035…P01-041 | M01 |
| SR-32 | Distributed cryptographic dependencies have approved licenses, exact versions, notices, and unresolved-restriction tracking. | MC-010 | P00-009…P00-012, P00-019, P09-025, P09-046, P09-054 | M00, M09 |
| SR-33 | Delivery uses owner manual evidence; no CI/CD or automated test result is a hidden release gate. | MC-009 | P00-002…P00-007, P00-059…P00-060, P09-055 | M00, M09 |
| SR-34 | MLS writes are capability-gated per conversation and device; rollback stops writes without downgrading or deleting history. | MC-002, MC-003 | P09-001…P09-013 | M09 |
| SR-35 | Product/security claims disclose residual metadata, epoch-granular FS/PCS, and no post-quantum protection; they do not promise recipient-copy erasure or independent audit by default. Every published claim maps to an approved `product-claims-policy.md` row whose evidence gate has passed. | MC-014, MC-017 | P00-017, P09-014…P09-028, P09-047, P09-077, P09-078 | M09 |

| SR-36 | The Delivery Service provides one authoritative per-group commit order; divergent histories are detected as forks and recovered by a bounded authorized procedure. | MC-003, MC-007 | P00-077, P04-014, P04-029, P04-058…P04-067 | M04 |
| SR-37 | A Welcome is delivered and processed only after its commit is accepted, and joining validates the inviter, member set, and credentials before creating group state. | MC-002, MC-007 | P03-078…P03-085, P04-015, P04-063 | M03, M04 |
| SR-38 | The MLS storage provider is integrity-protected and encrypted at rest, and secret deletion is irrevocable; stored state is never trusted as unauthenticated input. | MC-006, MC-002 | P00-078, P01-001…P01-025, P03-025a…P03-025e, P03-030…P03-033 | M01, M03 |
| SR-39 | Leaf credentials are validated against the registered device identity on join and on Add/Update; the Delivery Service is not the sole identity authority. | MC-004, MC-005 | P00-077, P02-056…P02-064, P04-013 | M02, M04 |
| SR-40 | Past-epoch retention and out-of-order tolerance are explicit bounded policies balancing FS against offline catch-up, with a defined unavailable-history state. | MC-002, MC-018 | P00-081, P03-029, P03-032, P04-031…P04-038 | M03, M04 |
| SR-41 | The Rust/FFI boundary contains panics, bounds untrusted deserialization, and clears secret material crossing into managed memory; debug/draft crypto features stay disabled in shipped builds. | MC-006, MC-010 | P00-075, P00-079, P00-084, P03-004…P03-008, P03-034, P03-086…P03-088 | M00, M03 |
| SR-42 | History backup is a separate opt-in product from identity recovery; disabling it leaves no backup and no plaintext path, the operator cannot reset or recover it, and no claim asserts an HSM, an attempt limit, or parity with another product. | MC-012, MC-023 | P00-016, P08-035, P08-058, P08-062…P08-069, P09-020 | M08, M09 |
| SR-43 | New-suite message content is never handed to the OS notification layer from a background surface; content appears only on in-app/widget surfaces after the main app's authenticated receive commit, and the OS-storage boundary and legacy asymmetry are disclosed. | MC-015, MR-01 | P00-014, P07-011, P07-020…P07-029, P07-045, P07-046 | M07, M09 |

## 3. Finding-to-requirement index

| Finding | Requirements |
| --- | --- |
| MC-001 | SR-18, SR-19, SR-20, SR-21 |
| MC-002 | SR-04, SR-05, SR-06, SR-07, SR-08, SR-34, SR-37, SR-38, SR-40 |
| MC-003 | SR-09, SR-34, SR-36 |
| MC-004 | SR-03, SR-39 |
| MC-005 | SR-02, SR-11, SR-26, SR-39 |
| MC-006 | SR-01, SR-38, SR-41 |
| MC-007 | SR-10, SR-11, SR-36, SR-37, SR-39 |
| MC-008 | SR-31 |
| MC-009 | SR-33 |
| MC-010 | SR-32, SR-41 |
| MC-011 | SR-26 |
| MC-012 | SR-25, SR-27, SR-42 |
| MC-013 | SR-14 |
| MC-014 | SR-14, SR-35 |
| MC-015 | SR-22, SR-23, SR-24, SR-43 |
| MC-016 | SR-16 |
| MC-017 | SR-17, SR-35 |
| MC-018 | SR-13, SR-27, SR-40 |
| MC-019 | SR-14, SR-28 |
| MC-020 | SR-28 |
| MC-021 | SR-29 |
| MC-022 | SR-30 |
| MC-023 | SR-25, SR-42 |
| MC-024 | SR-07, SR-12 |
| MC-025 | SR-15 |
| MR-01 | SR-24, SR-43 |

## 4. Change control

- New requirements receive new SR IDs; do not reuse a closed ID for a different property.
- SR-36…SR-41 were added on 2026-11-08 for the MLS baseline (roadmap P00-072). Existing IDs kept their subject and were reworded from Signal/prekey/sender-chain terms to MLS terms; none was closed or marked validated by that revision.
- **SR-42** was added on 2026-11-08 for the P00-016 recovery default (ADR 0079). SR-25 keeps its validation subject; SR-42 covers the product boundary and the forbidden claims, which SR-25 did not address. No requirement was closed or marked validated.
- **SR-43** was added on 2026-11-08 for the P00-014 generic-push decision (ADR 0080). SR-22 keeps its provider-payload subject and SR-24 keeps its extension-secret subject; SR-43 covers the OS notification-storage boundary, which neither addressed. No requirement was closed or marked validated.
- **SR-35** was reworded on 2026-11-08 for P00-017 to add the evidence-gate mapping requirement. Its subject (claims must not exceed reality) is unchanged; no new SR ID was consumed because no new property was introduced.
- If a requirement is descoped, record the owner decision and narrow product claims.
- If manual acceptance fails, keep the owner checkbox unchecked and add an atomic fix task linked to the SR ID.
