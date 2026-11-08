# E2EE security requirements and finding traceability

- **Roadmap task:** P00-048
- **Date:** 2026-11-08
- **Status:** Frozen requirement IDs for the Option B remediation roadmap. Implementation and owner acceptance are tracked separately in `MetoChat_E2EE_Remediation_Roadmap.md`.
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
| SR-02 | New-protocol cryptographic identity is per-device, not a shared account private key. | MC-005 | P02-001…P02-008 | M02 |
| SR-03 | First-seen and changed keys are authenticated or explicitly unverified; silent trust substitution is blocked. | MC-004 | P02-009…P02-023 | M02 |
| SR-04 | DM history is protected by forward secrecy under the selected protocol's documented compromise model. | MC-002 | P03-001…P03-034, P03-070a | M03 |
| SR-05 | DM future communication recovers post-compromise security after the selected protocol's clean round-trip conditions. | MC-002 | P03-001…P03-034, P03-070b | M03 |
| SR-06 | One-time prekeys are claimed atomically and replenished without private-key upload. | MC-002 | P03-012…P03-023 | M03 |
| SR-07 | Serialized ciphertext and protocol state commit atomically; unknown delivery never re-encrypts the same canonical ID. | MC-002, MC-024 | P03-035…P03-048 | M03 |
| SR-08 | Incoming messages/events deduplicate before a second protocol-state mutation and survive crash/reconnect. | MC-002 | P03-024…P03-034, P03-049…P03-056 | M03 |
| SR-09 | Group messages use progressing sender chains rather than a static epoch-wide content key. | MC-003 | P04-001…P04-010 | M04 |
| SR-10 | Group membership/epoch transitions are authorized and cryptographically authenticated. | MC-007 | P04-004, P04-011…P04-020 | M04 |
| SR-11 | Removed or revoked devices cannot receive future group distributions or new DM envelopes. | MC-005, MC-007 | P02-024…P02-027, P04-010, P04-016…P04-017 | M02, M04 |
| SR-12 | Stale epoch/member-key refusals remain typed and recover only within safe serialization boundaries. | MC-024 | P04-021…P04-030 | M04 |
| SR-13 | Group history/pin bootstrap distinguishes continuous membership, cache eviction, linking, and unavailable old keys. | MC-018 | P04-031…P04-039, P08-040 | M04, M08 |
| SR-14 | Edit/delete/reaction/receipt/reply/forward/pin/poll/expiration actions are authenticated and audience-bound. | MC-013, MC-014, MC-019 | P05-001…P05-019 | M05 |
| SR-15 | Typing/presence-like ephemeral sender identity cannot be spoofed by another authorized participant. | MC-025 | P05-020…P05-022 | M05 |
| SR-16 | Protected message-content search stays local and does not send query text to Supabase. | MC-016 | P05-023…P05-027 | M05 |
| SR-17 | Link-preview and location external requests follow explicit privacy consent/default policy. | MC-017 | P05-028…P05-031, P05-048…P05-049 | M05 |
| SR-18 | Every retained protected media object has a durable registry reference before message/conversation commit. | MC-001 | P06-001…P06-011 | M06 |
| SR-19 | Encrypted attachment streams detect truncation/reorder/tampering and bind keys to the message audience. | MC-001 | P06-012…P06-021 | M06 |
| SR-20 | Physical Storage deletion uses the Storage API with per-object confirmation, retry, and no direct SQL sweep. | MC-001 | P00-032, P06-022…P06-035 | M06 |
| SR-21 | Account deletion and DSAR cleanup use the same safe object lifecycle and disclose recipient-copy limits. | MC-001 | P06-036…P06-042 | M06 |
| SR-22 | New-suite remote push payloads are generic and contain no protected content, display name, media key, or session state. | MC-015 | P07-009…P07-017 | M07 |
| SR-23 | Push registration is bound to account/device/installation and cannot be moved by token possession alone. | MC-015, MC-022 | P07-002…P07-008 | M07 |
| SR-24 | iOS NSE/widgets/share surfaces do not receive copied new-suite ratchet state or private identity keys. | MR-01, MC-015 | P07-018…P07-029, P07-043 | M07 |
| SR-25 | Backup/restore validates version, KDF parameters, account binding, key pair, and generation before activation. | MC-012, MC-023 | P08-001…P08-024, P08-058…P08-060 | M08 |
| SR-26 | Device linking approves a fresh device identity without transferring an account private identity key. | MC-011, MC-005 | P08-025…P08-034 | M08 |
| SR-27 | History transfer is explicit, destination-bound, idempotent, and does not import live ratchet state. | MC-012, MC-018 | P08-035…P08-044 | M08 |
| SR-28 | Account switch/local erase is owner-scoped and fail-closed; stale work cannot write into a new owner. | MC-020, MC-019 | P01-026…P01-034 | M01 |
| SR-29 | Normal logout attempts current-session remote revoke, preserves other sessions, and retries failed cleanup under the original authority. | MC-021 | P02-029…P02-035 | M02 |
| SR-30 | Directory, prekey, message, action, push, backup, pairing, and Storage paths have server-side abuse bounds. | MC-022 | P02-036…P02-039, P03-023, P03-055, P04-030, P05-033, P06-021, P07-008, P07-017, P08-011, P08-032 | M09 |
| SR-31 | Room/schema evolution is non-destructive; unsupported downgrade fails visibly instead of dropping history. | MC-008 | P01-035…P01-041 | M01 |
| SR-32 | Distributed cryptographic dependencies have approved licenses, exact versions, notices, and unresolved-restriction tracking. | MC-010 | P00-009…P00-012, P00-019, P09-025, P09-046, P09-054 | M00, M09 |
| SR-33 | Delivery uses owner manual evidence; no CI/CD or automated test result is a hidden release gate. | MC-009 | P00-002…P00-007, P00-059…P00-060, P09-055 | M00, M09 |
| SR-34 | New-suite writes are capability-gated; rollback stops writes without downgrading or deleting history. | MC-002, MC-003 | P09-001…P09-013 | M09 |
| SR-35 | Product/security claims disclose residual metadata and do not promise recipient-copy erasure or independent audit by default. | MC-014, MC-017 | P09-014…P09-028, P09-047 | M09 |

## 3. Finding-to-requirement index

| Finding | Requirements |
| --- | --- |
| MC-001 | SR-18, SR-19, SR-20, SR-21 |
| MC-002 | SR-04, SR-05, SR-06, SR-07, SR-08, SR-34 |
| MC-003 | SR-09, SR-34 |
| MC-004 | SR-03 |
| MC-005 | SR-02, SR-11, SR-26 |
| MC-006 | SR-01 |
| MC-007 | SR-10, SR-11 |
| MC-008 | SR-31 |
| MC-009 | SR-33 |
| MC-010 | SR-32 |
| MC-011 | SR-26 |
| MC-012 | SR-25, SR-27 |
| MC-013 | SR-14 |
| MC-014 | SR-14, SR-35 |
| MC-015 | SR-22, SR-23, SR-24 |
| MC-016 | SR-16 |
| MC-017 | SR-17, SR-35 |
| MC-018 | SR-13, SR-27 |
| MC-019 | SR-14, SR-28 |
| MC-020 | SR-28 |
| MC-021 | SR-29 |
| MC-022 | SR-30 |
| MC-023 | SR-25 |
| MC-024 | SR-07, SR-12 |
| MC-025 | SR-15 |
| MR-01 | SR-24 |

## 4. Change control

- New requirements receive new SR IDs; do not reuse a closed ID for a different property.
- If a requirement is descoped, record the owner decision and narrow product claims.
- If manual acceptance fails, keep the owner checkbox unchecked and add an atomic fix task linked to the SR ID.
