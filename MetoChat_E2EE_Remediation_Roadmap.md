# MetoChat — E2EE Remediation Roadmap

> **Version:** 2.2 — MLS-aligned atomic, manually validated implementation plan  
> **Baseline:** `b2596ec2716ebd08efb5904c74f24e06b09d41bf`  
> **Prepared:** 2026-11-08  
> **Status:** Planning document; completeness review and MLS realignment applied on 2026-11-08; no security implementation or device validation is implied by this file  
> **Delivery policy:** No CI/CD. All validation is performed manually by the project owner.


## Navigation and phase map

| Phase | Focus | Exit gate |
| --- | --- | --- |
| P00 | Decisions, policy alignment, live backend inventory, containment, feasibility | M00 |
| P01 | Vault, encrypted persistence, owner isolation, Room safety | M01 |
| P02 | Per-device identity, authenticated directory, revocation, logout cleanup | M02 |
| P03 | MLS conversation messaging, KeyPackages, atomic group state/outbox, Welcome/join | M03 |
| P04 | MLS membership, commits/epochs, DS ordering, fork recovery, history | M04 |
| P05 | Encrypted actions, typing, local search, link/location/kind privacy | M05 |
| P06 | Attachment registry, encrypted media, Storage API lifecycle, account/DSAR cleanup | M06 |
| P07 | Generic push, device-bound tokens, NSE/widget/share-extension boundary | M07 |
| P08 | Recovery, backup validation, secure linking, history transfer | M08 |
| P09 | Compatibility, privacy/security documentation, manual release candidate | M09 |
| P10 | Owner-controlled release and observation | M10 |
| P11 | Deferred advanced assurance: PQ suites, independent transparency, metadata protection, rich notifications | Separate owner decision |

Task IDs are stable labels after the v2.1 completeness review and the v2.2 MLS realignment. A lowercase suffix means an originally compound procedure was split into atomic checks; it does not indicate a subtask that can be skipped independently. Unchecked phase-review tasks were moved to the end of their phase and given final sequential IDs before owner tracking began.

## 1. Purpose and execution contract

This roadmap turns the read-only E2EE audit into separately implementable, individually checkable tasks. It covers the current cryptographic protocol, identity and devices, local persistence, Supabase authorization, groups, message actions, attachments, retention, notifications, recovery, migration, and release decisions.

**Protocol baseline amended 2026-11-08:** the owner rejected the libsignal path (P00-009 NO-GO) and then **selected MLS (RFC 9420) implemented by OpenMLS 0.9.2 (MIT)** in P00-010. Original Option B (Signal-family DMs + sender-chain groups) is retired. A conversation — including a DM — is an MLS group, and every approved device is a leaf. Supabase remains the backend and acts as the **Delivery Service** (KeyPackage directory, ordered commit log, Welcome delivery, message relay), not as the sole Authentication Service. Per-device identities, protected local storage, generic push, explicit recovery, and legacy read-only history remain goals. **No protocol dependency has been added and no build, device test, or deployment has been performed.** MLS-specific parameters remain open owner decisions (P00-074…P00-082).

### 1.1. Binding changes requested by the project owner

1. Save the roadmap as a Markdown (`.md`) file in the project. “MD5” is interpreted as a request for Markdown, not a checksum file.
2. Do **not** add CI/CD workflows, hosted runners, automated deployment pipelines, or CI-based release gates.
3. The **project owner performs all validation manually**, using their own devices and development tools. This includes compilation/installation, functional checks, security-negative checks, backend checks, regression checks, and release checks.
4. Do not add automated test suites, test runners, fuzz harnesses, coverage gates, or agent-run validation as work required by this roadmap. Existing test files and tools are not deleted merely because they are outside this delivery process.
5. Split implementation work into atomic checkbox tasks. A task must have one concrete change or decision and an observable completion result. Manual acceptance procedures are also individually checkable, but are assigned exclusively to the owner.
6. Keep Supabase. Do not replace it with another backend.
7. Do not describe planned capabilities as implemented, tests as passed, or a deployed Supabase state as verified without evidence.

The initial creation of this roadmap and the corresponding process-policy clarification do not implement any security fix. Security implementation and owner-validation checkboxes start unchecked. Documentation/policy tasks actually completed while creating this file are marked completed below.

### 1.2. Task labels and checkbox semantics

- **[IMPL]**: one bounded code, schema, configuration, or documentation change, assigned to the implementing developer/agent when implementation is separately requested. A task is atomic only if it names one action, one target/artifact, and one observable completion result.
- **[OWNER]**: one manual procedure or one explicit project-owner decision. Multi-platform, multi-scenario, or multi-artifact procedures are split into separate checkboxes. The agent must not perform or silently check this item.
- **[DECISION]**: a decision that requires the owner's recorded approval; alternatives and consequences must be visible.
- **Acceptance:** the observable result required to check the associated implementation task. It is a specification, not a claim of success.
- **MANUAL acceptance:** a separate owner-run procedure with its own checkbox. An implementation checkbox does not mean that procedure passed.

Use only these states:

| State | Notation | Meaning |
| --- | --- | --- |
| Pending | `- [ ]` | Not completed; this includes blocked work. Add `BLOCKED: reason` after the task without checking it. |
| Completed | `- [x]` | The task's own result exists. For an OWNER validation item, the owner actually performed it and recorded the result. |
| Not applicable | `- [ ]` plus `N/A: reason; approved by owner` | Excluded only after an explicit scope decision. Never count this as a passed test. |

Do not check a phase heading, infer completion from a merged commit, or mark a manual security check complete because the code “looks correct.” Failed validation stays unchecked and links to a newly added atomic fix task. Preserve task IDs when editing the roadmap after v2.1. Suffix IDs such as `P09-037a` are atomic siblings created by the completeness review, not nested optional steps.

### 1.3. Progress tracking

The progress snapshot below is a manually maintained snapshot, not an automatically generated metric. Count only task lines beginning with `- [ ]` or `- [x]`; acceptance descriptions are not additional tasks.

`completion = checked tasks / (all tasks - explicitly approved N/A tasks) × 100`

Also track **owner-validated progress separately**: checked OWNER manual-procedure tasks divided by applicable OWNER manual-procedure tasks. There are 451 IMPL tasks, 283 OWNER manual procedures, 50 OWNER decisions, and 11 phase gates. A large implementation percentage is not a security-readiness percentage. Phase gates are mandatory checkpoints, not percentages.

<!-- PROGRESS_SNAPSHOT_START -->
| Phase | Total tasks | Completed | Applicable remaining |
| --- | ---: | ---: | ---: |
| P00 | 122 | 70 | 52 |
| P01 | 60 | 3 | 57 |
| P02 | 63 | 0 | 63 |
| P03 | 95 | 0 | 95 |
| P04 | 66 | 0 | 66 |
| P05 | 49 | 0 | 49 |
| P06 | 64 | 0 | 64 |
| P07 | 46 | 0 | 46 |
| P08 | 68 | 0 | 68 |
| P09 | 105 | 3 | 102 |
| P10 | 34 | 0 | 34 |
| P11 | 12 | 0 | 12 |
| M00–M10 gates | 11 | 0 | 11 |
| **Total** | **795** | **76** | **719** |

Counts include the deferred P11 tasks until the owner explicitly marks them N/A. Completed items include documentation/policy work, P00 implementation artifacts, and explicitly recorded owner decisions; no owner manual device/backend validation is claimed.
<!-- PROGRESS_SNAPSHOT_END -->

Update this snapshot when reviewing progress. Record the review date here: `2026-11-09 — owner Room export landed (P01-035); P00-106/109 schema checks; P00-110 M00 briefing; P00-111 inventory values filed for ratification; P00-112 claims-policy count corrected; P00-113 host-spike procedure corrected after owner attempt; P00-114 non-optional dependency inventory; owner decided P00-108 (removed) and deferred P00-090 pending P00-092; M00 still unchecked`.

### 1.4. Dependency and release discipline

- P00 decisions and containment precede protocol implementation.
- P01 local protection and schema safety precede storing new protocol secrets.
- P02 identity/directory invariants (leaf credentials, validation policy) precede any MLS group creation.
- P03 establishes the MLS conversation adapter, KeyPackage lifecycle, and atomic group state; P04 builds membership/epoch/fork handling on that same adapter, not on pairwise sessions.
- P04 groups, P05 actions, and P06 media can overlap only after their stated interfaces are stable.
- P07 generic push and P08 recovery depend on the new device model; neither may copy private identity keys, leaf private keys, or MLS group state as a shortcut. A new device joins as a new leaf.
- P09 cutover requires all applicable feature gates and owner evidence. P10 is the owner's release decision, not an automated deployment.
- P11 post-quantum MLS ciphersuites, independent key-transparency witnesses, stronger metadata protection, and richer notification decryption are deferred options, not hidden requirements for the MLS baseline release.
- Work in small changes on the current Arena session branch. Do not create a different branch for this session. A commit/push is not deployment and not validation.
- **Owner instruction, 2026-11-08:** after every newly completed atomic implementation task, commit only that task's changes and immediately push the fixed Arena session branch before starting another task. Record the task ID, commit hash, branch, and push result in `docs/qa/e2ee-owner-handoff.md`. If push fails, stop new task work and report the blocker; never work around it by changing branches or force-pushing.
- **Owner command handoff:** after every atomic task, provide all commands the owner should run locally, with working directory, platform/tool prerequisites, expected result, and feedback to report. Explicitly say when no runtime command is needed. The agent does not run owner builds/tests; OWNER checkboxes remain open until the owner reports actual results. The cumulative log and latest response must both identify outstanding commands.
- A backend migration or Edge Function change requires an explicit owner-approved deployment step. Never infer live state from a file in `supabase/migrations` or `supabase/functions`.
- Schema work uses expand → compatible clients → controlled new writes → contract. Never erase history or the migration ledger to make a rollback convenient.

### 1.5. Manual evidence rules

The owner may keep evidence outside Git in a private folder. Link an evidence identifier from the relevant task rather than committing sensitive captures. Record: date; app commit/build; platform and OS; device model; Supabase environment; account/device aliases; procedure ID; expected/actual result; pass/fail; and a redacted screenshot/log reference if useful.

Never put plaintext messages, private keys, recovery words, passwords, access/refresh tokens, service-role keys, push credentials, or unredacted personal data in this roadmap or committed evidence. Use synthetic accounts and non-sensitive messages. An unavailable second device or platform is `BLOCKED`, not `PASS`. Passing on Android does not pass the corresponding iOS check.

A single owner device can validate local behavior and some server interactions. It cannot establish cross-device race behavior, real cross-platform interoperability, or remote push behavior by itself. Those checks require additional owner-controlled devices/accounts or remain explicitly blocked.

## 2. Architecture decisions to approve before implementation

Each decision record must contain: problem; alternatives; technical decision; security properties and limits; performance; KMP/module impact; Supabase impact; cost; recommendation; why alternatives were rejected; migration/rollback consequences; and manual acceptance references. Use the repository's actual ADR sequence, starting at 0064 unless a newer ADR exists when work begins.

| Proposed ADR | Decision | Default recommendation |
| --- | --- | --- |
| 0064 | Protocol/library/licensing selection | **Accepted 2026-11-08:** MLS (RFC 9420) via OpenMLS 0.9.2 (MIT); libsignal NO-GO; no homemade protocol; parameters still open |
| 0065 | Account/device identity, MLS credentials, and authenticated key directory | One leaf credential/signature key per device; client-side credential validation; no shared account private key |
| 0066 | Vault, encrypted local persistence, and Room safety | **Accepted 2026-11-08:** platform root → owner RMK → per-record keys; iOS `AfterFirstUnlockThisDeviceOnly`; desktop L1 via the OS credential store with no plaintext fallback (P01-056); encrypted records rather than whole-database encryption; destructive downgrade removed before protocol state exists |
| 0067 | MLS conversation adapter, atomic group-state store, and outbox | One ciphertext per group message; AAD context binding; commit group state and durable message atomically |
| 0068 | MLS membership, epochs, DS ordering, and fork recovery | Authenticated commits with validated credentials; total per-group commit order; Welcome after commit; bounded fork recovery |
| 0069 | Encrypted actions, search, and metadata | Append-only events; audience binding; local content search; explicit metadata policy |
| 0070 | Attachment registry and Storage lifecycle | Durable references; authenticated streams; Storage API deletion; reconciled cleanup |
| 0071 | Push and notification-extension boundary | Generic push first; no copied MLS group state or leaf private keys in an extension; product boundary fixed by ADR 0080 |
| 0072 | Recovery, linking, and history transfer | Recovery secret plus device approval; private identity keys stay device-bound |
| 0073 | Compatibility, cutover, and legacy retirement | Read-only legacy history; capability-gated new writes; no silent downgrade |
| 0074 | Manual-only delivery and release assurance | **Accepted 2026-11-08 (P00-060):** owner-run device/backend gates; no CI/CD or automated test requirement; ratifies the owner's standing instruction and is not an independent audit |
| 0075 | Transparency level and deferred advanced assurance | Tamper-evident history with client checkpoints in the MLS baseline; independent witnesses deferred to P11 |
| 0076 | Rust MLS core and mobile FFI boundary | **Accepted 2026-11-08 (P00-079):** UniFFI-generated Kotlin/Swift bindings; opaque secret handles; `catch_unwind` at every exported entry; owner-run cross-compilation |
| 0077 | MLS AS/DS split and commit ordering | **Accepted 2026-11-08 (P00-077):** Supabase is a strongly consistent Delivery Service that orders but does not validate commits; the Authentication Service is client-enforced |
| 0078 | MLS operational policy | **Accepted 2026-11-08:** KeyPackage lifecycle (P00-080), epoch retention/out-of-order/fork recovery (P00-081), per-object attachment content keys (P00-082), and the 150-leaf ceiling (P00-013) |
| 0079 | Recovery default and history-backup boundary | **Accepted 2026-11-08 (P00-016):** WhatsApp-referenced shape — separate opt-in history backup, one 256-bit user-held Recovery Secret with domain-separated uses, new leaf on identity recovery, no plaintext fallback; HSM-dependent password and passkey routes refused for now |
| 0080 | Generic push and preview boundary | **Accepted 2026-11-08 (P00-014):** generic remote payloads and background rendering; content only on in-app/widget surfaces after the main app's authenticated commit; no MLS state or access token in the NSE; rich-preview designs deferred on scope |
| 0081 | Interim Storage erasure containment | **Accepted 2026-11-09 (P00-097, owner delegation):** journal object identity before the three remaining unsafe erasure paths destroy the path index; fail-closed, operator-only, deletes/restores nothing. Option B rejected because `avatars`/`link-previews` are public buckets; Option C deferred to P06. Artifact unvalidated and unapplied; fail-closed blocks all Storage deletion, not just account deletion |

ADR 0052 currently accepts shared-key linking. It must be explicitly superseded by an approved per-device decision; do not silently rewrite its historical acceptance. ADRs 0048, 0050, 0057, 0059, and 0060 also need a documented relationship to the new decisions. Existing accepted UX behavior is not proof of protocol security.

### 2.1. Security limits that remain after implementation

Supabase/provider operators can still observe account identifiers, device registrations, public keys, membership/authorization relationships, conversation routing identifiers, message timing/sizes, attachment existence/sizes, push tokens, and network metadata unless a specific later design hides a particular field. E2EE does not hide all metadata. Device compromise after decryption, recipient exports/screenshots, and explicitly transferred history remain outside a promise to erase every recipient copy. Forward secrecy (FS), post-compromise security (PCS), authenticated identity, backup recovery, and metadata privacy are different properties and must be described separately. Under ADR 0079 a history backup is a separate opt-in product: the operator cannot reset or recover it, a recovery secret is not itself a backup, and backed-up content retains plaintext access beyond the point where MLS epoch secrets were deleted. Under ADR 0080 generic push hides content from the provider and from OS notification storage, but not the existence, timing, size, or target of a notification; legacy conversations retain rich previews until retirement.

## 3. Finding and source coverage

The MC identifiers below refer to the chat audit, not to identifiers in the older repository audit files. Where an earlier number's exact title was not retained, the row names the verified subject rather than inventing a title. Live exploitation and deployed Supabase behavior were not established by the read-only review.

| Finding/subject | Primary closure work | Owner gate |
| --- | --- | --- |
| MC-001 — retention, account deletion, DSAR and Storage references | P00 containment; P06 registry/lifecycle | M06, M09 |
| MC-002 — no DM FS/PCS | P03 | M03 |
| MC-003 — static group epoch key | P04 | M04 |
| MC-004 — unauthenticated first key/TOFU trust | P02 verification/history; P03/P04 key-change handling | M02, M03, M04 |
| MC-005 — shared account private key; device isolation | P01/P02/P08 | M02, M08 |
| MC-006 — plaintext local keys and sensitive persistence | P01 | M01 |
| MC-007 — server-trusted group roster | P04 authenticated membership | M04 |
| MC-008 — destructive Room downgrade/schema history | P01 | M01 |
| MC-009 — no CI | **Closed as a delivery requirement by owner instruction**, not falsely marked as implemented CI; P00 policy alignment | M00 |
| MC-010 — missing project license | P00 legal decision and license text | M00 |
| MC-011 — pairing/linking trust | P08 | M08 |
| MC-012 — backup/recovery limitations | P08 | M08 |
| MC-013 — edit/audience binding | P05 | M05 |
| MC-014 — action/receipt metadata | P05 | M05 |
| MC-015 — notification content exposure | P07 | M07 |
| MC-016 — encrypted content search boundary | P05; preserve existing local-only behavior where verified | M05 |
| MC-017 — verified subject replacement: link-preview/auxiliary metadata exposure | P05 policy and P09 privacy review; see `docs/security/e2ee-security-requirements.md` | M05, M09 |
| MC-018 — group history/pins/linked-device bootstrap | P04/P08 | M04, M08 |
| MC-019 — verified subject replacement: local erase/expiration/cache lifecycle | P01/P05/P06; see `docs/security/e2ee-security-requirements.md` | M01, M05, M06 |
| MC-020 — account-owner erase/switch safety | P01 | M01 |
| MC-021 — corrected logout finding | P02; current-session remote logout already attempted; fix cleanup assurance only | M02 |
| MC-022 — rate-limit/abuse controls | P02/P06/P07/P09 | M02, M09 |
| MC-023 — backup/import version, key-pair and activation validation | P08 | M08 |
| MC-024 — stale group epoch collapsed to generic failure | P04 | M04 |
| MC-025 — client-supplied typing sender | P05 | M05 |
| MR-01 — stateful protocol state (MLS group state) incompatible with a copied/stateless NSE model | P00/P07 | M07 |

### 3.1. Important audit corrections

- **Logout:** `SignOutScope.LOCAL` means the current server session, not local-storage-only deletion. supabase-kt 3.8.0 posts logout with `scope=local` before clearing its session. Normal logout must not be changed to GLOBAL. Remaining work concerns offline/best-effort cleanup, honest outcome reporting, and cryptographic device revocation as a separate operation. An already issued access JWT can remain usable until expiry; manual checks must account for that boundary.
- **Storage:** direct SQL deletion is present in repository definitions. Depending on deployed Storage protections, it may fail or remove metadata while leaving physical objects. The audit did not prove live data loss. Supabase documents Storage API deletion as the supported lifecycle path.
- **Group history:** a 16-entry local epoch cache does not by itself prove permanent history loss. An authorized old delivery may be fetched again. Missing pins after restore/linking and membership eligibility are separate constraints.
- **Search:** `SearchMessagesUseCase` already documents local-only search for sealed conversations. Preserve and manually verify this behavior; do not create a fictional finding that all current searches send plaintext to Supabase.

### 3.2. Code anchors for implementation orientation

Paths are starting points at the baseline, not a promise that line numbers stay stable.

| Area | Existing anchors |
| --- | --- |
| Primitive protocol and backup | `core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/CryptoPlatform.kt`, `CryptoPrimitives.kt`, `GroupMessageCipher.kt`, `GroupMessageSignature.kt`, `KeyBackupModels.kt` |
| Key lifecycle | `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/E2eeKeyManager.kt`, `MetadataCryptoKeyStore.kt`, `SupabaseKeyBackupRepository.kt`, `SupabaseDeviceLinkRepository.kt` |
| Group state | `GroupSenderKeyDistributor.kt`, `GroupMessageCipherSession.kt`, `PersistentGroupKeySessionStore.kt`, `PersistentGroupMemberKeyPins.kt` in the same E2EE package |
| Send/receive | `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OfflineFirstMessageRepository.kt`, `OutboxWriter.kt`, `Delivery.kt`, `MessageSendConfirmation.kt`, `SealedAttachments.kt` |
| Owner/local database | `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/local/LocalDataOwner.kt`; `core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/DatabaseFactory.kt`, `MetoDatabase.kt`, `MetoDatabaseMigrations.kt`, `LocalTransactions.kt` |
| Auth/devices | `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/auth/SupabaseAuthRepository.kt`, `user/SupabaseDeviceSessionRepository.kt`; `core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/auth/usecase/SignOutUseCase.kt` |
| Recovery/security UX | `core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/message/usecase/DeviceLinkUseCase.kt`, `BackupKeysUseCase.kt`, `RestoreKeysUseCase.kt`, `ConversationSecurityUseCase.kt`, `ForwardMessageUseCase.kt`, `SealedTimelineOpener.kt` |
| Actions/privacy | `SearchMessagesUseCase.kt`, `UnfurlLinkUseCase.kt`, `SetMessageReactionUseCase.kt`, `VoteOnPollUseCase.kt` in domain; `SupabaseTypingRepository.kt` and `core/network/src/commonMain/kotlin/com/metoly/metochat/core/network/message/SupabaseTypingRemoteDataSource.kt` |
| Backend lifecycle | `supabase/migrations/20261108120000_retention_job.sql`, `20261110120000_restrict_retention_job.sql`, `20261113120000_e2ee_key_exchange.sql`, `20261118120000_e2ee_device_link.sql`, `20261121120000_group_key_delivery.sql`, `20270118120000_restore_qr_e2ee.sql`, `20270118120200_encrypted_message_replies.sql` |
| Push/extensions/widgets | `supabase/functions/send-push/`, `supabase/functions/_shared/`, `iosApp/NotificationServiceExtension/`, `iosApp/NotificationShared/`, `androidApp/src/main/kotlin/com/metoly/metochat/push/`, platform widget directories and `core/data/.../widget/` |

## P00 — Decisions, policy alignment, and immediate containment

**Prerequisites:** None. **Exit:** M00. **Priority:** establish safe boundaries before changing the protocol. No calendar duration is promised; progress depends on implementation capacity and the owner's manual validation availability.

### P00-A — Record the delivery model and architecture

- [x] **P00-001 [OWNER][DECISION]** Record approval of this roadmap's no-CI/CD, owner-only manual-validation model in the evidence register. **Acceptance:** the decision names this file/version and does not claim any device test has passed.
- [x] **P00-002 [IMPL]** Replace the green-CI merge prerequisite in `PROJECT_RULES.md` §16.1 with the owner's manual acceptance prerequisite. **Acceptance:** no rule requires a nonexistent CI pipeline for this roadmap.
- [x] **P00-003 [IMPL]** Replace the GitHub Actions pipeline prescription in `PROJECT_RULES.md` §16.3 with a manual-only validation policy. **Acceptance:** the section explicitly excludes new CI/CD and agent-run tests.
- [x] **P00-004 [IMPL]** Remove CI-based automatic version increment from `PROJECT_RULES.md` §16.4 and assign version selection to the owner. **Acceptance:** release versioning has a documented manual owner.
- [x] **P00-005 [IMPL]** Remove scheduled dependency-bot PR expectations from `PROJECT_RULES.md` §16.4. **Acceptance:** dependency review is explicitly owner-requested, not an automation requirement.
- [x] **P00-006 [IMPL]** Clarify in `PROJECT_RULES.md` §14 that this roadmap requires manual owner procedures rather than new automated regression suites or coverage gates. **Acceptance:** existing tools are distinguished from required delivery work.
- [x] **P00-007 [IMPL]** Align the quality checklist in `PROJECT_RULES.md` §18 with owner-run manual checks and remove green automated-suite/coverage claims as completion requirements. **Acceptance:** no checkbox can be satisfied by a pipeline that will not exist.
- [x] **P00-008 [IMPL]** Create ADR 0064 with the Option A/B/C comparison and the Option B recommendation. **Acceptance:** the ADR is marked Proposed until the owner decides and separates protocol goals from library choice.
- [x] **P00-009 [OWNER][DECISION]** Decide whether the intended distribution satisfies libsignal's AGPL obligations and unsupported-external-use risk. **Acceptance:** a written go/no-go records obligations, counsel input where needed, and the fallback if rejected. **Result:** owner NO-GO for libsignal on 2026-11-08; fallback alternatives recorded in ADR 0064 and the dependency/license inventory.
- [x] **P00-010 [IMPL]** Record the owner's alternative protocol/library decision and exact candidate version in ADR 0064. **Acceptance:** the selected implementation/license/source are identified without claiming integration has started. **Result:** owner selected MLS (RFC 9420) via OpenMLS 0.9.2 (MIT) on 2026-11-08; ADR 0064 accepted for protocol/library selection; no dependency added.
- [x] **P00-011 [OWNER][DECISION]** Choose the project's license and source-distribution model for MC-010. **Acceptance:** the owner approves the actual copyright holder and license terms; no license is invented by the agent. **Result:** owner selected **AGPL-3.0 with copyright holder `Meteh4`** on 2026-11-08. Recorded as `AGPL-3.0-or-later` (the FSF standard notice variant) in `NOTICE`, with the version choice stated rather than assumed. Chain of title could not be audited from a shallow clone; the owner must confirm rights before distribution.
- [x] **P00-012 [IMPL]** Add the owner-approved root `LICENSE` text. **Acceptance:** the file matches the P00-011 decision and dependency obligations remain separately documented. **Result:** `LICENSE` contains the verbatim AGPL-3.0 text (34,523 bytes, retrieved from the GitHub licenses API, unmodified). `NOTICE` records the holder, SPDX id, the §13 network obligation, and compatibility notes; the complete SBOM/distribution notice remains owed under P09-025/P09-046/P09-054.
- [x] **P00-013 [OWNER][DECISION]** Approve the current conversation/group member-device ceiling for MLS. **Acceptance:** the ceiling counts leaf devices rather than accounts, and the commit-size/latency trigger for revisiting it is recorded. **Result:** owner selected **150 leaves** on 2026-11-08. Enforced client-side before claim, server-side on commit, and client-side on merge; the revisit threshold is set by the P04-052 measurement rather than an invented number. Recorded in ADR 0078 §4.
- [x] **P00-014 [OWNER][DECISION]** Approve generic notifications for the first new-protocol release. **Acceptance:** the owner accepts loss of background rich previews as a security trade-off, not a delivery failure. **Result:** approved 2026-11-08 under owner delegation after research. Remote payloads carry routing/version only; background rendering (iOS NSE, cold Android) is generic and holds no MLS state; content may be shown on in-app/widget surfaces only after the main app's authenticated receive commit and under the preview preference. Decisive evidence: CVE-2026-28950 (Apple advisory, iOS 26.4.2/18.7.8) and the FBI recovery of Signal preview text from the iOS notification database after app deletion — decrypted previews cross into OS-owned storage. Rich-preview alternatives are deferred, not impossible (P07-029). Recorded in ADR 0080.
- [x] **P00-015 [OWNER][DECISION]** Decide whether desktop participates in MLS writes, remains legacy/read-only, or is excluded from this release. **Acceptance:** one scope is recorded for `:desktopApp`, including whether a JVM/desktop build of the Rust MLS core is in scope; unsupported writers cannot be assumed compatible. **Result:** owner selected **full MLS participation** on 2026-11-08. A JVM native build is in scope (P00-085/P03-089) and desktop is a leaf. This opened a desktop L1 vault gap, tracked as P01-056; desktop writes stay disabled until that is decided. Recorded in ADR 0076.
- [x] **P00-016 [OWNER][DECISION]** Decide the recovery default: recovery secret, optional password wrapping, and whether history backup is separate. **Acceptance:** the decision distinguishes identity recovery from history access and all-device loss. **Result:** owner directed on 2026-11-08 that WhatsApp's approach be used as the reference. Adopted: history backup is a **separate opt-in product** from identity recovery; one user-held 256-bit Recovery Secret (64 hex characters) with two domain-separated derived keys; identity recovery always creates a **new leaf**, never a restored private key; no operator reset. Stricter divergence: "off" means **no backup**, never a plaintext cloud backup. Refused for now: the password route (needs an HSM/OPRF seed this project does not have) and the passkey route, deferred to P08-066/P08-067. Recorded in ADR 0079.
- [x] **P00-017 [OWNER][DECISION]** Approve the residual metadata disclosure and the claims that the product may make. **Acceptance:** no claim promises hidden membership/timing, equivalence to another product's overall security, post-quantum protection, or erasure of recipient copies. **Result:** approved 2026-11-08 under owner delegation. `docs/security/product-claims-policy.md` is the binding register: every permitted claim carries an evidence gate, the §4 metadata disclosure must accompany any E2EE claim, and §5 lists prohibited wording (product equivalence, post-quantum, recipient-copy erasure, unqualified audit/zero-knowledge claims). Because **no M-gate has passed, no §3 claim may be published yet**. Grounded in the FTC's Zoom action, where a privately redefined "end-to-end" was still deceptive. Recorded wording fixes for P09-022; jurisdiction left to the owner under P09-078.
- [x] **P00-018 [OWNER][DECISION]** Decide whether an independent external security review is required before making professional-security claims. **Acceptance:** the owner records the choice and its assurance limits; manual self-testing is not described as an independent audit. **Result:** owner selected **"no independent review planned"** on 2026-11-08 (explicit selection, not delegation). Consequence: the product may **never** describe itself as audited, reviewed, or certified, and the absence of independent review must be stated wherever security is described. OpenMLS's upstream audit does not transfer to this integration. Assurance rests on owner manual evidence plus the P00-017 claims gates. Reopening this decision requires a new task; the wording limit does not expire.
- [x] **P00-019 [IMPL]** Add a dependency/license inventory document for the selected protocol and vault components. **Acceptance:** each candidate records source, exact version, license, maintenance status, supported targets, and unresolved restrictions.
- [x] **P00-020 [IMPL]** Create the threat-model document with attacker capabilities, trust boundaries, protected assets, and explicit non-goals. **Acceptance:** malicious server, participant, stolen device, lost device, and rollback scenarios are separate.

### P00-B — Establish the live backend facts without changing them

**Owner procedure:** `docs/qa/p00b-backend-inventory-runbook.md` provides read-only commands and queries for every task in this block, with the object names verified against the repository migrations. It performs nothing and checks no box. P00-B is the current critical path: all remaining P00 work except P00-028 is an owner action, and P01 is gated on M00. **Update:** the three highest-value facts were since read through the owner-connected Supabase connector and are recorded in `docs/security/incident-retention-storage-loss.md`; the OWNER boxes below stay unchecked pending owner ratification.

- [ ] **P00-021 [OWNER]** Manually export the deployed Supabase migration ledger into the private evidence register. **Acceptance:** environment and export time are recorded; repository filenames alone are not treated as deployment proof.
- [ ] **P00-022a [OWNER]** Manually inspect the live retention function definition. **Acceptance:** the live definition is matched to a repository revision or listed as drift.
- [ ] **P00-022b [OWNER]** Manually inspect the live account-deletion function definition. **Acceptance:** the live definition is matched to a repository revision or listed as drift.
- [ ] **P00-022c [OWNER]** Manually inspect the live key-exchange function definition. **Acceptance:** the live definition is matched to a repository revision or listed as drift.
- [ ] **P00-022d [OWNER]** Manually inspect the live group-distribution function definition. **Acceptance:** the live definition is matched to a repository revision or listed as drift.
- [ ] **P00-022e [OWNER]** Manually inspect the live message-write function definition. **Acceptance:** the live definition is matched to a repository revision or listed as drift.
- [ ] **P00-023a [OWNER]** Manually inspect the scheduled retention job configuration. **Acceptance:** enabled state, schedule, and invocation path are recorded.
- [ ] **P00-023b [OWNER]** Manually inspect recent retention execution results. **Acceptance:** last run time, status, and errors are recorded without exposing user content.
- [ ] **P00-024 [OWNER]** Manually identify the deployed Storage deletion protections/version behavior using a synthetic object in a non-production environment. **Acceptance:** the observed result is recorded without deleting real user objects.
- [ ] **P00-025 [OWNER]** Manually inventory sealed message media references and group-photo references for synthetic test conversations. **Acceptance:** the owner can distinguish a referenced live object from a genuinely unreferenced candidate.
- [ ] **P00-026a [OWNER]** Manually inspect the deployed push Edge Function version/hash. **Acceptance:** live source identity is recorded separately from the Git commit.
- [ ] **P00-026b [OWNER]** Manually inspect the deployed link-preview Edge Function version/hash. **Acceptance:** live source identity is recorded separately from the Git commit.
- [ ] **P00-026c [OWNER]** Manually inspect deployed account-related Edge Function versions/hashes. **Acceptance:** each live source identity is recorded separately from the Git commit.
- [ ] **P00-026d [OWNER]** Manually inspect deployed DSAR/export-related Edge Function versions/hashes. **Acceptance:** each live source identity is recorded separately from the Git commit.
- [ ] **P00-027 [OWNER]** Manually record which client builds/accounts can currently write legacy and group ciphertext. **Acceptance:** the compatibility baseline contains actual versions rather than assumptions.
- [ ] **P00-028 [IMPL]** Document the observed backend drift and containment options in a remediation note based only on owner-supplied evidence. **Acceptance:** unknown live facts remain Unknown and no production change is implied. **Blocked:** requires owner ratification of the P00-021…P00-027 evidence. Read-only connector observations are now recorded in `docs/security/incident-retention-storage-loss.md` (INC-001), but agent-observed reads are not owner manual acceptance; the owner must confirm them before this closes.

### P00-C — Contain destructive lifecycle risk before protocol work

- [x] **P00-029 [OWNER][DECISION]** Decide whether to pause the unsafe retention invocation path until P06 is validated. **Acceptance:** the decision explicitly weighs accumulating retained data against possible loss/failure; no pause is assumed. **Result:** owner selected **pause the unsafe path and deploy the containment** on 2026-11-08. The pause is achieved by deploying the guarded function rather than unscheduling `retention-daily`, so containment holds for cron, RPC, and any future grant while safe tombstone TTL cleanup continues. **Accepted exposure:** unreferenced Storage objects accumulate until P06 delivers the registry-backed Storage API lifecycle — accumulating ciphertext is recoverable, deleting live media is not. Procedure in `docs/qa/retention-containment-runbook.md`; execution remains P00-030/031/033/034/036.
- [ ] **P00-030 [OWNER]** If approved, manually pause only the identified destructive retention schedule/entry point in the chosen environment. **Acceptance:** a before/after record identifies the exact job and no unrelated scheduler is changed.
- [ ] **P00-031 [OWNER]** Manually confirm that the approved containment prevents the unsafe retention entry point from running. **Acceptance:** a synthetic observation shows it is inactive; the underlying code defect is still tracked in P06.
- [x] **P00-032 [IMPL]** Add an explicit server-side safety guard to the retention definition so the orphan sweep cannot delete while the reference model is unsafe. **Acceptance:** the guard is fail-closed and does not claim to fix physical Storage deletion.
- [ ] **P00-033 [OWNER]** Manually deploy the reviewed retention guard only to the approved test environment. **Acceptance:** the deployed definition/hash is recorded; production is untouched unless separately approved. This is a **prerequisite** for the production deployment approved under P00-037, not an optional step. **Gate deviation observed:** the guard was deployed directly to the only project (production) on 2026-11-09 without an isolated test environment, so this prerequisite was not honoured as recorded under P00-086. **Deviation accepted by the owner under P00-096 (2026-11-09, pre-release rationale) — this box stays open**, because accepting a past deviation is not the same as performing the test-environment deployment. Unblocked by P00-055.
- [ ] **P00-034 [OWNER]** Manually invoke retention against synthetic live sealed media and a group photo in the test environment. **Acceptance:** both remain readable and no direct physical-object deletion is attempted by the guarded path.
- [x] **P00-035 [IMPL]** Disable or guard the application's manual `retention_run` entry point while the backend safety flag is closed. **Acceptance:** `RunRetentionJobUseCase` cannot bypass containment through the UI.
- [ ] **P00-036 [OWNER]** Manually open the retention administration UI and attempt the guarded action. **Acceptance:** the action is unavailable or reports the safe disabled state without deleting data.
- [x] **P00-037 [OWNER][DECISION]** Decide whether the validated containment must be deployed to production before feature implementation continues. **Acceptance:** the environment-specific decision and remaining exposure are recorded. **Result:** owner approved **production deployment** on 2026-11-08, **sequenced after** the isolated test environment passes P00-033/P00-034. Production is not to be used as the first validation target. Remaining exposure: contained Storage orphans accumulate until P06. **Nothing has been deployed by the agent**; P00-038/P00-039 remain open owner actions with the runbook's commands and evidence requirements. **Superseded premise:** this approval was made before live impact was confirmed; INC-001 shows the next scheduled run will delete three live media objects, so the sequence must be re-decided under P00-086.
- [ ] **P00-038 [OWNER]** If production deployment is approved, manually apply the exact reviewed containment change and record its live version. **Acceptance:** no unreviewed migration/function bundle is deployed.
- [ ] **P00-039 [OWNER]** Manually repeat the synthetic sealed-media/group-photo preservation check in the approved production-like environment. **Acceptance:** live references and download behavior survive the guarded invocation.

### P00-D — Resolve feasibility on the owner's development tools/devices

These are owner-run feasibility checks, not agent-run builds or automated tests. Their purpose is to expose licensing/platform blockers before a large implementation investment.

- [ ] **P00-040 [OWNER]** Manually build a minimal OpenMLS 0.9.2 Rust-core Android candidate outside the production app. **Acceptance:** exact crate versions, pinned Rust toolchain, NDK version, ABI list, and build result are recorded; no production dependency is changed by this roadmap task.
- [ ] **P00-041 [OWNER]** Manually build the same OpenMLS 0.9.2 candidate as an iOS XCFramework using the owner's Mac/signing setup. **Acceptance:** device/simulator architectures, minimum iOS version, toolchain, and result are recorded.
- [ ] **P00-042 [OWNER]** Manually run a synthetic MLS flow from Android to iOS: create group, publish/claim KeyPackage, commit the Add, deliver Welcome, send one application message. **Acceptance:** the iOS leaf joins the same epoch and opens the expected text; artifact/version is recorded.
- [ ] **P00-043 [OWNER]** Manually send an MLS application message from iOS back to Android in the same synthetic group. **Acceptance:** the reverse direction is independently recorded at the agreed epoch.
- [ ] **P00-044 [OWNER]** Manually verify Android protected-key storage survives an app restart. **Acceptance:** the synthetic secret is available only through the intended protected path.
- [ ] **P00-045 [OWNER]** Manually verify iOS protected-key storage after lock and first unlock. **Acceptance:** before-first-unlock and after-unlock behavior are separately recorded.
- [ ] **P00-046 [OWNER]** Manually inspect the candidate's behavior when protected storage is unavailable. **Acceptance:** failure does not fall back to a plaintext key file.
- [ ] **P00-047 [OWNER][DECISION]** Record whether the OpenMLS/vault feasibility results permit proceeding with the MLS implementation. **Acceptance:** failures return work to P00 rather than being hidden in later phases; a failure may reopen P00-010 with `mls-rs` or Matrix as the recorded fallback.
- [x] **P00-048 [IMPL]** Freeze the security requirement IDs and map each MC finding to the final task IDs in this roadmap. **Acceptance:** ambiguous MC-017/MC-019 titles are resolved from the original review or explicitly replaced by verified subject rows.
- [x] **P00-049 [IMPL]** Add a manual evidence-register template with redaction rules and platform/environment fields. **Acceptance:** the template contains no real credentials or message content.
### P00-E — Completeness additions from review

- [x] **P00-051 [OWNER][DECISION]** Decide the first-release post-quantum posture for MLS. **Acceptance:** the decision records whether the OpenMLS `draft-ietf-mls-pq-ciphersuites` feature stays disabled, and claims no post-quantum protection unless a non-draft suite is implemented and verified. **Result:** decided 2026-11-08 under owner delegation — classical-only first release, draft PQ feature disabled, no PQ claim. Re-evaluation is gated on the draft becoming an RFC and shipping ungated (P11-003).
- [x] **P00-052 [IMPL]** Record the post-quantum decision in ADR 0064. **Acceptance:** KeyPackage/HPKE establishment, leaf signature authentication, and epoch key-schedule PQ properties are separated. **Result:** ADR 0064 separates X25519 establishment (retroactively breakable), Ed25519 authentication (not retroactively forgeable), the inherited key-schedule exposure, and the symmetric primitives, with rejected alternatives and a re-evaluation trigger.
- [x] **P00-053 [OWNER][DECISION]** Approve the group protocol implementation/library and license for the current group ceiling. **Acceptance:** an exact maintained candidate/version is selected; primitive-only AES code is not labeled Sender Keys; if MLS is selected, Option B sender-chain scope is explicitly revised. **Result:** OpenMLS 0.9.2 (MIT) approved for groups and DMs on 2026-11-08; sender-chain scope retired by P00-070.
- [ ] **P00-054 [OWNER]** Create synthetic account/device aliases for the manual evidence register. **Acceptance:** the declared device matrix has non-sensitive aliases and no real user content is required.
- [ ] **P00-055 [OWNER]** Prepare an isolated Supabase test environment with synthetic data. **Acceptance:** manual backend procedures can run without production credentials or real user objects. **Priority raised by the owner 2026-11-09 (P00-096):** while accepting the production-first deviation for the pre-release guard, the owner endorsed standing up a second environment going forward. This is the existing task for that work — no duplicate was created. It is the prerequisite that makes **P00-033/P00-034** (retention guard) and **P00-099** (journal migration) satisfiable as written, instead of forcing a second production-first deviation. **Procedure prepared:** `docs/qa/isolated-test-environment-runbook.md`. **Cost verified from the vendor pricing page 2026-11-09:** Free permits **2 active projects**, so a second project is **no cost**; free projects pause after 1 week idle. **Ordering trap found and handled:** a plain `db push` on an empty project applies all **78** local migrations, but production's head is `20270118120300` (**77** applied) — so a naive build lands **one migration ahead of production** with the unvalidated journal already installed, which both invalidates P00-033/034 as a production-faithful test and performs P00-099's deploy step by accident. The runbook therefore builds in two stages, with a `--dry-run` assertion at each boundary and a `git status` check that the temporarily held migration was restored. **Verified environment facts:** no migration hardcodes the production ref (only Edge test fixtures do); `pg_cron` is created by **no** migration and must be enabled manually; buckets are migration-created; push secrets are commented manual steps. **No production backup may be restored** into the test project — that would import the real user data the isolation exists to exclude. Box stays open: the owner must create the project. **Branching evaluated and rejected (§0a):** the owner spotted the dashboard's Branches option. It requires **Pro ($25/mo)** plus **$0.01344/branch-hour** (~$9.68/mo), and — decisively — merging a branch **auto-deploys to production**, which contradicts **ADR 0074**'s accepted no-CI/CD, owner-deploys-manually decision. Recorded in its favour: a *dashboard* branch rebuilds from the base project's migration history and would avoid the 78-vs-77 trap, unlike a GitHub branch. Rejected on plan cost and delivery model, not on technical merit; the vendor's own FAQ recommends two Free projects for a dev/production split.
- [ ] **P00-056 [OWNER]** Prepare the Android local signing/build toolchain, including the pinned Rust toolchain, Android NDK, and `cargo-ndk`, for manual candidate builds. **Acceptance:** the owner can build/install a synthetic candidate and record the exact artifact and toolchain versions.
- [ ] **P00-057 [OWNER]** Prepare the iOS provisioning/APNs toolchain, including the pinned Rust toolchain and Apple target cross-compilation, for manual candidate builds. **Acceptance:** app and extension entitlements can be inspected on a provisioned candidate and the XCFramework build path is recorded.
- [ ] **P00-058 [OWNER]** Prepare the FCM test configuration for manual Android push checks. **Acceptance:** synthetic registration/delivery can be observed without committing service credentials.
- [x] **P00-059 [IMPL]** Draft ADR 0074 for the owner-only manual delivery model and no-CI/CD decision. **Acceptance:** the deviation from older process rules is justified and links to this roadmap.
- [x] **P00-060 [OWNER][DECISION]** Approve ADR 0074. **Acceptance:** the owner accepts manual evidence as the delivery gate and rejects hidden automation requirements. **Result:** ADR 0074 marked **Accepted** on 2026-11-08. This ratifies the owner's own repeated, explicit standing instruction (no CI/CD; owner performs all builds/tests/validation manually) rather than a delegated choice — no new option was selected. Approval unlocks no claim: no M-gate has passed, and manual owner evidence is not an independent audit (P00-018 still open).
- [x] **P00-061 [IMPL]** Create a Supabase authorization/trust-boundary matrix for tables, RPCs, Storage, Realtime, Edge Functions, and push. **Acceptance:** each surface names caller role, grant/RLS boundary, secret exposure, and residual metadata.
- [ ] **P00-062 [OWNER]** Manually verify that no service-role key or private deployment credential exists in client source/build configuration. **Acceptance:** the inspection result is recorded and any finding becomes an atomic fix task.
- [x] **P00-063 [IMPL]** Create a message-kind/security coverage matrix. **Acceptance:** text, photo/album, video, voice, document, location, poll, sticker, group photo, avatar, and export classes each have encryption/action/lifecycle rules.
- [x] **P00-064 [OWNER][DECISION]** Approve the private manual-evidence storage location and redaction workflow. **Acceptance:** evidence can be linked by identifier without committing secrets or personal content. **Result:** owner selected **local storage on their own machine** on 2026-11-08. `docs/qa/manual-evidence-workflow.md` defines it: artefacts live outside any Git tree on an encrypted volume, the repository receives only `EV-<date>-<task>-<platform>` identifiers plus PASS/FAIL/BLOCKED and context, and redaction rules forbid keys, tokens, secrets, and real user data. Backup/device-loss risk is explicitly the owner's; a claim may not outlive its evidence.

### P00-F — MLS realignment after the owner's OpenMLS 0.9.2 selection

The owner selected MLS (RFC 9420) via OpenMLS 0.9.2 on 2026-11-08 (P00-010). The roadmap was originally written for Signal-family DMs plus sender-chain groups. These tasks convert the plan itself to MLS. They change documents only; they do not add a dependency, run a build, or check any owner validation.

- [x] **P00-066 [IMPL]** Add this MLS realignment task block to the roadmap. **Acceptance:** the realignment work is separately checkable and no owner validation is implied.
- [x] **P00-067 [IMPL]** Realign existing P00 decisions/feasibility tasks to OpenMLS 0.9.2 and add the MLS-specific sub-decisions. **Acceptance:** no P00 task still assumes libsignal, X3DH/PQXDH, or a Signal-only candidate build.
- [x] **P00-068 [IMPL]** Realign P02 identity/directory tasks to MLS credentials, leaf identity, and KeyPackage publication. **Acceptance:** device identity tasks name MLS credential/signature keys and credential-validation obligations.
- [x] **P00-069 [IMPL]** Rewrite P03 for MLS conversation messaging. **Acceptance:** prekey/X3DH/Double Ratchet tasks are replaced by KeyPackage/Welcome/commit/application-message tasks with equivalent atomicity and manual gates.
- [x] **P00-070 [IMPL]** Rewrite P04 for MLS group membership and epoch management. **Acceptance:** sender-chain tasks are replaced by proposal/commit/epoch/fork tasks, including DS ordering and Welcome-after-commit rules.
- [x] **P00-071 [IMPL]** Realign P05–P10 wording, phase gates, and P11 deferred scope to MLS. **Acceptance:** ratchet/prekey/sender-chain wording is replaced or explicitly marked legacy, and P11 no longer defers MLS itself.
- [x] **P00-072 [IMPL]** Realign the security document set to MLS. **Acceptance:** threat model, security requirements, trust-boundary matrix, message-kind matrix, and dependency inventory describe the selected MLS stack without claiming implementation.
- [x] **P00-073 [IMPL]** Realign the roadmap baseline, phase index, ADR table, references, and progress snapshot to MLS. **Acceptance:** navigation and counts match the realigned task list.

### P00-G — MLS-specific sub-decisions and feasibility

Selecting OpenMLS does not approve these parameters. Each is a separate owner decision or feasibility check, and implementation stays blocked until the relevant one is recorded.

- [x] **P00-074 [OWNER][DECISION]** Approve the conversation-as-MLS-group model with one leaf per approved device. **Acceptance:** the decision states that a DM is a group of two accounts' device leaves, and that device add/remove is an authenticated commit rather than a silent fan-out change. **Result:** approved 2026-11-08 under owner delegation and recorded in ADR 0064 with its costs: chat creation becomes a KeyPackage-dependent establishment, device changes commit across every conversation, and the group ceiling must count leaves.
- [x] **P00-075 [OWNER][DECISION]** Approve the MLS ciphersuite, credential type, wire-format policy, and feature-flag allowlist. **Acceptance:** one exact ciphersuite and credential type are recorded; `crypto-debug`, `content-debug`, `test-utils`, and draft features are explicitly excluded from shipped builds. **Result:** decided 2026-11-08 under the owner's explicit delegation ("en uygun yolu seç ve başla"): MTI suite `0x0001`, BasicCredential + Ed25519, pure-ciphertext wire format, 256-byte padding buckets, `fork-resolution` as the only enabled feature. Reversible before integration; recorded in ADR 0064.
- [x] **P00-076 [IMPL]** Record the ciphersuite/credential/wire-format/feature-flag decision in ADR 0064. **Acceptance:** the recorded parameters are traceable to the pinned crate version. **Result:** ADR 0064 "Selected protocol parameters" records every symbol/code point read from tag `v0.9.2`, with rejected alternatives and the verified feature allowlist.
- [x] **P00-077 [OWNER][DECISION]** Approve the Authentication Service / Delivery Service split and the Supabase per-group commit-ordering guarantee. **Acceptance:** the decision states that Supabase orders commits but does not authenticate identity, and names the client-side credential-validation and fork-detection obligations. **Result:** decided 2026-11-08 under continued owner delegation — strongly consistent DS that orders but does not adjudicate commits; DS `seq` kept distinct from the MLS epoch to avoid the RFC 9750 §5.3.2 deadlock; AS enforced in the client. Recorded in new ADR 0077.
- [x] **P00-078 [OWNER][DECISION]** Approve the MLS storage-provider and encrypted-at-rest approach. **Acceptance:** the decision accounts for OpenMLS treating its storage provider as trusted, requires integrity-protected/encrypted persistence through the P01 vault, and requires irrevocable deletion for FS. **Result:** decided 2026-11-08 under owner delegation — a project-owned `StorageProvider<1>` over the P01 vault-backed store in the same Room transaction domain as messages/outbox; sqlite provider rejected for production, allowed only for the disposable feasibility spike. Recorded in ADR 0064 with the five rejected alternatives.
- [x] **P00-079 [OWNER][DECISION]** Approve the Rust core and mobile FFI approach. **Acceptance:** the decision names the binding mechanism, its license, the panic-containment policy, the secret-zeroization boundary, and the owner-run cross-compilation procedure. **Result:** decided 2026-11-08 under owner delegation — UniFFI `v0.32.2` (MPL-2.0) with JNA under Apache-2.0, `cargo-ndk` `v4.1.2`, Rust `1.91.0` pinned; opaque handles for secrets, `catch_unwind` at every entry, `clonable` off. Recorded in new ADR 0076 with rejected alternatives.
- [x] **P00-080 [OWNER][DECISION]** Approve the KeyPackage lifetime, last-resort, and replenishment policy. **Acceptance:** the policy records single-use claim semantics, expiry, minimum stock, and the explicit last-resort trade-off. **Result:** decided 2026-11-08 under owner delegation — 28-day standard lifetime, stock target 25 / refill at 10, exactly one 84-day last-resort package rotated after use, and **claims are irrevocable consumption** (no lease returns a package to stock). Recorded in ADR 0078 §1.
- [x] **P00-081 [OWNER][DECISION]** Approve past-epoch retention, out-of-order tolerance, and fork-resolution policy. **Acceptance:** the FS versus offline-catch-up trade-off is explicit, and fork recovery is a bounded documented procedure rather than an infinite retry. **Result:** decided 2026-11-08 under owner delegation — `MaxEpochs(5)` hard ceiling plus a 7-day time-based pass, sender ratchet `new(32, 1000)`, 7-day self-update cadence, and `readd`/`reboot` recovery bounded to 2 attempts. `KeepAll` and `usize::MAX` explicitly rejected. Recorded in ADR 0078 §2.
- [x] **P00-082 [OWNER][DECISION]** Approve attachment key derivation. **Acceptance:** the decision chooses between per-message content keys carried in MLS application messages and MLS exporter-derived keys, and records the resulting history/rotation behavior. **Result:** decided 2026-11-08 under owner delegation — random per-object content key AEAD-wrapped inside the MLS application message; exporter derivation rejected because §2 retention would make media undecryptable after ~5 epochs/7 days. The media-FS asymmetry is disclosed. Recorded in ADR 0078 §3.
- [ ] **P00-083 [OWNER]** Manually build the OpenMLS 0.9.2 core for the host with the pinned toolchain and record crate/toolchain versions. **Acceptance:** the owner records the exact resolved dependency versions and any advisory found at that version. **PARTIAL:** the owner reported a successful host build on 2026-11-08 ("derleme başarılı"). **BLOCKED — updated 2026-11-09 (P00-113):** the owner ran the capture commands and reported `rustc 1.99.1 (58cf8f9c3 2026-10-13) (Homebrew)` / `cargo 1.99.1 (5f94df478 2026-08-27) (Homebrew)`, ``could not find `Cargo.toml` `` at the repository root, and ``no such command: `audit` ``. Three consequences: (a) the commands were issued for the wrong directory by the agent — this repo tracks no Rust project, so the spike directory must be used; (b) the toolchain is **not** the pinned `1.91.0`, and Homebrew's `rust` formula is not a rustup proxy so it ignores `rust-toolchain.toml` — the pinned-toolchain half of the acceptance is unmet, not merely unrecorded; (c) `cargo-audit` is absent, so the advisory half is untouched rather than clean. Corrected procedure: `docs/qa/openmls-host-spike-runbook.md`. No resolved versions, feature graph, or advisory output has been supplied, so the acceptance is not met.
- [ ] **P00-084 [OWNER]** Manually inspect the candidate FFI boundary for secret handling and panic behavior using synthetic keys. **Acceptance:** the owner records whether secrets cross into managed memory, how they are cleared, and what happens on a Rust panic.
- [ ] **P00-085 [OWNER]** Manually build the JVM/desktop native MLS library for each host OS/architecture the desktop app ships for, using the pinned toolchain and feature allowlist. **Acceptance:** the owner records the targets built, the toolchain, and the load result; mobile success is not accepted as desktop evidence.

### P00-H — Confirmed live retention data loss (INC-001)

Added after read-only connector inspection on the observation clock 2026-11-09 11:17 UTC confirmed that MC-001 is active in production, not merely present in code. Evidence and mechanism: `docs/security/incident-retention-storage-loss.md`. The destructive definition is live (migration head `20270118120200`, guard `20270118120300` unapplied), the scheduler is armed, 72 objects have already been deleted, one referenced group photo is already missing, and three live encrypted media messages have no protecting reference row before the next `0 3 * * *` run.

- [x] **P00-086 [OWNER][DECISION]** Re-decide the containment sequence now that live impact is confirmed, choosing between the one-row config brake, immediate production guard deployment, or keeping the test-environment-first sequence. **Acceptance:** the decision explicitly accounts for the next scheduled run deleting the three live media objects in INC-001 §2.7, and names which of P00-033/P00-034 is waived or retained. The P00-037 approval predates this evidence and does not cover it. **Result:** owner selected **Option A — the one-row config brake** on 2026-11-09, before the 2026-11-10 03:00 UTC run. Set `retention_storage_orphan_cleanup_enabled = 'false'`; no DDL, no migration deploy, no scheduler change, reversible. **P00-033/P00-034 are retained, not waived** — the durable guard still owes the test-environment gate, and P00-037's production approval still stands behind it. **Accepted exposure:** the brake is configuration, not a code fix; the unsafe definition remains callable and any future flip of that key re-arms the sweep until P00-032's guard is deployed and P06 delivers the registry-backed lifecycle. Execution and verification remain open owner actions P00-087/P00-088; **the agent performed no production write**.
- [ ] **P00-087 [OWNER]** Manually apply whichever containment P00-086 selects, in the environment it selects. **Acceptance:** a before/after record shows the exact statement or migration applied and the resulting live value/hash; no unreviewed bundle is deployed. **Observed 2026-11-09 11:40 UTC (agent read-only, not owner acceptance):** the guard migration `20270118120300_retention_storage_safety_guard` is in the live ledger; `retention_run` has no executable `DELETE FROM storage.objects`, no `allow_delete_query` bypass, and carries the `storage_cleanup_contained` marker; both retention flags read `false`; the three INC-001 media objects survive with one live message reference each. Owner ratification outstanding.
- [ ] **P00-088 [OWNER]** Manually verify containment held by observing the next scheduled run after P00-087. **Acceptance:** the new `retention_run_log` row shows `storage_orphans_deleted = 0` while tombstone cleanup still functions, and the three INC-001 media objects remain present and downloadable. **Observed 2026-11-09 11:40 UTC (agent read-only, not owner acceptance):** the guard migration `20270118120300_retention_storage_safety_guard` is in the live ledger; `retention_run` has no executable `DELETE FROM storage.objects`, no `allow_delete_query` bypass, and carries the `storage_cleanup_contained` marker; both retention flags read `false`; the three INC-001 media objects survive with one live message reference each. Owner ratification outstanding.
- [ ] **P00-089 [OWNER]** Manually determine whether the 72 already-deleted objects are recoverable, including whether direct SQL deletion removed physical blobs or only catalog rows, and whether backup/PITR coverage spans 2026-10-25 onward. **Acceptance:** the owner records a recoverability verdict with its source; Unknown stays Unknown and no recovery is assumed. **Superseded method:** INC-002 establishes from Supabase's own documentation that SQL deletion orphans rather than removes bytes, so PITR is the wrong instrument; the authoritative check is the S3-protocol diff in P00-092.
- [ ] **P00-090 [OWNER][DECISION]** Decide whether affected users must be notified of the media loss, and whether any public claim must be corrected meanwhile. **Acceptance:** the decision is recorded against `docs/security/product-claims-policy.md`; if notification is declined the rationale is explicit. **DEFERRED by the owner 2026-11-09 — still open:** the owner elected to establish scope first, so notification is **neither approved nor declined**. Rationale: the 72 deletions are counts only (no paths in `retention_run_log`), recoverability is Unknown, and a notice that cannot say what was lost or whether it can be restored would alarm users without informing them. **Now blocked by P00-092** (read-only S3 orphan inventory), which is what establishes whether the bytes survived; P00-093 consumes the same output. This is a deferral with a named unblock, not a decline, so the acceptance is unmet and the box stays unchecked. The "meanwhile" half is answered: a static sweep of all user-facing `strings.xml` found **no** promise of media durability or retention, so no live claim requires correction while the decision waits; §5 already prohibits the erasure claims. Recorded in `docs/security/product-claims-policy.md` §6c.
- [x] **P00-091 [IMPL]** Record the confirmed incident, mechanism, and containment options in a remediation note. **Acceptance:** observed live facts, repository-derived mechanism, and unknowns are separated, and no production change or recovery is implied. **Result:** `docs/security/incident-retention-storage-loss.md` records the read-only connector observations, the two structural reference gaps (`send_encrypted_message` never writes `message_attachments`; group photos live in `conversations.group_photo_path`), and three containment options. Recovery explicitly Unknown. No write, DDL, deploy, or scheduler change performed.

- [ ] **P00-092 [OWNER]** Manually inventory Storage orphaned bytes versus catalog rows for every bucket touched by the four live functions in INC-002, using the read-only S3-protocol diff. **Acceptance:** per-bucket catalog/backend/orphan/broken-ref counts are recorded with the establishing output; an unobtainable listing is reported Unknown with its exact error. Procedure: `docs/qa/storage-orphan-reconciliation-runbook.md`. This supplies the evidence P00-089 needs.
- [ ] **P00-093 [OWNER][DECISION]** Decide whether to restore catalog rows for INC-001 objects whose bytes P00-092 proves survived. **Acceptance:** the decision weighs restoring user access against re-introducing rows the retention policy meant to remove, and states that any restore is a reviewed, evidence-backed change rather than a bulk re-insert.
- [ ] **P00-094 [OWNER][DECISION]** Decide how to handle the INC-002 erasure gap for accounts already deleted: whether to engage Supabase Support to purge orphaned bytes, and whether affected users or any public claim must be corrected. **Acceptance:** the decision is recorded against `docs/security/product-claims-policy.md`; an unsubstantiated erasure claim is not left standing, and a declined notification has an explicit rationale.
- [x] **P00-095 [IMPL]** Record that the direct-SQL Storage deletion anti-pattern extends beyond retention to the live erasure paths, and provide a read-only reconciliation procedure. **Acceptance:** the live function inventory, the vendor primary source, and the bypassed guardrail are cited; erasure impact is separated from quota impact; nothing is restored or deleted. **Result:** `docs/security/incident-storage-erasure-failure.md` records four live functions bypassing `storage.protect_delete` (`delete_account`, `reconcile_user_data_export_jobs`, `purge_expired_link_previews`, `retention_run`) against Supabase's documented statement that SQL deletion orphans rather than removes objects, plus `docs/qa/storage-orphan-reconciliation-runbook.md`. Recoverability upgraded from speculative to testable; still Unknown until P00-092 runs.

- [x] **P00-096 [OWNER]** Ratify the containment deployment record: confirm what was applied on 2026-11-09, and record that the P00-033/P00-034 isolated-test-environment gate was bypassed by deploying the guard straight to production. **Acceptance:** the owner confirms the deployed migration and the resulting definition, states explicitly that production was the first and only target, and either accepts that deviation with a rationale or records the compensating check. Agent connector reads do not close P00-087/P00-088 on the owner's behalf. **Result:** attested by the owner 2026-11-09. **Method:** Supabase CLI (`supabase db push`), not the SQL Editor. **Target:** production was the **first and only** target; no isolated test environment exists. **Deviation accepted** with the rationale that the application **is not publicly released**, so the deployed project is not serving a public user base. The owner additionally endorsed creating a second, isolated environment going forward, which is already tracked as **P00-055** (no duplicate task opened). **Scope of this acceptance, recorded so it is not over-read:** pre-release status legitimately reduces the *user-facing* blast radius, but it does **not** retroactively satisfy P00-033/P00-034. Those gates exist to avoid running an unvalidated destructive change against the **only copy of real data**, and that exposure was real regardless of release status — 72 objects had already been deleted and 7 more were uploaded the same day. The deviation is therefore **accepted, not erased**: P00-033/P00-034 stay open, and the guard's correctness is still owed an execution-level check. **P00-087/P00-088 are NOT closed by this attestation** — P00-088 still requires observing the `2026-11-10 03:00 UTC` run, since the newest log row (03:00) predates the 11:40 containment.

- [x] **P00-097 [OWNER][DECISION]** Approve or reject the INC-002 interim journal design, including its fail-closed trade-off and its use of a trigger on the platform-owned `storage.objects`. **Acceptance:** the decision explicitly accepts or rejects that a journal insert failure aborts the object delete (so a journal outage blocks account deletion), and accepts or rejects depending on a trigger that a Supabase Storage upgrade may silently drop. Rejecting keeps the current silent index loss; the decision must say which risk is preferred. Options and rejection rationale: ADR 0081. **Result:** accepted 2026-11-09 under the owner's standing delegation ("devam edebilirsin"), the same basis used for P00-074…P00-082. **Both trade-offs accepted:** fail-closed journalling, and the trigger on the platform-owned table with P00-101 as a mandatory post-upgrade re-check. **Blast radius recorded honestly:** fail-closed blocks *every* Storage deletion, not only account deletion, because the trigger is row-level on `storage.objects`. A nullability defect was fixed before acceptance (`bucket_id`/`object_name` are nullable at the source). **This deploys nothing** — P00-099/P00-100 remain owner actions, so the decision is reversible at zero cost. ADR 0081 moved to Accepted.
- [x] **P00-098 [IMPL]** Add an interim deletion journal that preserves object identity before catalog rows are destroyed by the remaining unsafe erasure paths. **Acceptance:** the artifact deletes/restores nothing, does not claim to fix erasure, records its own validation status, and leaves deployment to the owner. **Result:** `supabase/migrations/20270118120400_storage_deletion_journal.sql` adds an operator-only, RLS-enabled `storage_deletion_journal` plus an AFTER DELETE row trigger capturing name/owner/size/version and `session_user`. `physical_state` defaults to `unknown` and only the future P06 worker may advance it. **Syntax-parsed, never executed** — checked on 2026-11-09 with libpg_query (SQL and plpgsql passes, both clean; see `docs/qa/sql-static-parse-check.md`). A parse resolves no objects, privileges, or behaviour, so **P00-099 remains a hard prerequisite**. Not deployed. Design rationale and rejected alternatives: ADR 0081.
- [ ] **P00-099 [OWNER]** Manually review the journal migration and apply it to an isolated test environment, verifying the three stated uncertainties. **Acceptance:** the owner records whether the trigger can be created on the platform-owned table, whether it fires for client-role deletions despite revoked `EXECUTE`, and whether a forced journal failure actually aborts the delete. A syntax or privilege failure is reported verbatim, not worked around. **Pre-check done:** syntax already parses clean on both passes, so this task can focus on the three runtime/privilege questions rather than rediscovering a syntax error.
- [ ] **P00-100 [OWNER]** Manually deploy the validated journal to production and confirm it captures a real deletion. **Acceptance:** a journal row appears for a controlled synthetic deletion with the correct path and actor, and no physical object is deleted or restored by the journal itself.
- [ ] **P00-101 [OWNER]** Re-check that the journal trigger still exists after any Supabase Storage platform upgrade. **Acceptance:** the owner records a repeatable check (`pg_trigger` on `storage.objects`) and treats a missing trigger as a containment outage, not as a passing state. The journal is not self-healing.

- [x] **P00-102 [IMPL]** Record the interim erasure-containment options, rejected alternatives, and trade-offs in an ADR. **Acceptance:** the recommendation is traceable to verified facts, rejected options carry a rejection rationale, and the ADR stays Proposed until the owner decides P00-097. **Result:** ADR 0081 records four options. Option B (leave catalog rows in place) rejected on the verified fact that `avatars` and `link-previews` are public buckets, so retaining rows would keep deleted accounts' objects publicly reachable; Option C (Storage API conversion) deferred to P06-036…038; Option A (wait) rejected because the index loss compounds irreversibly. Option D recommended with its five known weaknesses listed, including that the artifact is unvalidated.

- [x] **P00-103 [IMPL]** Add a repeatable static ratchet that prevents new direct-SQL Storage deletion anti-patterns from entering the migration history unnoticed. **Acceptance:** the check needs no database and no build dependency, judges each function's latest definition rather than immutable history, ignores comments that forbid the pattern, baselines the three known-unsafe live functions to their retiring tasks, and fails on a new offender, on growth, and on a stale baseline entry. It must not be presentable as evidence that erasure works. **Result:** `tools/verify-storage-erasure.py` + `tools/test_verify_storage_erasure.py` (19 new tests, all passing; the 5 pre-existing `tools/` tests still pass — 24 total). Scans 148 functions across 78 migrations and reproduces the INC-002 catalog inventory exactly: `delete_account` (2 DELETE / 1 bypass, P06-036), `reconcile_user_data_export_jobs` (1/1, P06-038), `purge_expired_link_previews` (1/1, P06-061); contained `retention_run` correctly resolves to `20270118120300` with 0/0. Verified end-to-end, not just by unit test: injecting a new unsafe function and growing a baselined one each produce **exit 1**. It independently confirms the six-file anchor list already recorded in INC-002 §4 and explains why six files yield only three live offenders: four of those definitions are superseded by later migrations. One further match, `20261011120000_message_actions.sql`, is a comment that *forbids* the pattern — a naive substring gate would flag the repository's own correct guidance, so comment stripping is mandatory.

- [x] **P00-104 [IMPL]** Close the non-SQL half of the Storage erasure gap: PostgREST exposes `storage.objects` as a table, so Kotlin or an Edge Function can orphan objects without writing any SQL, and the P00-103 ratchet did not cover that surface. **Acceptance:** the current client/Edge surface is audited against real call sites rather than assumed, the gate prohibits catalog access outright when the audited baseline is zero, legitimate Storage API deletion and unrelated table deletes are not flagged, and test sources are exempt so a regression test may name the forbidden pattern. **Result:** audited every deletion call site — the Kotlin client deletes through `BucketApi.delete` (`SupabaseMediaRemoteDataSource`, `SupabaseUserRemoteDataSource`, `SupabaseStickerLibraryBackupRemoteDataSource`), the only Edge PostgREST delete targets `device_tokens` (`send-push`), and no `postgrest.from("objects")`, `schema("storage")`, or `/rest/v1/objects` access exists anywhere. Baseline is therefore **zero** and `tools/verify-storage-erasure.py` now fails on any production catalog access, reporting file and line. 6 new tests (25 in the file, 30 across `tools/`), plus an end-to-end probe confirming an injected Kotlin violation is reported. **Defect found and fixed while building it:** a generator script had silently written `\b` as a literal backspace (`0x08`), disabling one regex branch while the source looked correct; a test now asserts the pattern contains no control characters.

- [x] **P00-105 [IMPL]** Establish which toolchain-free verifiers actually pass, and repair any security gate that is red for a non-security reason. **Acceptance:** every verifier is executed with its exit code captured correctly, each failure is classified as a real defect versus an expected/blocked state before anything is changed, a repaired assertion is proven by mutation to still catch the regression it was written for, and an intentionally-red check is documented rather than weakened. **Result:** `docs/qa/static-verification-baseline.md` records all nine entry points plus both unittest suites (**51** in `tools/`, **15** in `scripts/tests`). `scripts/verify-chat-encryption-ui.sh` was failing 2 of 4 tests on **stale assertions** after a holder refactor (`state.isEncrypted` → `securityUi.isEncrypted`, `state.isUnavailable` → `availabilityUi.isUnavailable`); the security intent was confirmed intact in `ChatScreen.kt:980–981`/`ChatTopBar.kt:412` before editing, and the repaired assertions accept any holder name while still forbidding verification-record-driven wiring. **Proven by mutation:** driving the lock from `isVerified` and removing the key-change interrupt each still exit 1, and an unmutated control copy exits 0. `tools/verify-room-schemas.py` exits 1 **correctly** — no schema JSON is committed and the exports are compiler-produced, so it is documented as an owner action with hand-writing JSON or relaxing the check explicitly forbidden. Also untracked `tools/__pycache__/*.pyc`, which was committed despite `__pycache__/` being ignored (ignore rules do not apply to already-tracked paths). **Measurement trap recorded:** the first sweep reported `exit=0` for the failing Room check because `$?` was read after a pipe to `tail`.

- [x] **P00-106 [IMPL]** Close the Room verifier's out-of-range blind spot exposed by the owner's schema export. **Acceptance:** an export whose version is outside the source history `1..VERSION` is reported instead of passing silently, `--current-only` keeps its existing meaning, and nothing is deleted or renumbered to obtain a green result. **Result:** `validate_exports` walked only `range(1, VERSION + 1)`, so `23.json` — pushed while `MetoDatabase.VERSION` is 21 — was invisible. `unexpected_exports()` now reports out-of-range and non-numeric filenames: an error in the full-history run, a **warning** under `--current-only` (an extra file does not change whether the current version is exported, so the owner's reported green result stays green). Six tests added; **57 across `tools/`**, all passing. Full history now reports both real issues: missing `15.json` and out-of-range `23.json`.
- [ ] **P00-107 [OWNER]** Recover the compiler-generated `15.json` Room export. **Acceptance:** the file is the original compiler output for version 15 from a trusted artifact or a build at the commit where 15 was current, and `python3 tools/verify-room-schemas.py` no longer reports it missing. Version 15 is a real intermediate step (`MIGRATION_14_15` adds `messages.mentions_json TEXT`; `MIGRATION_15_16` then adds `conversations.last_message_mentions_me`), so it cannot be skipped. **Do not** hand-write the JSON, derive it by running today's entities under version 15, or edit `identityHash` — that produces an invalid migration reference that appears to pass.
- [x] **P00-108 [OWNER][DECISION]** Record the provenance of `23.json` or remove it deliberately. **Acceptance:** the owner states which source state produced it, and either commits the corresponding entity/migration work or removes the file with a recorded rationale. It declares version 23 while `MetoDatabase.VERSION` is 21 and no migration targets 22 or 23; it is genuinely different from `21.json`, adding `conversations.peer_mls_join_delivery_order` and `peer_mls_read_delivery_order`, columns that exist nowhere in this commit's Kotlin sources. It is therefore an export from another source state, not a copy with an edited number. **Renumbering it to 21 or 22 to silence the check is forbidden**, and the agent neither deleted nor altered it. **Result:** decided by the owner 2026-11-09 — the file is a **leftover from an earlier experiment/branch**, not intended schema work, and the owner authorised removal. Removed via `git rm`; no entity, migration, or `VERSION` change accompanies it, because none was intended. The exact producing commit was **not** identified and stays Unknown; the removal branch of the acceptance is what is satisfied, not the provenance branch. **Recoverable:** the blob is `899ce981f7f2c484e4f62b3d89382153e18ffe45` (md5 `02372d79a03da6acc00f43bacf6f27ed`, 28,978 bytes), restorable with `git show c4cedc0:core/database/schemas/com.metoly.metochat.core.database.MetoDatabase/23.json`. Verified after removal: `--current-only` exit 0, full history exit 1 for **one** remaining reason (`15.json` missing, P00-107), `tools/` 76 tests OK. The out-of-range warning is gone; the verifier was not relaxed.

- [x] **P00-109 [IMPL]** Cross-check the Room migration SQL against the newly committed schema exports, so a migration and its schema cannot silently disagree. **Acceptance:** the check distinguishes verified from skipped from blocked instead of reporting one green total, reports both directions of column drift, compares affinity/NOT NULL/DEFAULT, never claims to execute a migration, and is proven by mutation to fail on real drift. **Result:** `tools/verify-migration-schemas.py` + `tools/test_verify_migration_schemas.py` (19 new tests; **76 across `tools/`**, all passing). Of 20 migrations, **13 ALTER-only pairs verified across 29 columns** with zero disagreement in name, affinity, nullability, or default; **5 table-rebuild pairs SKIPPED** because column-set arithmetic does not model copy-and-drop; **2 BLOCKED** by the missing `15.json` (P00-107). The blocked pairs are reported as blocked, never counted as passes. **Proven end-to-end by mutation:** injecting an undeclared column into `21.json` and changing a migration's SQL type each exit 1 with the exact column named, while the unmutated control exits 0. This is a static comparison — it opens no database and validates neither data preservation nor index/foreign-key behaviour; `MigrationTestHelper` on a real toolchain is still required.

- [x] **P00-110 [IMPL]** Assemble the M00 decision evidence into one briefing so the gate can be reviewed in a single sitting, without the agent deciding it. **Acceptance:** the counts and dependencies are derived from the roadmap text rather than asserted, each of M00's four evidence families is assessed against its actual state, the remaining work is ordered by what it unblocks, and the document checks no box and records no GO/NO-GO. **Result:** `docs/qa/m00-decision-briefing.md`. Measured: P00 has **116 tasks, 62 done, 54 open**, of which **53 are owner actions** and the only non-owner task (P00-028) is itself blocked on owner ratification — so the critical path is no longer implementation. **25 of 30 P00 decisions are recorded; 5 open** (P00-047, P00-090, P00-093, P00-094, P00-108), of which **P00-090 and P00-108 need no new technical work**. Assessed against the gate: policy alignment done and license resolved; decisions, live-inventory ratification, containment (INC-002) and feasibility all have open blockers, so **M00 is not passable on the recorded evidence** — stated as an evidence assessment, not a decision. Surfaces the circular dependency the owner must rule on: P06 fixes erasure, P06 requires M00, and M00 requires no unresolved containment blocker. Names **P00-083** as the cheapest unblock (build already succeeded; only version/advisory capture is missing) and **P00-055/P00-092** as the highest-fan-out prerequisites. Re-states that the owner's `assembleDebug` success exercises no Rust because `androidApp/build.gradle.kts` has no cargo/NDK integration.

- [x] **P00-111 [IMPL]** File the already-observed backend inventory values so the owner can ratify rather than re-derive them, lowering the cost of the P00-B critical path. **Acceptance:** values are re-read live rather than copied from memory, each is attributed to the task it serves, agent observation is never presented as owner acceptance, unobtainable facts stay Unknown, and no OWNER box is checked. **Result:** `docs/qa/p00b-backend-inventory-runbook.md` §7a now carries the ten live function `definition_md5`/`body_len` values (P00-022a…e), the deployed Edge identities (P00-026a…d: `send-push` v28, `unfurl-link` v14, `export-user-data` v13, all ACTIVE), and the ledger head (P00-021: **77 applied, head `20270118120300`**, with the journal migration the only unapplied local file). All values were **re-read through the connector this turn**, not recalled. Three judgement calls recorded for the owner: `retention_run`'s hash independently matches the INC-001 contained definition; the two functions with no hash field stay **Unknown** rather than borrowing a local file hash; and `verify_jwt=false` is shown to be **by design**, with the shared-secret/bearer gates cited in source (`send-push:76`, `unfurl-link:1679–1691`, `export-user-data:72–83`) so the owner need not re-derive the justification. P00-026c is answered "no custom account function deployed" rather than left Unknown. **Every OWNER box remains unchecked** — a hash proves identity, not provenance, so matching each definition to a repository revision or declaring drift is still the owner's step, and the verbatim ledger export belongs in the private register (ADR 0074). No production write, DDL, or deployment.

- [x] **P00-112 [IMPL]** Correct the stale erasure blast-radius count in the product-claims policy so the prohibited-claims register describes the live backend accurately. **Acceptance:** the correction is grounded in a re-run of the erasure gate and the incident record rather than memory, the prohibition itself is not weakened, and the retained containment is attributed rather than silently dropped. **Result:** `docs/security/product-claims-policy.md` §5 said **four** live functions delete `storage.objects` while bypassing `storage.protect_delete`. `tools/verify-storage-erasure.py` re-run this turn reports **3 known-unsafe** (`delete_account`, `reconcile_user_data_export_jobs`, `purge_expired_link_previews`), and INC-002 §4 had already been updated to "three of the four remain" — the policy was the one document left describing the pre-containment state. Now names the three explicitly and records that the fourth, `retention_run`, was contained by the owner's guard at 2026-11-09 11:40 UTC **without touching the erasure paths**. **The claim stays prohibited**: three unsafe paths still orphan bytes, so "deleting your account erases your data" remains unsubstantiated until P06 and P00-092/P00-094. Also retitled INC-002 §4 to "four found, three still unsafe", because the bare heading read as current state to anyone scanning it. Note the distinction that caused the staleness: these are **SQL functions**, not the three deployed **Edge** functions inventoried under P00-026a…d — equal counts, unrelated sets. Claims lint exit 0 (15 rules); `tools/` 76 tests OK.

- [x] **P00-113 [IMPL]** Turn the owner's failed P00-083 capture attempt into a correct, verified host-spike procedure, and correct the agent error that caused it. **Acceptance:** the failure is diagnosed against the real repository and toolchain state rather than assumed to be owner error; the replacement commands are ones that can actually run; upstream claims are read from the pinned tag; and any assertion given to the owner is proven to discriminate. **Result:** `docs/qa/openmls-host-spike-runbook.md` created. The owner's output showed three distinct things, none of them owner error: **no `Cargo.toml` at the repo root** (the agent's M00 briefing had wrongly issued repo-root commands — this repo tracks zero Rust files and P03-086, which creates the crate, is still open); **`1.99.1 (Homebrew)`** instead of the pinned `1.91.0`, where Homebrew's `rust` formula is not a rustup proxy and therefore ignores `rust-toolchain.toml`, so a pin file alone would silently do nothing; and **`cargo-audit` not installed**, leaving the advisory half untouched rather than clean. The runbook gives an out-of-repo spike with exact `=0.9.2`/`=0.6.0` pins, a verified rustup path with a `cargo --version` check that must not print `(Homebrew)`, and an advisory step. **Upstream finding recorded:** `openmls/Cargo.toml` at `v0.9.2` declares its optional `openmls_basic_credential` dependency with `features = ["clonable", "test-utils"]`, and `basic_credential/src/lib.rs` gates `derive(Clone)` on `clonable` over a struct whose first field is the **private** signing key — so `openmls/test-utils` anywhere in the graph would silently make private keys clonable, defeating ADR 0076. The allowlist assertion therefore targets `openmls_basic_credential` in the resolved graph, not just `openmls`. The grep is anchored to `feature "<name>"` because a bare-word pattern false-positives on legitimate crates named `backtrace`/`rand`/`serde_json`; **proven by probe** (4 violations matched, 7 benign lines including `backtrace v0.3.74` did not) with an owner-run mutation check included. The M00 briefing's "cheapest unblock" claim and repo-root commands were retracted in four places. **P00-083 stays open**; no build was run by the agent and no dependency was added.

- [x] **P00-114 [IMPL]** Inventory the OpenMLS core's non-optional dependencies, which the license inventory omitted. **Acceptance:** the dependency set is derived by parsing the pinned manifest rather than pattern-matching it, licenses are read from upstream rather than assumed, the provenance of each observation is stated, and no compatibility conclusion is drawn from a license name. **Result:** `docs/security/dependency-license-inventory.md` §2.1a added. Parsing `openmls/Cargo.toml` at `v0.9.2` with `tomllib` yields **nine non-optional direct dependencies**; only `openmls_traits` was previously inventoried. The eight additions include two that matter beyond bookkeeping: **`zeroize`**, because ADR 0076's secret-clearing rule depends on it, and **`openmls_serialization_helpers`**, which is a **proc-macro** crate (`[lib] proc-macro = true`) that runs on the build host and is **not linked into the shipped binary** — so its AGPL distribution obligations differ from a runtime dependency's, as do `syn`/`quote`/`proc-macro2` and `serde_derive`/`thiserror-impl`. Listing it as runtime would overstate the distribution surface; omitting it understated the build-tooling surface. `tls_codec`'s real source is `RustCrypto/formats` (the old `openmls/tls-codec` is archived). **Provenance recorded honestly:** requirements are exact from the pinned tag, but licenses were read from upstream **default branches**, not the versions Cargo will resolve (`zeroize` 1.9.1 observed vs `1.9.0` required), so every license must be re-verified at the P00-083 lockfile. All observed licenses are permissive (MIT/Apache-2.0 options); none observed is copyleft. Also noted `openmls_test` as test-only-never-shipped. **Harness error caught and recorded:** the first line-regex probe mis-classified `openmls_memory_storage` as non-optional because `optional = true` sat on a later line of a multi-line table value; classification must be parsed, not grepped. ADR 0064 now cross-references §2.1a. No dependency added to any build.

- [x] **P00-115 [IMPL]** Re-observe the storage catalog before handing P00-092 to the owner, and correct any procedure whose expected values the live system has outgrown. **Acceptance:** the delta against the recorded baseline is explained from live reads rather than assumed, a benign cause is distinguished from a regression by evidence, dated observations are not rewritten into standing expectations, and no OWNER box is checked. **Result:** the catalog has moved since INC-001: `chat-media` **3 -> 10** objects, `avatars` **1 -> 4**. Explained, not assumed: partitioning `chat-media` on the containment timestamp returns **3 pre-brake objects totalling 895,720 bytes — byte-identical to the INC-001 baseline — plus 7 uploaded after 11:40 UTC**, and all 10 map to a live, undeleted message. The growth is ordinary usage of an actively used project, not a regression. **Procedure defect fixed:** `docs/qa/storage-orphan-reconciliation-runbook.md` §5 asserted "three rows", which would have reported a **false failure** on the owner's first run and sent them chasing a non-existent incident; it now asserts the predicate (every row has a live message reference; every name appears in the S3 listing) and includes the verified partition query. The `~ '^[0-9]+$'` metadata guard is carried in the published query because an unguarded `::bigint` cast aborts on malformed metadata. **Containment claim narrowed:** the newest `retention_run_log` row is `2026-11-09 03:00 UTC`, which ran *before* the 11:40 containment, so no scheduled run has yet exercised the brake. INC-001 §6 now states that containment is verified **by definition, not by execution**, and P00-088 stays open until the `2026-11-10 03:00 UTC` row exists. Totals unchanged at 16 runs / 72 deleted; `retention_run` md5 still `9e8fee2800075a171e38d80ace4bed1c` / 2351. **Census error of mine also fixed:** the progress snapshot still read 792/71/721 while the task lines counted 794/74/720 — the table had been left behind by earlier edits and is now recomputed. Read-only throughout; **P00-089/090/092/093/094 all remain open**, and this observation is not owner acceptance.

- [ ] **P00-065 [OWNER]** Manually review M00: approval decisions, containment evidence, feasibility results, and unresolved blockers. **Acceptance:** the owner records GO or NO-GO for P01; implementation count alone is insufficient.

## P01 — Local vault, persistence, owner isolation, and Room safety

**Prerequisites:** M00; approved vault approach. **Exit:** M01. New protocol secrets must not be written into the current plaintext identity storage. Verified starting point: `MetadataCryptoKeyStore` writes secrets as plaintext strings into the Room `metadata` table, and `createMetoDatabase()` drops all tables on a schema downgrade. ADR 0066 is **Accepted** for the vault approach and the owner's `AfterFirstUnlockThisDeviceOnly` selection (2026-11-08); P01-001 being checked means the draft exists, and implementation still requires M00. The desktop L1 root remains open as P01-056.

### P01-A — Define protected storage boundaries

- [x] **P01-001 [IMPL]** Draft ADR 0066 for vault keys, encrypted records, scratch files, backups, and locked-device behavior. **Acceptance:** it distinguishes wrapping keys from protocol state and does not claim a Keystore encrypts Room automatically. **Result:** draft written with a three-layer hierarchy (platform root → owner RMK → per-record HKDF keys), a fail-closed typed failure model, the iOS accessibility trade-off, and a non-destructive migration of the existing plaintext `crypto:` rows. Status **Proposed**; owner approval and M00 still gate P01 implementation.
- [ ] **P01-002 [IMPL]** Define a platform-neutral protected-secret interface in the data-layer architecture without exposing it to feature modules. **Acceptance:** the interface supports unavailable/locked/error outcomes and no plaintext fallback.
- [ ] **P01-003 [IMPL]** Implement Android wrapping-key creation/retrieval using the approved platform mechanism. **Acceptance:** key material is non-exportable where supported and errors remain typed.
- [ ] **P01-004 [IMPL]** Implement iOS Keychain protection using `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` per the owner's ADR 0066 decision. **Acceptance:** accessibility and ThisDeviceOnly semantics are explicit, biometric-only access is not imposed on background work, and no key is reachable from an app extension.
- [ ] **P01-005 [IMPL]** Bind stored vault namespaces to authenticated account and local installation/device identity. **Acceptance:** one owner cannot address another owner's protected namespace.
- [ ] **P01-006 [IMPL]** Define the encrypted-record envelope with format version and domain-separated associated context. **Acceptance:** owner, record kind, and schema generation are authenticated where applicable.
- [ ] **P01-007 [IMPL]** Implement authenticated encryption/decryption for local sensitive records through the vault boundary. **Acceptance:** tampering/context mismatch returns failure without partial plaintext.
- [ ] **P01-008 [IMPL]** Define a fail-closed vault-unavailable state for UI and repositories. **Acceptance:** unavailable keys do not trigger plaintext storage or silent identity regeneration.

### P01-B — Migrate existing sensitive material without destroying history

- [ ] **P01-009 [IMPL]** Inventory identity keys, metadata keys, group keys/pins, drafts, outbox payloads, decrypted caches, and notification/widget snapshots separately. **Acceptance:** each class has an explicit protect/minimize/retain/delete decision.
- [ ] **P01-010 [IMPL]** Move legacy identity private-key reads behind a `legacy-decrypt-only` adapter. **Acceptance:** new protocol code cannot use the legacy key as its identity.
- [ ] **P01-011 [IMPL]** Add a resumable migration state for moving one legacy secret class into protected storage. **Acceptance:** interruption leaves either the old recoverable record or the committed new record, not an ambiguous half-delete.
- [ ] **P01-012 [IMPL]** Migrate the legacy identity secret into the protected legacy namespace. **Acceptance:** history can still use the adapter and the new protocol does not consume this key.
- [ ] **P01-013 [IMPL]** Migrate metadata encryption keys into owner-bound protected storage. **Acceptance:** metadata decrypt still requires the correct account context.
- [ ] **P01-014 [IMPL]** Protect group key/pin persistence using the encrypted local-record boundary. **Acceptance:** group secrets are not written as plaintext JSON/columns.
- [ ] **P01-015 [IMPL]** Encrypt draft text/reply context at rest with owner/conversation binding. **Acceptance:** a draft from another owner/conversation cannot be opened through swapped context.
- [ ] **P01-016 [IMPL]** Encrypt pending outbox plaintext before it becomes durable. **Acceptance:** retry can recover the exact pending payload only under the correct owner.
- [ ] **P01-017 [IMPL]** Define the message-cache policy: encrypted-at-rest records versus explicitly protected decrypted views. **Acceptance:** the chosen policy covers paginated history and does not leave an unreviewed plaintext copy.
- [ ] **P01-018 [IMPL]** Apply the approved message-cache policy to existing plaintext message fields. **Acceptance:** legacy and new messages remain readable through the intended local boundary after migration.
- [ ] **P01-019 [IMPL]** Remove residual plaintext secret writes from `MetadataCryptoKeyStore` and its callers. **Acceptance:** source inspection shows no alternate plaintext write path for the migrated class.
- [ ] **P01-020 [IMPL]** Define encrypted scratch-file naming, lifetime, and cleanup for media/recording/transcoding. **Acceptance:** temporary plaintext has an owner-bound location and a deletion trigger on success/failure/cancellation.
- [ ] **P01-021 [IMPL]** Apply scratch-file cleanup to media send cancellation. **Acceptance:** cancelled work does not leave an orphan plaintext temporary file.
- [ ] **P01-022 [IMPL]** Apply scratch-file cleanup to media send failure. **Acceptance:** retry behavior is explicit and failed processing does not retain unbounded plaintext.
- [ ] **P01-023 [IMPL]** Exclude protected secret stores and plaintext scratch locations from platform backup where supported. **Acceptance:** backup policy is documented per platform and does not claim to control recipient backups.
- [ ] **P01-024 [IMPL]** Add a storage-migration completion marker that is written only after the new records are readable. **Acceptance:** a failed migration cannot be reported as complete.
- [ ] **P01-025 [IMPL]** Remove old plaintext secret records only after the corresponding protected migration commits. **Acceptance:** history decryption remains possible and deletion is scoped to the current owner.

### P01-C — Make account switching and erase fail closed

- [ ] **P01-026 [IMPL]** Define explicit local-owner states for active, switching, erasing, failed-erase, and inactive. **Acceptance:** repositories cannot write under a stale owner token.
- [ ] **P01-027 [IMPL]** Capture and validate an owner generation at the boundary of queued local work. **Acceptance:** work started by account A is rejected after switching to account B.
- [ ] **P01-028 [IMPL]** Cancel owner-scoped observers/jobs before local erase begins. **Acceptance:** cancellation is awaited to the extent supported before the new owner activates.
- [ ] **P01-029 [IMPL]** Make local database erase failure leave the app in a blocked/inactive state. **Acceptance:** a new account cannot read the previous account's remaining rows.
- [ ] **P01-030 [IMPL]** Make vault erase failure leave the app in a blocked/inactive state. **Acceptance:** the UI offers recovery/retry rather than pretending erasure succeeded.
- [ ] **P01-031 [IMPL]** Scope notification cleanup to the departing owner and pending presentation work. **Acceptance:** old-account content cannot appear after the switch.
- [ ] **P01-032 [IMPL]** Scope widget snapshot cleanup to the departing owner. **Acceptance:** widgets show no old-account preview after the switch.
- [ ] **P01-033 [IMPL]** Clear media caches and scratch files through the owner erase transaction/state machine. **Acceptance:** failure is visible to the erase outcome rather than silently ignored.
- [ ] **P01-034 [IMPL]** Prevent automatic creation of a fresh identity when an existing protected identity cannot be opened. **Acceptance:** storage failure does not masquerade as a new installation.

### P01-D — Remove destructive schema behavior

- [x] **P01-035 [IMPL]** Export and document the current Room schema baseline before changing entities. **Acceptance:** the current version is represented without fabricating missing historical schemas. **Result:** satisfied by the owner export `2b6411e` (2026-11-09), verified here after fast-forward: `--current-only` passes and reproduces the owner's reported `Room schema exports verified for version(s) 21..21.`; `21.json`'s 14 tables match the source `@Entity` set exactly with no MLS columns; all 21 committed files pass an integrity sweep (version matches filename, `identityHash` matches its own `room_master_table` INSERT, no duplicate hashes). No historical schema was fabricated — the missing `15.json` is left missing and tracked as P00-107, and the unexplained `23.json` as P00-108. **Scope:** this closes the export/documentation task only. It writes no protocol secrets and does not pass M00; P01 implementation remains gated.
- [ ] **P01-036 [IMPL]** Remove `fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)` from the database opening policy. **Acceptance:** an unsupported downgrade fails visibly instead of deleting tables.
- [ ] **P01-037 [IMPL]** Add a user-visible incompatible-local-schema state. **Acceptance:** the app does not silently erase history or regenerate keys to recover from downgrade.
- [ ] **P01-038 [IMPL]** Document the schema-export/update procedure for every future entity change. **Acceptance:** schema review is a manual implementation checklist item, not a CI job.
- [ ] **P01-039 [IMPL]** Add an explicit forward migration for each P01 entity change. **Acceptance:** existing rows and outbox records survive the upgrade path.
- [ ] **P01-040 [IMPL]** Document which historical schema gaps cannot be reconstructed truthfully. **Acceptance:** unsupported old paths have an explicit compatibility decision rather than invented schema files.
- [ ] **P01-041 [IMPL]** Update the database README with protected-storage and non-destructive downgrade boundaries. **Acceptance:** developers can identify which data is encrypted and which metadata remains visible locally.

### P01-M — Owner-only manual acceptance

Run applicable procedures on each supported platform separately. Use synthetic data and record the exact build. Do not mark a procedure passed from source inspection.

- [ ] **P01-042 [OWNER]** Manually install the P01 candidate over a seeded legacy local database on Android. **Acceptance:** existing synthetic history/drafts remain readable and the migration completes.
- [ ] **P01-043 [OWNER]** Manually inspect the Android local database/preferences after migration. **Acceptance:** the migrated secret classes have no plaintext copies in the inspected stores.
- [ ] **P01-044 [OWNER]** Manually restart the Android app after migration. **Acceptance:** protected material opens under the same owner without regenerating identity.
- [ ] **P01-045 [OWNER]** Manually interrupt Android migration by terminating the app at a recorded intermediate point. **Acceptance:** relaunch resumes or safely retries without losing the synthetic legacy secret/history.
- [ ] **P01-046 [OWNER]** Manually install the P01 candidate over a seeded legacy local database on iOS. **Acceptance:** the same upgrade result is independently recorded for iOS.
- [ ] **P01-047 [OWNER]** Manually inspect the iOS app container/Keychain behavior using synthetic data. **Acceptance:** migrated secrets are protected and backup/accessibility behavior matches ADR 0066.
- [ ] **P01-048 [OWNER]** Manually lock/unlock the iOS device and reopen the app. **Acceptance:** the approved accessibility behavior works and locked failure does not create a plaintext fallback.
- [ ] **P01-049 [OWNER]** Manually attempt an unsupported database downgrade with a disposable seeded installation. **Acceptance:** the app refuses the downgrade and the original data remains intact in the preserved source copy.
- [ ] **P01-050 [OWNER]** Manually switch from synthetic account A to B on Android. **Acceptance:** B cannot see A's messages, drafts, keys, notifications, widgets, or media cache.
- [ ] **P01-051 [OWNER]** Manually switch from synthetic account A to B on iOS. **Acceptance:** the owner-isolation result is independently recorded.
- [ ] **P01-052 [OWNER]** Manually simulate a local erase/storage failure using an approved development fault switch or controlled device condition. **Acceptance:** the app remains blocked/inactive and does not expose the old owner's data.
- [ ] **P01-053 [OWNER]** Manually cancel a media operation and inspect its scratch location. **Acceptance:** the operation's plaintext temporary file is removed according to policy.
- [ ] **P01-054 [OWNER]** Manually background/force-stop the app during a sensitive local write and relaunch. **Acceptance:** the record is intact or the operation is safely incomplete; no plaintext fallback appears.
- [ ] **P01-055 [OWNER]** Manually review M01 and record platform-specific results for MC-006, MC-008, and MC-020. **Acceptance:** unresolved device/platform checks block the phase rather than being averaged away.
- [x] **P01-056 [OWNER][DECISION]** Decide the desktop L1 vault root, since JVM hosts have neither Android Keystore nor iOS Keychain. **Acceptance:** one approach is recorded (OS keyring, passphrase-derived key, or explicitly rejected file-permission-only), it meets SR-01 or the claim is narrowed, and desktop MLS writes stay disabled until it is decided. **Result:** decided 2026-11-08 after research the owner explicitly requested — OS credential store via the Rust `keyring` crate `v4.2.0` (MIT OR Apache-2.0) inside the existing core, wrapping the owner RMK; **never a plaintext fallback**, backend identity recorded, unavailable means desktop MLS disabled. File-permission-only rejected; passphrase fallback deferred to P01-060. Recorded in ADR 0066 §8a.
- [ ] **P01-057 [IMPL]** Implement the desktop L1 root through the Rust `keyring` crate, storing a random desktop root key that wraps the owner RMK. **Acceptance:** the secret never crosses into JVM memory, the root key is read once per session rather than per message, and an unavailable/locked/erroring store disables desktop MLS writes with a typed reason and never writes plaintext.
- [ ] **P01-058 [IMPL]** Record the credential-store backend identity alongside the wrapped RMK and refuse a silent backend change. **Acceptance:** starting with a different backend than the one recorded surfaces an explicit recovery state instead of re-wrapping, regenerating an identity, or falling back to plaintext (ADR 0066 §8a).
- [ ] **P01-059 [OWNER]** Manually verify desktop vault behavior on each desktop OS shipped: store locked, store unavailable, and backend changed since the RMK was wrapped. **Acceptance:** each case fails closed with a typed reason, no plaintext key file appears, and no new device identity is silently created.
- [ ] **P01-060 [OWNER][DECISION]** Decide whether to add a passphrase-derived fallback for hosts with no OS credential store. **Acceptance:** deferred until real need is observed; if approved it names the KDF parameters and the forgotten-passphrase outcome, and it must still never write plaintext.

## P02 — Per-device identity, authenticated directory, and session lifecycle

**Prerequisites:** M01; ADRs 0064/0065 approved; P00-074/P00-075/P00-077 recorded. **Exit:** M02. Auth login is not cryptographic device approval, and Auth logout is not historical key erasure. In MLS, a device is a group leaf carrying a credential and a leaf signature key; Supabase is the Delivery Service, not the Authentication Service.

### P02-A — Identity model and local generation

- [ ] **P02-001 [IMPL]** Draft ADR 0065 separating account authentication, account trust root, MLS leaf credential/signature identity, KeyPackage material, and recovery authority. **Acceptance:** ADR 0052's shared-key model is explicitly superseded only after approval, and the AS/DS split from P00-077 is reflected.
- [ ] **P02-002 [IMPL]** Define stable local device identifiers that are not reusable account-wide private-key identifiers. **Acceptance:** reinstall/new-device semantics are explicit and identifier collisions are rejected.
- [ ] **P02-003 [IMPL]** Generate the device's MLS leaf signature key pair and credential through OpenMLS and the protected vault boundary. **Acceptance:** private signature/HPKE init material never enters Room/preferences as plaintext.
- [ ] **P02-004 [IMPL]** Define the account/device binding payload signed by the MLS leaf signature key and encoded in the credential identity. **Acceptance:** account ID, device ID, key version, and MLS ciphersuite are authenticated, and the credential cannot be reinterpreted as another account/device.
- [ ] **P02-005 [IMPL]** Implement the device-registration proof of possession in the client repository. **Acceptance:** a public key cannot be published with a copied or absent proof.
- [ ] **P02-006 [IMPL]** Define device states: pending approval, active, revoked, replaced, and legacy-only. **Acceptance:** only approved active devices enter new-protocol recipient sets.
- [ ] **P02-007 [IMPL]** Implement a local pending-device state that cannot send as an approved device. **Acceptance:** authentication alone does not activate the directory entry.
- [ ] **P02-008 [IMPL]** Implement the owner-approved device-activation transition after P08 pairing or explicit recovery approval. **Acceptance:** activation is bound to the exact device/key proof being approved.

### P02-B — Expand the Supabase key directory

- [ ] **P02-009 [IMPL]** Design additive device-directory tables/columns without deleting legacy key rows. **Acceptance:** old clients can continue reading their existing directory during expansion.
- [ ] **P02-010 [IMPL]** Add a migration for unique account/device/key-version identity. **Acceptance:** duplicate registration cannot create two conflicting active identities for the same version.
- [ ] **P02-011 [IMPL]** Add the device-registration RPC with Auth-identity and proof validation. **Acceptance:** a caller cannot register a device under another account.
- [ ] **P02-012 [IMPL]** Restrict direct directory writes so registration/revocation flows through validated RPCs. **Acceptance:** table grants and RLS do not leave a bypass around proof validation.
- [ ] **P02-013 [IMPL]** Add an active-device directory query that excludes pending and revoked entries. **Acceptance:** sender fan-out receives only eligible device records.
- [ ] **P02-014 [IMPL]** Add monotonic key-version/generation metadata to device records. **Acceptance:** an older response cannot overwrite a newer local checkpoint.
- [ ] **P02-015 [IMPL]** Add append-only key-change history for directory updates. **Acceptance:** updates preserve previous public entries for client detection; this is not described as independent transparency.
- [ ] **P02-016 [IMPL]** Implement local key-history checkpoint persistence per account/device. **Acceptance:** a later server response is compared with the last seen checkpoint.
- [ ] **P02-017 [IMPL]** Implement key-change classification: first seen, expected approved change, unexplained change, and history rollback. **Acceptance:** each class has a distinct security outcome without leaking private relationship decisions.
- [ ] **P02-018 [IMPL]** Block new sensitive sends when an unexplained identity change requires user review. **Acceptance:** the user is not silently switched to the new key.
- [ ] **P02-019 [IMPL]** Add the owner-facing device list with key fingerprints and state. **Acceptance:** the current device and other devices are distinguishable.
- [ ] **P02-020 [IMPL]** Add safety-number/QR comparison over the MLS leaf signature key fingerprint and credential identity. **Acceptance:** scanning alone is not labeled physical verification unless the approval ceremony is completed.
- [ ] **P02-021 [IMPL]** Persist explicit verification decisions bound to the exact key fingerprint. **Acceptance:** a later key replacement invalidates the old verification state.
- [ ] **P02-022 [IMPL]** Update chat security UI to distinguish unverified first contact from explicitly verified identity. **Acceptance:** TOFU is never displayed as independent authentication.
- [ ] **P02-023 [IMPL]** Add a key-change notice/action that lets the owner review the affected device. **Acceptance:** the notice cannot be dismissed by a background directory refresh that silently trusts the new key.

### P02-C — Revocation and cleanup assurance

- [ ] **P02-024 [IMPL]** Implement an account-authorized device-revocation RPC. **Acceptance:** only the rightful account can revoke its device and the entry cannot become a fan-out target again.
- [ ] **P02-025 [IMPL]** Record revocation in append-only device history. **Acceptance:** clients can observe the revocation generation.
- [ ] **P02-026 [IMPL]** Invalidate local recipient snapshots for a revoked device and require a Remove proposal/commit in every affected MLS group. **Acceptance:** later sends re-resolve membership from the committed group state rather than reusing the revoked leaf.
- [ ] **P02-027 [IMPL]** Add a durable, resumable, rate-aware MLS Remove-proposal/commit operation for cryptographic device revocation across every conversation the device participates in. **Acceptance:** removal from Auth sessions or the directory alone is not treated as removal from future epoch secrets; pending revocations survive restart and are tracked per conversation until committed, because one revoked device can require dozens of commits (ADR 0064, P00-074).
- [ ] **P02-028 [IMPL]** Delete/revoke the departing device's push registration through its authenticated cleanup path. **Acceptance:** cleanup is device-scoped and result-bearing.
- [ ] **P02-029 [IMPL]** Separate current-session logout, other-session logout, and cryptographic device revocation in domain APIs. **Acceptance:** normal logout does not accidentally invoke GLOBAL Auth logout or claim historical erasure.
- [ ] **P02-030 [IMPL]** Preserve `SignOutScope.LOCAL` for normal current-session logout. **Acceptance:** the corrected MC-021 behavior is retained.
- [ ] **P02-031 [IMPL]** Represent remote logout failure separately from successful local cleanup. **Acceptance:** offline logout does not report that the server session was definitely revoked.
- [ ] **P02-032 [IMPL]** Add a durable account/device-bound cleanup retry record for failed remote logout/push cleanup. **Acceptance:** retry cannot target a different account after sign-in changes.
- [ ] **P02-033 [IMPL]** Retry pending cleanup only when its original account/session authority is available. **Acceptance:** the app does not use account B's credentials to mutate account A's cleanup record.
- [ ] **P02-034 [IMPL]** Bound cleanup retries and expose a non-sensitive pending state. **Acceptance:** repeated offline failure does not create an infinite hot loop.
- [ ] **P02-035 [IMPL]** Document JWT-expiry and Realtime-authorization cache limits after revocation. **Acceptance:** the product does not promise instantaneous global invalidation where the backend cannot provide it.

### P02-D — Directory abuse controls

- [ ] **P02-036 [IMPL]** Add server-side device-registration quotas per account/time window. **Acceptance:** excess registrations fail with a bounded generic error and do not create rows.
- [ ] **P02-037 [IMPL]** Add server-side public-key update quotas per device/time window. **Acceptance:** rapid key churn cannot rewrite history without limits.
- [ ] **P02-038 [IMPL]** Add bounded directory-fetch pagination and response-size limits. **Acceptance:** a large device set cannot cause unbounded client/server work.
- [ ] **P02-039 [IMPL]** Add server-side revocation audit fields without private key material. **Acceptance:** the initiating account/device and time can be investigated without logging secrets.
- [ ] **P02-040 [IMPL]** Update `supabase/README.md` with directory trust limits and RPC/grant boundaries. **Acceptance:** administrators can distinguish RLS authorization from key authenticity.

### P02-F — MLS credential validation and leaf identity

- [ ] **P02-056 [IMPL]** Implement the application-side credential-validation policy used when joining a group and when processing Add/Update proposals. **Acceptance:** an untrusted or mismatched credential blocks the join/staged commit rather than being accepted because the DS delivered it.
- [ ] **P02-057 [IMPL]** Bind each MLS leaf index to the exact account/device/credential fingerprint in local state. **Acceptance:** a leaf index reused after a Remove/Add cannot inherit the previous device's verification state.
- [ ] **P02-058 [IMPL]** Surface the group's current leaf set and credential fingerprints in the security UI. **Acceptance:** the user can see which devices, not just which accounts, can read the conversation.
- [ ] **P02-059 [IMPL]** Require re-verification when a member's leaf credential changes through an Update proposal or external commit. **Acceptance:** a replaced credential is not silently trusted because the epoch advanced.
- [ ] **P02-060 [OWNER]** Manually join a synthetic group containing a credential that fails the validation policy. **Acceptance:** the client refuses the join with a typed reason and records the result.
- [ ] **P02-061 [OWNER]** Manually process a synthetic Add proposal carrying an invalid or cross-account credential. **Acceptance:** the staged commit is rejected and no epoch advance is committed locally.
- [ ] **P02-062 [OWNER]** Manually replace a member device's credential and inspect the verification state. **Acceptance:** the prior verification does not carry over to the new fingerprint.
- [ ] **P02-063 [IMPL]** Implement cross-conversation client-set consistency checking as a malicious-AS detection heuristic (RFC 9750 §4.8). **Acceptance:** a credential seen for an account in only one conversation raises a warning, and normal asynchronous churn does not trigger automatic removal or an accusation.
- [ ] **P02-064 [OWNER]** Manually inject a synthetic credential that appears in only one of an account's conversations. **Acceptance:** the client surfaces the inconsistency as a warning and records the observed false-positive behavior.

### P02-M — Owner-only manual acceptance

- [ ] **P02-041 [OWNER]** Manually register two synthetic devices under one account. **Acceptance:** their fingerprints/private storage are distinct and each device appears separately.
- [ ] **P02-042 [OWNER]** Manually attempt a registration proof copied from another device/account. **Acceptance:** the server rejects the binding and no active directory entry appears.
- [ ] **P02-043 [OWNER]** Manually compare the safety number/QR for a synthetic peer and complete approval. **Acceptance:** only the compared fingerprint becomes verified.
- [ ] **P02-044 [OWNER]** Manually replace a synthetic peer key without approval. **Acceptance:** the client shows a key-change review state and blocks the affected new sensitive send.
- [ ] **P02-045 [OWNER]** Manually serve/replay an older directory generation in a controlled test environment. **Acceptance:** the client detects rollback against its checkpoint rather than downgrading trust.
- [ ] **P02-046 [OWNER]** Manually revoke one synthetic device while another remains active. **Acceptance:** the revoked device disappears from eligible recipients and the other device remains usable.
- [ ] **P02-047 [OWNER]** Manually sign out one device while a second account session remains active. **Acceptance:** the current session is revoked when reachable and the second session is not globally signed out.
- [ ] **P02-048 [OWNER]** Manually sign out while offline, then reconnect with the original account. **Acceptance:** local data is cleared according to policy, remote uncertainty is visible, and cleanup retries under the correct authority.
- [ ] **P02-049 [OWNER]** Manually attempt account/device directory writes outside the allowed owner scope. **Acceptance:** RLS/RPC/grants reject cross-account reads or mutations defined as forbidden.
- [ ] **P02-050 [OWNER]** Manually exceed the approved registration/key-update quota with synthetic requests. **Acceptance:** the limit is enforced server-side and no unbounded history growth occurs.
### P02-E — Transparency and session/device semantics

- [ ] **P02-052 [IMPL]** Draft ADR 0075 for the MLS key-history/transparency level. **Acceptance:** client-checkpoint tamper-evidence is distinguished from independent witness-based transparency, and DS equivocation/split-view limits are stated.
- [ ] **P02-053 [OWNER][DECISION]** Approve the transparency claim level for the first release. **Acceptance:** operator-controlled append-only history is not marketed as independent key transparency.
- [ ] **P02-054 [IMPL]** Reconcile Auth session list semantics with cryptographic device list semantics in UI/documentation. **Acceptance:** revoking an Auth session, revoking a crypto device, and deleting local data are not presented as the same operation.

- [ ] **P02-055 [OWNER]** Manually review M02 for MC-004/MC-005 and corrected MC-021. **Acceptance:** device verification, revocation, and logout evidence is recorded per environment/platform.

## P03 — MLS conversation messaging and durable delivery

**Prerequisites:** M02; P00-074…P00-082 recorded; OpenMLS version pinned; device-credential directory interface stable. **Exit:** M03. The implementing agent writes code only when asked; the owner performs every build/test/validation. A conversation is an MLS group and every approved device is a leaf, so "DM" tasks below mean a two-account group. No hand-written X3DH/Double Ratchet/Sender Keys composition is an acceptable substitute for OpenMLS.

### P03-A — MLS adapter and versioned envelope

- [ ] **P03-001 [IMPL]** Draft ADR 0067 for the MLS conversation adapter, ciphersuite, group lifetime, storage-provider contract, and legacy separation. **Acceptance:** the design identifies the exact OpenMLS API boundary and does not label primitives alone as MLS.
- [ ] **P03-002 [IMPL]** Add the pinned OpenMLS stack to the Rust core with exact reviewed versions and an approved feature-flag allowlist. **Acceptance:** versions match P00-010/P00-075, debug/draft features are off, and no crate is added to an incompatible KMP target.
- [ ] **P03-003 [IMPL]** Define a narrow MLS adapter interface in `core:data`/`core:crypto` without exposing OpenMLS or FFI types to feature UI. **Acceptance:** group create/join, propose, commit, merge, encrypt, process, export, and typed failures are represented explicitly.
- [ ] **P03-004 [IMPL]** Implement Android FFI loading and initialization for the MLS core. **Acceptance:** initialization errors are typed, library-load failure is fail-closed, and the legacy cipher is never selected silently.
- [ ] **P03-005 [IMPL]** Implement iOS XCFramework linking and initialization for the same core/version. **Acceptance:** the Swift/KMP boundary preserves byte arrays and error classes without text encoding changes.
- [ ] **P03-006 [IMPL]** Implement the desktop MLS adapter for full participation per P00-015. **Acceptance:** desktop operates as a leaf with its own credential, cannot send legacy ciphertext under an MLS suite label, and keeps writes disabled until P01-057…P01-059 deliver and validate the desktop vault root.
- [ ] **P03-007 [IMPL]** Define a versioned transport envelope carrying the MLS message bytes plus routing metadata (conversation, group ID, sender device, client-message ID). **Acceptance:** routing fields that must be authenticated are placed in MLS AAD rather than trusted from the server row.
- [ ] **P03-008 [IMPL]** Implement strict envelope parsing with bounded sizes and no unknown-suite fallback before calling the MLS deserializer. **Acceptance:** malformed/truncated/oversized input returns a typed failure before protocol mutation or plaintext exposure.
- [ ] **P03-009 [IMPL]** Bind MLS AAD to account/conversation/client/sender context. **Acceptance:** a ciphertext moved to another conversation or client-message identity cannot be accepted as the same message.
- [ ] **P03-010 [IMPL]** Separate legacy envelope decoding from the MLS parser. **Acceptance:** suite selection is explicit and a legacy blob cannot be interpreted as an MLS message.
- [ ] **P03-011 [IMPL]** Define typed MLS failures for missing/expired KeyPackage, untrusted credential, wrong epoch, fork suspected, storage unavailable, vault unavailable, unsupported suite, and unknown delivery. **Acceptance:** callers distinguish retryable transport uncertainty from permanent authentication failure.

### P03-B — KeyPackage publication, single-use claim, and replenishment

- [ ] **P03-012a [IMPL]** Generate MLS KeyPackages through OpenMLS and the protected vault boundary. **Acceptance:** private init/encryption keys stay protected and the published payload contains only the public KeyPackage.
- [ ] **P03-012b [IMPL]** Persist KeyPackage private bundles in the MLS storage provider keyed by KeyPackage reference. **Acceptance:** a claimed KeyPackage can be matched to its private material and cannot be read across accounts/devices.
- [ ] **P03-013 [IMPL]** Implement KeyPackage references, the 28-day standard lifetime, the 84-day last-resort lifetime, and the 25/10 stock thresholds from ADR 0078 §1. **Acceptance:** references are unique, rotation never reuses private key material, and the values are configuration rather than scattered constants.
- [ ] **P03-014 [IMPL]** Add an additive KeyPackage-directory migration with public-only fields. **Acceptance:** legacy key exchange remains readable during expansion.
- [ ] **P03-015 [IMPL]** Implement authenticated KeyPackage upload for the current active device. **Acceptance:** the server rejects KeyPackages for another account/device or a revoked credential.
- [ ] **P03-016 [IMPL]** Implement a server-side atomic single-use KeyPackage claim. **Acceptance:** concurrent claims cannot return the same non-last-resort KeyPackage to two committers.
- [ ] **P03-017 [IMPL]** Implement claim consumption semantics for a committer that never delivers a Welcome. **Acceptance:** a claim is irrevocable consumption and is never returned to stock, a burned package is replaced by replenishment rather than reissuance, and any lease is observability-only (ADR 0078 §1).
- [ ] **P03-018 [IMPL]** Delete consumed KeyPackage private material only when the Welcome has been processed, preserving last-resort packages per policy. **Acceptance:** retry behavior follows OpenMLS Welcome/last-resort semantics rather than deleting keys blindly.
- [ ] **P03-019 [IMPL]** Add low-stock KeyPackage replenishment from the owning device. **Acceptance:** replenishment is idempotent, authenticated, and quota-bounded.
- [ ] **P03-020 [IMPL]** Rotate/republish KeyPackages before lifetime expiry and prune expired entries. **Acceptance:** rotation does not invalidate an in-flight Add and expired packages are not claimed.
- [ ] **P03-021a [IMPL]** Fetch the complete eligible recipient-device set in one bounded directory operation. **Acceptance:** partial directory results cannot silently omit an active device from an Add commit.
- [ ] **P03-021b [IMPL]** Check the 150-leaf ceiling against the whole eligible device set **before** claiming, then claim KeyPackages for that set. **Acceptance:** an Add that would exceed the ceiling is refused without burning any KeyPackage, and missing/exhausted stock produces a typed outcome rather than silently adding fewer devices.
- [ ] **P03-022 [IMPL]** Implement the approved last-resort KeyPackage fallback. **Acceptance:** the fallback is explicit, recorded as a weakened reuse guarantee, and never invents a static-key protocol.
- [ ] **P03-023 [IMPL]** Add server-side KeyPackage upload/claim quotas. **Acceptance:** a participant cannot drain another device's stock through unlimited claims.

### P03-C — Atomic group state and receive deduplication

- [ ] **P03-024 [IMPL]** Define the encrypted MLS group-state record keyed by account, local device, and group ID. **Acceptance:** one account/device cannot open another's group state.
- [ ] **P03-025a [IMPL]** Define the `(label, key) -> ciphertext` primitive layer for MLS records inside the P01 vault boundary, in the same Room transaction domain as messages and the outbox. **Acceptance:** read/read-list/write/append/delete/delete-list are the only primitives the adapter needs, and none writes plaintext.
- [ ] **P03-025b [IMPL]** Implement `StorageProvider<CURRENT_VERSION>` as a thin adapter over those primitives. **Acceptance:** all 72 trait methods are covered by delegation rather than bespoke logic, with `openmls_memory_storage` used only as a structural reference.
- [ ] **P03-025c [IMPL]** Authenticate each MLS record with owner/label/key/schema context. **Acceptance:** tampering or cross-owner substitution fails before any value reaches OpenMLS, which trusts loaded state.
- [ ] **P03-025d [IMPL]** Implement irrevocable deletion for group, epoch, and KeyPackage records. **Acceptance:** deletes are hard deletes with explicit `secure_delete`/WAL handling, and the residual SQLite page-remanence limit plus owner-key destruction path are documented.
- [ ] **P03-025e [IMPL]** Pin storage version `1` and fail closed on an unknown version. **Acceptance:** an unrecognized storage version refuses to load rather than reinterpreting bytes, and an OpenMLS version bump is routed to a migration task.
- [ ] **P03-026 [IMPL]** Serialize all MLS operations for the same group across app workers. **Acceptance:** concurrent encrypt/process/merge calls cannot race on one mutable group snapshot.
- [ ] **P03-027 [IMPL]** Define the atomic commit containing MLS group state, the canonical message/event record, and the dedupe marker. **Acceptance:** either all required local effects commit or none are reported complete.
- [ ] **P03-028 [IMPL]** Implement canonical incoming-message dedupe before a second state mutation. **Acceptance:** replay of an already processed message returns the existing result without advancing/consuming state again.
- [ ] **P03-029 [IMPL]** Configure `MaxEpochs(5)` and `SenderRatchetConfiguration::new(32, 1000)` from ADR 0078 §2 and implement incoming processing against them. **Acceptance:** state changes commit only with the accepted message, the values are configuration rather than literals, and neither `KeepAll` nor `usize::MAX` can be selected.
- [ ] **P03-030 [IMPL]** Persist a recoverable commit journal or equivalent transaction mechanism spanning the MLS storage provider and the app database. **Acceptance:** process death between the two stores has a defined recovery path.
- [ ] **P03-031 [IMPL]** Implement recovery of an incomplete receive commit on app restart. **Acceptance:** the message becomes committed once or remains safely unprocessed; group state and message rows cannot diverge permanently.
- [ ] **P03-032 [IMPL]** Bound past-epoch and out-of-order key storage and run the 7-day `delete_past_epoch_secrets()` pass on foreground and after catch-up. **Acceptance:** the epoch ceiling is enforced by the library even if the time-based pass never runs, and stale input cannot grow secret storage without limit.
- [ ] **P03-033 [IMPL]** Delete local group state for left/removed conversations and revoked local devices through the adapter. **Acceptance:** deleted state cannot be resurrected by a stale directory or Realtime snapshot.
- [ ] **P03-034 [IMPL]** Ensure MLS failure logs contain only typed error codes and non-sensitive identifiers. **Acceptance:** no plaintext, group-state bytes, epoch secrets, private keys, or recovery secrets are logged, and OpenMLS debug features stay disabled.

### P03-D — Group fan-out, durable outbox, and send confirmation

- [ ] **P03-035 [IMPL]** Resolve and checkpoint the committed leaf set before encrypting an application message. **Acceptance:** the sender encrypts to the current committed epoch, excludes pending/revoked leaves, and flags unapproved credential changes.
- [ ] **P03-036 [IMPL]** Encrypt one MLS application message per conversation message instead of per-recipient copies. **Acceptance:** every current leaf of the sender's own account and of the peer account can decrypt from the same ciphertext, with no shared account private key.
- [ ] **P03-037 [IMPL]** Bind the message to one canonical client-message ID, group ID, and epoch. **Acceptance:** server/client confirmation identifies the exact send attempt and epoch.
- [ ] **P03-038 [IMPL]** Persist the complete serialized MLS message in the durable encrypted outbox before network submission. **Acceptance:** process restart retries the same ciphertext bytes at the same epoch.
- [ ] **P03-039 [IMPL]** Make the MLS state advance and outbox persistence one atomic local transaction. **Acceptance:** a crash cannot leave advanced state with no durable message or durable ciphertext with uncommitted state.
- [ ] **P03-040 [IMPL]** Add an additive server message table/contract keyed by conversation, group, epoch, and canonical client ID. **Acceptance:** unique constraints prevent duplicate canonical rows.
- [ ] **P03-041 [IMPL]** Implement the server message-commit RPC with membership, suite, epoch, and client-ID validation. **Acceptance:** a caller cannot submit ciphertext for a conversation it is not a member of or an unsupported suite.
- [ ] **P03-042 [IMPL]** Make duplicate submission of the same canonical message idempotent. **Acceptance:** an identical retry returns the original confirmation without creating another message/event.
- [ ] **P03-043 [IMPL]** Reject conflicting ciphertext under an already used canonical client ID. **Acceptance:** the server does not accept re-encryption of unknown delivery as a new payload for the same identity.
- [ ] **P03-044 [IMPL]** Implement confirmation matching on canonical ID, message digest, group, and epoch. **Acceptance:** a server row for different bytes cannot falsely confirm the pending attempt.
- [ ] **P03-045 [IMPL]** Add an explicit DeliveryUnknown state after timeout/lost response. **Acceptance:** the client queries confirmation before any resend and never blindly re-encrypts the same client ID at a new epoch.
- [ ] **P03-046 [IMPL]** Report per-leaf processing status where the product requires it, without claiming transport-level per-device delivery guarantees the DS cannot provide. **Acceptance:** UI/server state does not claim every device read a message when only the group ciphertext was accepted.
- [ ] **P03-047 [IMPL]** Define behavior for a device added after a message was sent. **Acceptance:** the new leaf receives future epochs only; historical access is an explicit P08 recovery/history decision, not silent re-encryption.
- [ ] **P03-048 [IMPL]** Prevent plaintext or legacy fallback when the group cannot be resolved safely. **Acceptance:** the message remains pending/blocked with a typed reason.

### P03-E — Fetch, Realtime, offline, and legacy behavior

- [ ] **P03-049 [IMPL]** Fetch only the authenticated device's conversation messages and Welcome/commit stream through RLS-protected queries. **Acceptance:** another device/account cannot read another leaf's Welcome through direct table access.
- [ ] **P03-050 [IMPL]** Treat Realtime notifications as fetch hints rather than trusted plaintext or protocol authority. **Acceptance:** missing/duplicate hints do not replace authenticated fetch/dedupe or commit ordering.
- [ ] **P03-051 [IMPL]** Add resumable per-device sync cursors that advance only after local commit. **Acceptance:** a crash before commit causes safe refetch rather than permanent skipping of a commit.
- [ ] **P03-052 [IMPL]** Preserve offline legacy-history reading through the isolated legacy decoder. **Acceptance:** enabling MLS does not rewrite or delete existing history.
- [ ] **P03-053 [IMPL]** Gate MLS writes on conversation cutover state and all participating device capabilities. **Acceptance:** an old/unsupported device cannot cause a silent downgrade.
- [ ] **P03-054 [IMPL]** Expose pending, confirmed, blocked-credential-change, wrong-epoch, fork-suspected, and unknown-delivery states to the chat UI. **Acceptance:** the user distinguishes transport retry from security refusal without seeing secret details.
- [ ] **P03-055 [IMPL]** Add bounded message/envelope size and per-conversation write quotas. **Acceptance:** oversized payloads are rejected before unbounded database/Realtime work.
- [ ] **P03-056 [IMPL]** Update the send/receive architecture documentation with the exact atomicity, epoch, and retry invariants. **Acceptance:** future changes cannot treat an unknown RPC result as permission to serialize new ciphertext.

### P03-M — Owner-only manual acceptance

- [ ] **P03-057 [OWNER]** Manually build/install the P03 candidate on Android using synthetic accounts. **Acceptance:** build identifier, crate/toolchain versions, and installation result are recorded by the owner.
- [ ] **P03-058 [OWNER]** Manually build/install the P03 candidate on iOS using synthetic accounts. **Acceptance:** the iOS result is recorded independently.
- [ ] **P03-059 [OWNER]** Manually send Android→iOS in a new MLS conversation. **Acceptance:** the intended leaf opens the exact text and the server row contains ciphertext only.
- [ ] **P03-060 [OWNER]** Manually send iOS→Android in the same MLS conversation. **Acceptance:** bidirectional replies open at the agreed epoch without resetting to a static-key cipher.
- [ ] **P03-061 [OWNER]** Manually send to an account with two approved devices. **Acceptance:** both leaves decrypt the same group ciphertext and appear as separate leaves.
- [ ] **P03-062 [OWNER]** Manually deliver application messages out of order within the approved tolerance. **Acceptance:** all expected messages open once and duplicates do not create extra rows.
- [ ] **P03-063 [OWNER]** Manually replay an already delivered ciphertext. **Acceptance:** no second message appears and group state is not consumed twice.
- [ ] **P03-064 [OWNER]** Manually interrupt sending immediately after local persistence but before/around the RPC response. **Acceptance:** restart confirms or resends the exact same envelope without duplicate plaintext messages.
- [ ] **P03-065 [OWNER]** Manually interrupt receiving around the MLS-state/local-message commit boundary. **Acceptance:** restart yields one committed message or a safe retry, not state divergence.
- [ ] **P03-066 [OWNER]** Manually claim the final synthetic KeyPackage from two committing devices concurrently. **Acceptance:** only one claim succeeds for that package and fallback/replenishment behavior is recorded.
- [ ] **P03-067 [OWNER]** Manually exhaust synthetic KeyPackage stock and replenish from the owning device. **Acceptance:** new Adds resume under the documented last-resort/replenishment policy without private-key upload.
- [ ] **P03-068 [OWNER]** Manually revoke a recipient device before a new send. **Acceptance:** the Remove commit lands before the next message and the revoked leaf cannot decrypt it.
- [ ] **P03-069 [OWNER]** Manually change a peer credential without approval and attempt a send. **Acceptance:** the send is blocked for review and does not fall back to legacy/plaintext.
- [ ] **P03-070a [OWNER]** Manually perform a forward-secrecy experiment on disposable devices: preserve ciphertext, compromise current state after past-epoch secrets were deleted. **Acceptance:** the owner records exactly which past messages remain protected; no blanket claim is made from a happy-path chat.
- [ ] **P03-070b [OWNER]** Manually perform a post-compromise-security experiment on disposable devices: compromise a leaf, then complete a clean update/commit round-trip. **Acceptance:** the owner records which future messages regain protection and how many epochs it took; PCS is not inferred from FS.
- [ ] **P03-071 [OWNER]** Manually submit malformed, wrong-AAD, wrong-epoch, and conflicting-duplicate envelopes in a controlled backend environment. **Acceptance:** authentication/context/idempotency checks reject them without exposing another leaf's plaintext.
- [ ] **P03-072 [OWNER]** Manually open a legacy conversation after MLS cutover. **Acceptance:** old history remains readable and new writes follow the recorded cutover policy.
- [ ] **P03-073 [OWNER]** Manually inspect app logs and server payloads during the MLS procedures. **Acceptance:** no message plaintext, private key, epoch secret, group-state bytes, or token appears in captured logs/evidence.

### P03-N — Ciphersuite and credential completeness

- [ ] **P03-075 [IMPL]** Configure the owner-selected ciphersuite, credential type, and wire-format policy through OpenMLS. **Acceptance:** no custom or draft primitive composition is introduced and the exact security properties are recorded.
- [ ] **P03-076 [OWNER]** Manually verify ciphersuite/capability negotiation and unsupported-suite refusal. **Acceptance:** a client cannot silently downgrade the group's ciphersuite or accept an unknown one.
- [ ] **P03-077 [OWNER]** Manually review M03 and record MC-002 closure only for the validated protocol/properties. **Acceptance:** unsupported platforms and blocked race/compromise experiments remain explicit limitations.

### P03-P — MLS join, Welcome, and external commit

- [ ] **P03-078 [IMPL]** Implement two-stage Welcome processing so the user/policy can inspect the inviter and member set before joining. **Acceptance:** a declined Welcome is discarded and leaves no partial group state.
- [ ] **P03-079 [IMPL]** Enforce that a Welcome is only delivered/processed after its commit is accepted by the Delivery Service. **Acceptance:** an out-of-order Welcome cannot create an invalid local group instance.
- [ ] **P03-080 [IMPL]** Provide the ratchet tree to joining leaves via the approved mechanism (extension or DS fetch). **Acceptance:** a join without the required tree fails typed rather than producing a divergent group.
- [ ] **P03-081 [IMPL]** Implement the approved external-commit rejoin path for a device that lost group state. **Acceptance:** rejoin is authorized, epoch-correct, and cannot be used by a non-member to insert itself.
- [ ] **P03-082 [IMPL]** Persist pending proposals and staged commits durably with the group state. **Acceptance:** a crash between staging and merging does not lose or double-apply a proposal.
- [ ] **P03-083 [OWNER]** Manually decline a synthetic Welcome and inspect local state. **Acceptance:** no group is created and no KeyPackage private material is stranded without a recorded policy outcome.
- [ ] **P03-084 [OWNER]** Manually deliver a Welcome before its commit is accepted in a controlled environment. **Acceptance:** the client refuses or defers the join rather than creating a divergent group.
- [ ] **P03-085 [OWNER]** Manually rejoin a conversation through the approved external-commit path after deleting local group state. **Acceptance:** the device rejoins at the correct epoch and past messages remain unavailable unless history was explicitly transferred.
- [ ] **P03-086 [IMPL]** Create the Rust core crate with the pinned toolchain, exact OpenMLS versions, the approved feature allowlist, and UniFFI scaffolding. **Acceptance:** the crate contains no protocol logic yet, and the resolved feature graph matches ADR 0064.
- [ ] **P03-087 [IMPL]** Wrap every exported FFI entry point in `catch_unwind` with typed error mapping and `panic = "unwind"`. **Acceptance:** an induced panic surfaces as a typed error rather than unwinding into the JVM/Swift runtime or aborting the app.
- [ ] **P03-088 [IMPL]** Restrict the FFI crossing type set to opaque handles, byte arrays, identifiers, config values, and error enums, with Rust-side `zeroize` and `clonable` disabled. **Acceptance:** no private key or group-state bytes are returned to managed memory, and the residual managed-copy limit is documented.
- [ ] **P03-089 [IMPL]** Package and load the desktop native library per host OS/architecture through the JNA path. **Acceptance:** a missing, wrong-architecture, or version-mismatched library fails closed with a typed error and never falls back to legacy writes.

## P04 — MLS group membership, epochs, and fork safety

**Prerequisites:** M03; stable MLS conversation adapter; P00-074/P00-077/P00-081 recorded; group ceiling decided. **Exit:** M04. A server-generated epoch number alone is neither sender authentication nor forward secrecy; the MLS commit and the client's credential/membership validation are what authenticate a transition.

### P04-A — Group lifecycle and authenticated membership

- [ ] **P04-001 [IMPL]** Draft ADR 0068 for MLS group lifecycle, proposal/commit semantics, epoch management, admin authority, and the boundary between MLS membership authenticity and metadata hiding. **Acceptance:** the ADR does not claim MLS hides membership or timing from the Delivery Service.
- [ ] **P04-002 [IMPL]** Define the MLS group identity/suite mapping separately from legacy static-epoch ciphertext. **Acceptance:** clients cannot confuse the two formats and a legacy conversation cannot be relabeled as an MLS group.
- [ ] **P04-003 [IMPL]** Implement group creation through OpenMLS with the approved create config, extensions, and capabilities. **Acceptance:** group state is protected and the creator's leaf/credential matches the registered device identity.
- [ ] **P04-004 [IMPL]** Define the application-level membership policy carried in group context extensions (conversation ID, admin policy version, roster digest). **Acceptance:** policy data is authenticated by the MLS group state and cannot be rewritten by the server.
- [ ] **P04-005 [IMPL]** Bind every commit to the exact group ID, prior epoch, and resulting roster. **Acceptance:** a commit cannot be replayed into another group or epoch context.
- [ ] **P04-006 [IMPL]** Implement Add proposals that consume claimed KeyPackages for the exact eligible device set. **Acceptance:** revoked/pending devices are never added and every added leaf's credential is validated.
- [ ] **P04-007 [IMPL]** Persist group state, pending proposals, and staged commits through the encrypted MLS storage provider. **Acceptance:** state and consumed-proposal markers commit atomically.
- [ ] **P04-008 [IMPL]** Authenticate the sender leaf, epoch, group, and client ID of every processed message. **Acceptance:** a valid ciphertext from a non-member leaf or wrong context is rejected.
- [ ] **P04-009 [IMPL]** Deduplicate commits, proposals, and application messages before a second state mutation. **Acceptance:** duplicate delivery does not double-merge a commit or skip an epoch.
- [ ] **P04-010 [IMPL]** Define update/commit rotation on membership removal, device revocation, and suspected compromise. **Acceptance:** the removed leaf is excluded from the new epoch's key schedule and old secrets are not reused for new messages.

### P04-B — Delivery Service ordering and epoch transitions

- [ ] **P04-011 [IMPL]** Add additive server tables for the per-group ordered commit/proposal log and Welcome delivery. **Acceptance:** legacy membership remains readable during expansion.
- [ ] **P04-012 [IMPL]** Validate admin authority server-side for who may submit commits/proposals on behalf of the conversation. **Acceptance:** RLS/RPC prevents an ordinary member from forging an admin mutation, while clients still verify the MLS-level transition.
- [ ] **P04-013 [IMPL]** Verify the committer's leaf credential and the resulting member set client-side before merging a staged commit. **Acceptance:** server acceptance alone cannot silently rewrite the cryptographic roster.
- [ ] **P04-014 [IMPL]** Implement a single authoritative per-group commit **sequence** under a per-group lock, recording the committer's claimed prior epoch separately. **Acceptance:** ordering is linear and clients never observe an epoch without its commit, while the DS does not claim the ordered commit is cryptographically valid and does not hard-advance an epoch it cannot inspect (ADR 0077).
- [ ] **P04-015 [IMPL]** Implement member-add transition with Welcome delivery only after commit acceptance. **Acceptance:** the new leaf joins the same epoch the group merged and cannot be left with an invalid group instance.
- [ ] **P04-016 [IMPL]** Implement member-remove transition with the resulting epoch rotation. **Acceptance:** the removed account/device cannot derive the next epoch's secrets.
- [ ] **P04-017 [IMPL]** Implement voluntary-leave transition with local state retirement. **Acceptance:** the leaving device cannot publish into later epochs and its local secrets are deleted per policy.
- [ ] **P04-018 [IMPL]** Implement admin-role changes as authenticated group-context/policy updates. **Acceptance:** a demoted device cannot authorize a later membership change under the recorded policy.
- [ ] **P04-019 [IMPL]** Invalidate cached leaf sets on membership/credential changes. **Acceptance:** subsequent sends use the newly committed epoch rather than a stale snapshot.
- [ ] **P04-020 [IMPL]** Document Realtime authorization-cache limits during removal. **Acceptance:** access to hints/old ciphertext is distinguished from access to future epoch secrets.

### P04-C — Typed refusals, commit races, and durable sends

- [ ] **P04-021 [IMPL]** Preserve WrongEpoch, NotMember, CredentialUntrusted, CommitConflict, ForkSuspected, AlreadyCommitted, and permanent-invalid results through the group adapter. **Acceptance:** no typed refusal is collapsed to null at the message boundary.
- [ ] **P04-022 [IMPL]** Map refusal classes to distinct domain/UI outcomes. **Acceptance:** a temporary epoch race is not shown as an irreversible encryption defect.
- [ ] **P04-023 [IMPL]** Implement bounded epoch refresh and commit retry only before a message has been durably serialized. **Acceptance:** refresh has a retry limit and revalidates membership/credentials.
- [ ] **P04-024 [IMPL]** Prevent re-encryption under a new epoch after the exact ciphertext enters the durable outbox. **Acceptance:** unknown delivery uses confirmation/retry of the same bytes.
- [ ] **P04-025 [IMPL]** Handle AlreadyCommitted as confirmation/reconciliation rather than a second commit. **Acceptance:** duplicate publication does not advance the epoch twice or create a second membership record.
- [ ] **P04-026 [IMPL]** Block sending after NotMember or revoked-device refusal. **Acceptance:** repeated retry cannot bypass membership removal.
- [ ] **P04-027 [IMPL]** Require credential-change review before committing an Add/Update for a changed member identity. **Acceptance:** the group does not silently trust a replacement credential.
- [ ] **P04-028 [IMPL]** Track per-epoch Welcome delivery and join completion by leaf. **Acceptance:** a partially joined member set is visible and can resume without duplicating committed Adds.
- [ ] **P04-029 [IMPL]** Add server-side uniqueness for group/epoch/commit identity. **Acceptance:** conflicting commit bytes cannot overwrite an accepted commit.
- [ ] **P04-030 [IMPL]** Add bounded commit/proposal size and rate quotas plus the 150-leaf ceiling from ADR 0078 §4. **Acceptance:** oversized membership churn cannot cause unbounded work, and a commit that would exceed 150 leaves is rejected by the DS and by merging clients.

### P04-D — Offline catch-up, forks, and history

- [ ] **P04-031 [IMPL]** Implement ordered commit catch-up from the last locally merged epoch. **Acceptance:** gaps produce a blocked state rather than trusting an arbitrary latest roster.
- [ ] **P04-032 [IMPL]** Define the offline catch-up limit consistently with the 5-epoch retention ceiling in ADR 0078 §2, with an explicit resync requirement. **Acceptance:** exceeding the limit routes to the unavailable-history state rather than silently discarding membership authenticity or fabricating plaintext.
- [ ] **P04-033 [IMPL]** Apply the approved past-epoch retention policy to historical message decryption. **Acceptance:** cache/secret eviction alone is not described as permanent history loss when ciphertext and retained secrets still permit decryption.
- [ ] **P04-034 [IMPL]** Persist leaf credential pins with the exact group/leaf/credential fingerprint. **Acceptance:** a pin from another group or a replaced device is not accepted.
- [ ] **P04-035 [IMPL]** Bootstrap historical sender authenticity from the authenticated commit history. **Acceptance:** a current-roster-only shortcut cannot authenticate a departed historical sender.
- [ ] **P04-036 [IMPL]** Define group-history behavior for a newly linked device. **Acceptance:** the client distinguishes future epochs, explicitly transferred history, and unavailable old epochs.
- [ ] **P04-037 [IMPL]** Preserve legacy group history read-only through its own decoder/pins. **Acceptance:** new MLS state does not rewrite legacy epoch ciphertext.
- [ ] **P04-038 [IMPL]** Add a clear unavailable-history state for deleted past-epoch secrets. **Acceptance:** the UI does not fabricate plaintext or accept an unauthenticated forwarded key.
- [ ] **P04-039 [IMPL]** Update group security documentation with the FS/PCS limits of the MLS epoch design. **Acceptance:** past recipient copies, compromised-leaf windows, and update-round-trip requirements are explicit.

### P04-M — Owner-only manual acceptance

- [ ] **P04-040 [OWNER]** Manually create a synthetic MLS group with at least two accounts and multiple devices. **Acceptance:** every eligible leaf joins the same epoch and the member set matches the intended device list.
- [ ] **P04-041 [OWNER]** Manually send a sequence of group messages from one device. **Acceptance:** recipients open the sequence and server ciphertext does not reuse a static epoch-wide content key.
- [ ] **P04-042 [OWNER]** Manually deliver supported out-of-order messages and duplicate commits/proposals. **Acceptance:** each message/epoch effect commits once.
- [ ] **P04-043 [OWNER]** Manually add a member while another device prepares a message. **Acceptance:** the racing device refreshes safely before serialization or preserves already serialized bytes.
- [ ] **P04-044 [OWNER]** Manually remove a member/device and send a later group message. **Acceptance:** the removed leaf cannot open the new message.
- [ ] **P04-045 [OWNER]** Manually revoke a member's device while its other device remains in the group. **Acceptance:** only the revoked leaf loses future epochs.
- [ ] **P04-046 [OWNER]** Manually submit a commit from a non-admin or non-member device in a controlled environment. **Acceptance:** server authorization and client credential/membership validation reject the transition.
- [ ] **P04-047 [OWNER]** Manually replay a commit or Welcome into another group/epoch context. **Acceptance:** authenticated context validation rejects it.
- [ ] **P04-048 [OWNER]** Manually take a receiving device offline across several epochs and reconnect within the supported catch-up window. **Acceptance:** authorized messages become readable without trusting a commit gap.
- [ ] **P04-049 [OWNER]** Manually exceed the past-epoch retention limit while historical ciphertext remains available. **Acceptance:** the result matches the documented FS/history trade-off rather than an unexplained failure.
- [ ] **P04-050 [OWNER]** Manually open historical messages from a sender who later left. **Acceptance:** the result matches the documented pin/membership-history policy.
- [ ] **P04-051 [OWNER]** Manually link a new device and inspect old/new group history. **Acceptance:** unavailable old epochs are labeled accurately and future epochs work.
- [ ] **P04-052 [OWNER]** Manually exercise the 150-leaf ceiling on available devices/accounts, recording any simulation limits. **Acceptance:** commit payload size and processing latency at 150 leaves are recorded as the evidence that sets the P00-013 revisit threshold, without claiming untested devices passed.

### P04-N — Fork detection and recovery

- [ ] **P04-054 [OWNER]** Manually verify removed-member Realtime hint/cache behavior after the documented token/policy lifetime. **Acceptance:** future epoch secrets are unavailable and residual metadata/hint exposure is recorded as a limit.
- [ ] **P04-055 [IMPL]** Document the exact OpenMLS version, license, maintenance, advisory, and audit status used for groups. **Acceptance:** the group protocol is traceable to a reviewed artifact rather than an unnamed adapter.
- [ ] **P04-056 [OWNER]** Manually verify that a failed commit or missing Welcome cannot fall back to legacy static-epoch ciphertext. **Acceptance:** the message remains blocked/pending with a typed reason.
- [ ] **P04-057 [OWNER]** Manually review M04 for MC-003, MC-007, MC-018, and MC-024. **Acceptance:** the owner records the exact protocol properties and remaining group-history limits.
- [ ] **P04-058 [IMPL]** Implement fork detection by comparing local epoch/confirmation state with the DS commit log. **Acceptance:** divergence is detected and surfaced rather than producing silent undecryptable messages.
- [ ] **P04-059 [IMPL]** Implement the bounded fork-recovery procedure from ADR 0078 §2: `readd` for a known small divergent set, `reboot` otherwise, stopping after 2 failed attempts. **Acceptance:** recovery preserves history read-only, requires authorized action, never auto-rejoins externally, and cannot loop indefinitely.
- [ ] **P04-060 [IMPL]** Define behavior for messages received while a fork is unresolved. **Acceptance:** the client blocks or labels them explicitly instead of dropping them silently.
- [ ] **P04-061 [OWNER]** Manually force two devices to merge conflicting commits in a controlled environment. **Acceptance:** the fork is detected, reported, and recovered through the documented procedure with recorded evidence.
- [ ] **P04-062 [OWNER]** Manually verify that a DS attempting to show different commit histories to different leaves is detected. **Acceptance:** the split view is surfaced as a security event rather than accepted as normal operation.
- [ ] **P04-063 [IMPL]** Bind each Welcome to the exact winning commit hash rather than only an epoch number. **Acceptance:** a Welcome for a losing or superseded commit is discarded and cannot initialize a member (RFC 9750 §5.2.3).
- [ ] **P04-064 [IMPL]** Implement an authorized supersede path for an ordered-but-rejected commit. **Acceptance:** a group whose members all reject the DS-ordered commit can advance instead of deadlocking, and the DS never hard-advances an authoritative epoch it cannot validate (RFC 9750 §5.3.2).
- [ ] **P04-065 [IMPL]** Forbid automatic external rejoin on invalid-commit or undecryptable-message events. **Acceptance:** recovery is an explicit user-visible action, and GroupInfo is checked against local pins and authenticated commit history before use (RFC 9750 §5.3.4).
- [ ] **P04-066 [OWNER]** Manually post a commit that the DS orders but every client rejects, in a controlled environment. **Acceptance:** the group recovers through the supersede path rather than becoming permanently stuck, and the evidence records the recovery steps.
- [ ] **P04-067 [OWNER]** Manually serve a rolled-back or corrupted GroupInfo during an external rejoin attempt. **Acceptance:** the client refuses the rollback rather than rejoining a state that could contain a compromised leaf.

## P05 — Encrypted actions, search, typing, and auxiliary privacy

**Prerequisites:** M03; group-event contract from P04 for group actions. **Exit:** M05. Preserve working local-search behavior rather than replacing it with server plaintext search.

### P05-A — Append-only message events

- [ ] **P05-001 [IMPL]** Draft ADR 0069 defining encrypted edit, delete, reaction, receipt, reply, forward, pin, poll, and expiration events. **Acceptance:** each action states its audience, metadata, and recipient-copy limits.
- [ ] **P05-002 [IMPL]** Define a canonical event envelope bound to conversation, original message, actor device, and audience/epoch. **Acceptance:** an event cannot be replayed against another message or audience.
- [ ] **P05-003 [IMPL]** Add additive append-only event storage with canonical event uniqueness. **Acceptance:** existing messages remain readable and duplicate events cannot create duplicate effects.
- [ ] **P05-004 [IMPL]** Implement event fan-out through the current DM/group protocol audience. **Acceptance:** action plaintext/keys are not stored as server-readable columns.
- [ ] **P05-005 [IMPL]** Implement ordered local event reduction with duplicate detection. **Acceptance:** applying the same event twice does not change the final message state twice.
- [ ] **P05-006 [IMPL]** Define conflict rules for concurrent edits/deletes/reactions. **Acceptance:** deterministic reduction does not invent actor authority or resurrect deleted local content.

### P05-B — Individual action semantics

- [ ] **P05-007 [IMPL]** Implement edit as a new encrypted revision referencing the original message. **Acceptance:** the original ciphertext is not mutated in place.
- [ ] **P05-008 [IMPL]** Bind edit decryption to the original audience and author. **Acceptance:** a newly added member does not automatically gain old edit plaintext.
- [ ] **P05-009 [IMPL]** Implement delete-for-everyone as an authenticated tombstone event. **Acceptance:** clients hide matching local content but the product does not promise remote forensic erasure.
- [ ] **P05-010 [IMPL]** Implement local-only delete/hide without changing other participants' history. **Acceptance:** a personal hide is not broadcast as author deletion.
- [ ] **P05-011 [IMPL]** Implement reactions as encrypted authenticated events under the selected metadata policy. **Acceptance:** the server does not receive a plaintext emoji column for protected conversations.
- [ ] **P05-012 [IMPL]** Implement read receipts under the approved minimization policy. **Acceptance:** required routing metadata is documented and content keys are never included.
- [ ] **P05-013 [IMPL]** Bind replies to the original message/conversation context. **Acceptance:** quoted content is encrypted for the current audience rather than copied as server plaintext.
- [ ] **P05-014 [IMPL]** Implement forward as a fresh encryption for the destination audience. **Acceptance:** original ciphertext/keys are not reused in another conversation.
- [ ] **P05-015 [IMPL]** Implement pin/unpin as an authenticated event or explicitly local preference according to ADR 0069. **Acceptance:** local and shared pin semantics are not conflated.
- [ ] **P05-016 [IMPL]** Migrate protected poll ballots to the canonical authenticated event contract. **Acceptance:** ballot content and voter authority remain bound to the poll/conversation/epoch.
- [ ] **P05-017 [IMPL]** Validate poll revision/close authority through signed/authenticated events. **Acceptance:** a non-author cannot close or rewrite a protected poll by forging a server row.
- [ ] **P05-018 [IMPL]** Implement disappearing-message timers from authenticated event metadata. **Acceptance:** timers trigger local deletion only and do not claim screenshots/exports are revoked.
- [ ] **P05-019 [IMPL]** Ensure expiration cleanup removes associated local previews/cache references. **Acceptance:** a message can disappear while a notification/widget/search copy remains only if explicitly allowed; default is no stale copy.

### P05-C — Typing integrity and local search

- [ ] **P05-020 [IMPL]** Remove trust in a client-supplied typing `user_id` as the sender authority. **Acceptance:** receiver state uses a server-stamped identity or authenticated device event.
- [ ] **P05-021 [IMPL]** Enforce typing sender/topic membership on the server or verify a signed ephemeral payload. **Acceptance:** an authorized member cannot make another member appear to type.
- [ ] **P05-022 [IMPL]** Bound typing event lifetime and rate on the receiver/server path. **Acceptance:** stale or excessive events cannot create permanent UI state or unbounded traffic.
- [ ] **P05-023 [IMPL]** Preserve `SearchMessagesUseCase.isLocalOnly` behavior for sealed conversations. **Acceptance:** content queries for protected chats do not go to a server text-search RPC.
- [ ] **P05-024 [IMPL]** Define local search indexing over authorized decrypted/protected local records. **Acceptance:** the index does not include another owner's or inaccessible conversation's content.
- [ ] **P05-025 [IMPL]** Protect or minimize any persisted local search index according to ADR 0066. **Acceptance:** search does not reintroduce a plaintext shadow database.
- [ ] **P05-026 [IMPL]** Update local search results after edit/delete/expiration events. **Acceptance:** deleted/expired content is not returned from a stale index.
- [ ] **P05-027 [IMPL]** Keep pagination limits for local search without sending query text to Supabase. **Acceptance:** large histories do not cause unbounded main-thread/memory work.

### P05-D — Link previews and metadata policy

- [ ] **P05-028 [OWNER][DECISION]** Choose the protected-chat link-preview policy: disabled, owner-approved external fetch, or a separately reviewed privacy proxy. **Acceptance:** URL/IP leakage is explicit; no proxy is assumed to exist.
- [ ] **P05-029 [IMPL]** Apply the approved default to `UnfurlLinkUseCase` for sealed conversations. **Acceptance:** protected message URLs are not silently submitted to the existing server unfurl function by default.
- [ ] **P05-030 [IMPL]** Add an explicit per-action consent boundary if external link preview is enabled. **Acceptance:** the user understands the URL leaves the E2EE content boundary.
- [ ] **P05-031 [IMPL]** Minimize link-preview function logs/retention according to the approved policy. **Acceptance:** no message text or identity key is logged with fetched URLs.
- [ ] **P05-032 [IMPL]** Document action/receipt/typing metadata visible to Supabase. **Acceptance:** the privacy table distinguishes encrypted content from unavoidable or chosen routing metadata.
- [ ] **P05-033 [IMPL]** Add bounded event-size/rate controls for actions and typing. **Acceptance:** a participant cannot amplify action traffic without server limits.
- [ ] **P05-034 [IMPL]** Update feature documentation to remove any promise that delete-for-everyone erases recipient copies. **Acceptance:** UI and docs use the same limited guarantee.

### P05-M — Owner-only manual acceptance

- [ ] **P05-035 [OWNER]** Manually edit a protected message and inspect server storage. **Acceptance:** a new ciphertext event exists and no plaintext edit column is written.
- [ ] **P05-036 [OWNER]** Manually add a new group member after an old edit. **Acceptance:** the new member does not automatically decrypt the old edit outside the approved history policy.
- [ ] **P05-037 [OWNER]** Manually delete a message for everyone, then inspect a recipient's exported/saved copy scenario. **Acceptance:** participating clients hide the message where supported while the documented copy-erasure limit remains true.
- [ ] **P05-038 [OWNER]** Manually react, remove a reaction, and replay the same event. **Acceptance:** final state is correct once and protected emoji content is not server plaintext.
- [ ] **P05-039 [OWNER]** Manually send read receipts and inspect the stored payload. **Acceptance:** only approved metadata is present and no content/key material leaks.
- [ ] **P05-040 [OWNER]** Manually reply and forward between two protected conversations. **Acceptance:** reply context is correct and forward ciphertext is newly bound to the destination.
- [ ] **P05-041 [OWNER]** Manually vote in a protected poll and attempt a duplicate/conflicting ballot. **Acceptance:** the selected poll rules produce one authorized effect.
- [ ] **P05-042 [OWNER]** Manually send a typing payload claiming another member's identity from an authorized participant. **Acceptance:** the other member is not shown as typing.
- [ ] **P05-043 [OWNER]** Manually search a sealed conversation while observing outbound requests. **Acceptance:** results come from local authorized data and the query text is not sent to Supabase.
- [ ] **P05-044 [OWNER]** Manually edit/delete/expire a searchable message and search again. **Acceptance:** stale plaintext is not returned from the local index.
- [ ] **P05-045 [OWNER]** Manually send a URL in a protected chat under the approved preview policy. **Acceptance:** outbound behavior matches consent/default and no hidden server fetch occurs.
### P05-E — Message-kind and location completeness

- [ ] **P05-047 [IMPL]** Apply the P00 message-kind matrix to the encrypted event/payload contracts. **Acceptance:** every supported kind has an explicit sealed payload, action, and audience rule.
- [ ] **P05-048 [OWNER][DECISION]** Approve the location-message privacy policy for map tiles/geocoding. **Acceptance:** encrypted message content is distinguished from location leakage caused by external map requests.
- [ ] **P05-049 [IMPL]** Apply the approved location privacy policy to the location picker/viewer path. **Acceptance:** protected location content is not sent to Supabase as plaintext and external tile/geocode behavior matches consent.

- [ ] **P05-050 [OWNER]** Manually review M05 for MC-013/MC-014/MC-016/MC-017/MC-019 subjects and MC-025. **Acceptance:** exact remaining metadata and the verified MC-017/MC-019 subject replacements are recorded.

## P06 — Attachment registry, encrypted media, and safe deletion

**Prerequisites:** M00 containment; P01 protected storage; P03/P04 audience contracts for new media. **Exit:** M06. This phase fixes the root lifecycle defect; pausing a cron job is not the final fix.

### P06-A — Durable object/reference registry

- [ ] **P06-001 [IMPL]** Draft ADR 0070 covering object identity, references, upload states, retention, and Storage API deletion. **Acceptance:** message attachments, group photos, avatars/stickers, exports, and scratch uploads are classified separately.
- [ ] **P06-002 [IMPL]** Add an additive attachment-object registry with owner, bucket/path, content type/size policy, and lifecycle state. **Acceptance:** an uploaded protected object cannot be treated as unreferenced merely because `message_attachments` lacks a row.
- [ ] **P06-003 [IMPL]** Add a reference table linking registry objects to messages/conversations/exports. **Acceptance:** multiple legitimate references are represented without duplicating physical ownership.
- [ ] **P06-004 [IMPL]** Backfill registry entries for discoverable existing protected message objects using a reviewed one-time migration/procedure. **Acceptance:** live synthetic references are preserved and unknown objects are not guessed into deletion.
- [ ] **P06-005 [IMPL]** Register `conversations.group_photo_path` objects explicitly. **Acceptance:** group photos no longer depend on an unrelated message-attachment row for lifetime.
- [ ] **P06-006 [IMPL]** Register other retained media classes according to the P06-001 inventory. **Acceptance:** each class has a reference owner and cleanup rule.
- [ ] **P06-007 [IMPL]** Add upload reservation with expiry and owner-bound object path. **Acceptance:** another account cannot claim or reference the reservation.
- [ ] **P06-008 [IMPL]** Transition reservation to uploaded only after ciphertext upload completion is confirmed. **Acceptance:** a partial upload is not published as a complete attachment.
- [ ] **P06-009 [IMPL]** Commit object references in the same server transaction as the message/conversation change that uses them. **Acceptance:** a committed protected message cannot point to an unregistered/deletable object.
- [ ] **P06-010 [IMPL]** Reject message commit when a required attachment reference is missing or owned incorrectly. **Acceptance:** the client receives a typed failure before the message becomes visible as sent.
- [ ] **P06-011 [IMPL]** Define idempotent upload retry by reservation/object digest. **Acceptance:** retry does not create conflicting registry entries for the same canonical attachment.

### P06-B — Encrypted stream and key audience

- [ ] **P06-012 [IMPL]** Define a versioned encrypted attachment manifest with object digest, size, chunk count, and finalization tag. **Acceptance:** truncation/reordering/missing chunks are detectable.
- [ ] **P06-013 [IMPL]** Deliver a random per-object content key AEAD-wrapped inside the MLS application message for the committed leaf audience (ADR 0078 §3). **Acceptance:** Storage metadata and push payloads contain no plaintext content key, and forwarding re-wraps the key for the new audience rather than reusing the original envelope.
- [ ] **P06-014 [IMPL]** Bind manifest additional data to conversation/message/object identity. **Acceptance:** ciphertext copied to another message context fails authentication.
- [ ] **P06-015 [IMPL]** Implement chunk sequence/authentication checks during download. **Acceptance:** dropped/reordered/duplicate chunks cannot produce accepted partial plaintext.
- [ ] **P06-016 [IMPL]** Verify final digest/size before exposing a completed decrypted file. **Acceptance:** incomplete media remains temporary and is never labeled fully downloaded.
- [ ] **P06-065 [IMPL]** Document and implement the media forward-secrecy asymmetry from ADR 0078 §3. **Acceptance:** deleting past-epoch secrets is never described as erasing media access, and media erasure is tied to deleting the local message record plus the P06 remote-object lifecycle.
- [ ] **P06-017 [IMPL]** Apply protected cache/scratch rules to thumbnails and transcoded derivatives. **Acceptance:** a protected original does not leave an unreviewed plaintext thumbnail cache.
- [ ] **P06-018 [IMPL]** Encrypt or explicitly classify group-photo/avatar metadata under the approved policy. **Acceptance:** the product does not accidentally call public profile metadata secret.
- [ ] **P06-019 [IMPL]** Use private-bucket authorization for protected content downloads. **Acceptance:** an unauthorized account cannot fetch the ciphertext through a broad Storage policy.
- [ ] **P06-020 [IMPL]** Define signed-URL lifetime and cache behavior for protected objects. **Acceptance:** documentation states that an issued URL is not individually revocated merely because a database row changes.
- [ ] **P06-021 [IMPL]** Add upload/download size and chunk-count limits. **Acceptance:** malformed manifests cannot cause unbounded storage, memory, or decryption work.

### P06-C — Safe retention and Storage API worker

- [ ] **P06-022 [IMPL]** Replace the retention orphan predicate with registry lifecycle/reference checks. **Acceptance:** active message attachments and group photos are never candidates while referenced.
- [ ] **P06-023 [IMPL]** Make retention mark deletion candidates transactionally without deleting Storage metadata directly. **Acceptance:** the queue contains only objects satisfying the documented unreferenced/expired state.
- [ ] **P06-024 [IMPL]** Implement an authorized Edge Function/worker that deletes queued objects through the Supabase Storage API. **Acceptance:** service credentials remain server-only and every result is checked.
- [ ] **P06-025 [IMPL]** Handle partial bulk-delete results per object. **Acceptance:** one successful deletion does not mark the entire batch complete.
- [ ] **P06-026 [IMPL]** Record physical-delete confirmation before removing the registry's authoritative object record. **Acceptance:** metadata loss cannot hide an object whose physical deletion failed.
- [ ] **P06-027 [IMPL]** Add bounded retry/backoff and a dead-letter state for failed object deletion. **Acceptance:** failures remain visible and do not loop forever.
- [ ] **P06-028 [IMPL]** Make repeated worker invocation idempotent. **Acceptance:** already deleted objects are reconciled without deleting a different object's reference.
- [ ] **P06-029 [IMPL]** Remove direct `storage.objects` deletion from the retention definition. **Acceptance:** source inspection shows retention uses queue + Storage API only.
- [ ] **P06-030 [IMPL]** Keep the P00 safety guard closed until the owner validates the complete registry/worker path. **Acceptance:** deploying code does not automatically resume destructive cleanup.
- [ ] **P06-031 [IMPL]** Add an owner-visible dry-run report of candidate counts/reasons without exposing content. **Acceptance:** the owner can review what would be deleted before enabling it.
- [ ] **P06-032 [IMPL]** Add an explicit server safety switch/setting for enabling physical cleanup after validation. **Acceptance:** only the authorized owner/admin path can open it.
- [ ] **P06-033 [IMPL]** Update retention run logs to distinguish queued, physically deleted, failed, and skipped counts. **Acceptance:** the UI no longer reports a SQL row count as physical-object deletion success.
- [ ] **P06-034 [IMPL]** Add a reconciliation procedure for registry entries whose physical object is already missing. **Acceptance:** missing objects are reported and repaired under policy without guessing ownership.
- [ ] **P06-035 [IMPL]** Add a separately reviewed orphan-candidate inventory for historical objects not safely backfillable. **Acceptance:** unknown historical objects are not bulk-deleted by assumption.

### P06-D — Account deletion, DSAR, and user media actions

- [ ] **P06-036 [IMPL]** Replace account-deletion direct Storage SQL with registry delete-queue transitions. **Acceptance:** account data deletion does not bypass physical-object lifecycle.
- [ ] **P06-037 [IMPL]** Define account-deletion behavior for objects referenced by other participants' retained history. **Acceptance:** deleting an account does not unexpectedly destroy another participant's authorized copy without an explicit policy.
- [ ] **P06-038 [IMPL]** Replace DSAR/export temporary-object direct SQL cleanup with the same Storage API lifecycle. **Acceptance:** export cleanup records physical deletion results.
- [ ] **P06-039 [IMPL]** Route group-photo replacement/removal through registry reference transitions. **Acceptance:** the old object is queued only after the conversation no longer references it.
- [ ] **P06-040 [IMPL]** Route attachment removal/expiration through registry reference transitions. **Acceptance:** a still-referenced album/document cannot be deleted because one message view was hidden.
- [ ] **P06-041 [IMPL]** Document that account deletion cannot erase recipient plaintext exports/screenshots. **Acceptance:** account-service deletion and recipient-copy limits are separate statements.
- [ ] **P06-042 [IMPL]** Update Supabase Storage README with grants, worker authority, lifecycle states, and manual deployment order. **Acceptance:** no client receives the service-role key and no SQL-delete shortcut remains documented.

### P06-M — Owner-only manual acceptance

- [ ] **P06-043 [OWNER]** Manually send a protected photo/document in a synthetic conversation and inspect its registry/reference rows. **Acceptance:** the committed message has a live object reference before retention can run.
- [ ] **P06-044 [OWNER]** Manually set/replace/remove a synthetic group photo. **Acceptance:** the current photo remains referenced and only the old unreferenced object becomes an eligible candidate.
- [ ] **P06-045 [OWNER]** Manually interrupt an upload before completion. **Acceptance:** no complete message references a partial object and the reservation follows its expiry/cleanup policy.
- [ ] **P06-046 [OWNER]** Manually retry the interrupted upload. **Acceptance:** one canonical attachment/reference result exists without conflicting ownership.
- [ ] **P06-047 [OWNER]** Manually truncate, reorder, or tamper with a synthetic encrypted download. **Acceptance:** the client rejects the file before presenting it as complete plaintext.
- [ ] **P06-048 [OWNER]** Manually attempt protected-object download from an unauthorized synthetic account. **Acceptance:** Storage authorization denies access.
- [ ] **P06-049 [OWNER]** Manually run retention dry-run with live protected messages and group photos. **Acceptance:** none appears as a deletion candidate.
- [ ] **P06-050 [OWNER]** Manually enable cleanup in a test environment with one expired unreferenced synthetic object. **Acceptance:** the Storage API removes the physical object and the registry records confirmation.
- [ ] **P06-051 [OWNER]** Manually force a partial/batch deletion failure with synthetic objects. **Acceptance:** failed objects remain queued/visible and are not falsely reported deleted.
- [ ] **P06-052 [OWNER]** Manually rerun the cleanup worker after partial failure. **Acceptance:** retry is idempotent and completes only the remaining eligible objects.
- [ ] **P06-053 [OWNER]** Manually delete a synthetic account with owned and shared-reference objects. **Acceptance:** account data and object lifetimes match the approved shared-history policy without direct Storage SQL.
- [ ] **P06-054 [OWNER]** Manually create/export/delete a synthetic DSAR package. **Acceptance:** temporary physical objects are cleaned through the API and export access expires as documented.
- [ ] **P06-055 [OWNER]** Manually inspect historical orphan candidates without deleting them. **Acceptance:** uncertain objects remain quarantined for owner review rather than being guessed safe to erase.
- [ ] **P06-056 [OWNER][DECISION]** Decide whether the validated P06 path may replace P00 containment in production. **Acceptance:** dry-run, partial-failure, account/DSAR, and active-reference evidence are all reviewed.
- [ ] **P06-057 [OWNER]** If approved, manually deploy the exact reviewed P06 backend changes and record live versions. **Acceptance:** client/server expansion order is respected and cleanup remains disabled until the final owner step.
- [ ] **P06-058 [OWNER]** If approved, manually open the cleanup safety setting after deployment verification. **Acceptance:** the first production run is bounded/observed and active protected references remain readable.
### P06-N — Additional media classes

- [ ] **P06-060 [IMPL]** Add sticker-pack backup objects/references to the registry lifecycle. **Acceptance:** sticker backups cannot be treated as orphaned while referenced by the account.
- [ ] **P06-061 [IMPL]** Add link-preview temporary object/cache cleanup to the approved lifecycle if such objects exist. **Acceptance:** temporary preview data has an owner, expiry, and Storage API/local cleanup path.
- [ ] **P06-062 [OWNER]** Manually verify sticker-pack backup restore/delete lifecycle with synthetic data. **Acceptance:** referenced packs survive retention and deleted packs follow the physical-delete confirmation policy.
- [ ] **P06-063 [OWNER]** Manually verify link-preview cache/temporary-object cleanup and privacy. **Acceptance:** cleanup matches the approved URL/metadata policy and does not delete unrelated protected media.

- [ ] **P06-064 [OWNER]** Manually review M06 and record MC-001 closure with environment-specific evidence. **Acceptance:** containment-only status is not mislabeled as a completed lifecycle fix.

## P07 — Generic push and notification-extension boundary

**Prerequisites:** M02 device identity; M03 canonical message contract; P00 generic-notification decision. **Exit:** M07. This phase intentionally does not port the current stateless decoder into a stateful MLS extension.

### P07-A — Device-bound registration

- [ ] **P07-001 [IMPL]** Draft ADR 0071 defining generic remote push, local in-app presentation, and the NSE boundary. **Acceptance:** copied MLS group state is explicitly rejected and richer options are deferred.
- [ ] **P07-002 [IMPL]** Bind push registration to authenticated account, cryptographic device ID, installation ID, and platform. **Acceptance:** knowing a push token alone is insufficient to attach it to another account/device.
- [ ] **P07-003 [IMPL]** Add an additive push-registration contract/RPC for the device binding. **Acceptance:** legacy token rows remain usable during expansion but cannot authorize new-suite registration by token alone.
- [ ] **P07-004 [IMPL]** Reject push-token reassignment without authority over the source registration or an explicit safe expiry/replace rule. **Acceptance:** a malicious caller cannot steal notifications by submitting a known token.
- [ ] **P07-005 [IMPL]** Make token refresh/update idempotent for the same device binding. **Acceptance:** duplicate registration does not produce duplicate sends.
- [ ] **P07-006 [IMPL]** Revoke push registration on cryptographic device revocation. **Acceptance:** future new-suite hints exclude the revoked device.
- [ ] **P07-007 [IMPL]** Connect normal logout cleanup to the current device's push registration without globally unregistering other devices. **Acceptance:** cleanup respects the corrected MC-021 semantics.
- [ ] **P07-008 [IMPL]** Add registration/update quotas per account/device. **Acceptance:** token churn cannot create unbounded rows or provider calls.

### P07-B — Opaque provider payload and durable hint delivery

- [ ] **P07-009 [IMPL]** Define a minimal new-suite push hint containing only approved routing/version fields. **Acceptance:** message text, sender/group display name, attachment key, and ciphertext preview are absent.
- [ ] **P07-010 [IMPL]** Update `send-push` to use the generic payload for new-suite messages. **Acceptance:** legacy notification behavior is separated by explicit suite/version rather than guessed from content.
- [ ] **P07-011 [IMPL]** Remove new-suite plaintext/ciphertext preview fields from shared APNs/FCM payload builders. **Acceptance:** provider-bound JSON cannot carry protected preview content, and the `sealed_message`/`mutable-content` rich path built by `send-push` and `_shared/apns.ts` is not reachable for new-suite messages (ADR 0080 §2).
- [ ] **P07-012 [IMPL]** Set iOS new-suite alerts to the approved generic behavior without requiring NSE decryption. **Acceptance:** missing/locked extension state cannot expose or corrupt message content.
- [ ] **P07-013 [IMPL]** Add a durable push-hint outbox keyed by canonical message/event and target device. **Acceptance:** retry does not create duplicate logical hints.
- [ ] **P07-014 [IMPL]** Record provider acceptance/failure separately from message delivery/read state. **Acceptance:** a push acceptance is never displayed as cryptographic delivery confirmation.
- [ ] **P07-015 [IMPL]** Add bounded provider retry/backoff and invalid-token cleanup. **Acceptance:** permanently invalid tokens stop receiving infinite retries.
- [ ] **P07-016 [IMPL]** Redact push function logs to non-sensitive event/status identifiers. **Acceptance:** tokens, credentials, message content, and private routing details are not logged.
- [ ] **P07-017 [IMPL]** Add per-conversation/account hint rate limits appropriate to the product. **Acceptance:** a participant cannot amplify provider traffic without bounds.

### P07-C — Android, iOS, widgets, and extension behavior

- [ ] **P07-018 [IMPL]** Implement Android generic notification rendering for new-suite remote hints. **Acceptance:** force-stopped/background delivery does not require plaintext from the provider.
- [ ] **P07-019 [IMPL]** Route notification taps through authenticated conversation/message navigation. **Acceptance:** a payload cannot open another account's conversation merely by supplying an ID.
- [ ] **P07-020 [IMPL]** Allow local in-app rich presentation only after the main app's authenticated receive commit. **Acceptance:** local UI rendering never advances a second copy of MLS group state.
- [ ] **P07-021 [IMPL]** Make iOS NSE leave MLS alerts generic without reading or decrypting MLS group state. **Acceptance:** no group state, leaf private key, or KeyPackage private key is copied into the extension.
- [ ] **P07-022 [IMPL]** Remove new-suite identity/session fields from `NotificationSnapshotStore` and its producers. **Acceptance:** the extension's shared storage contains no new-protocol secret state, and no account `accessToken` or `secrets` map is shared with the NSE for new-suite rendering (ADR 0080 §2/§3.2).
- [ ] **P07-023 [IMPL]** Preserve legacy NSE behavior only under the explicit legacy suite path until P09 retirement. **Acceptance:** legacy decoding cannot be selected for new-suite ciphertext.
- [ ] **P07-024 [IMPL]** Clear pending notifications on logout/account switch through P01 owner cleanup. **Acceptance:** old-account content cannot remain in the notification panel.
- [ ] **P07-025 [IMPL]** Apply lock-screen/show-preview preference to any locally rendered content. **Acceptance:** disabling previews produces generic wording across supported local surfaces.
- [ ] **P07-026 [IMPL]** Ensure widget snapshots receive content only from the main app's authorized local commit path. **Acceptance:** push/NSE never writes new-suite plaintext or keys into widget storage.
- [ ] **P07-027 [IMPL]** Apply owner erase and preview preference to widget snapshots. **Acceptance:** sign-out removes old-account previews and disabled previews stay generic.
- [ ] **P07-028 [IMPL]** Update notification/widget documentation to describe the intentional new-suite preview limitation. **Acceptance:** existing rich-push checklists are not presented as validation of the new protocol.
- [ ] **P07-029 [IMPL]** Add an explicit future-design note for shared atomic protocol storage or a separate notification envelope. **Acceptance:** neither is silently included in the current release scope, and the note records that a read-only locked shared store inside the NSE's memory/time budget was rejected on scope rather than feasibility, and would still cross the OS-storage boundary (ADR 0080 §4).

### P07-M — Owner-only manual acceptance

- [ ] **P07-030a [OWNER]** Manually register a synthetic Android device with its own push binding. **Acceptance:** the token is associated with the correct account/device/platform.
- [ ] **P07-030b [OWNER]** Manually register a synthetic iOS device with its own push binding. **Acceptance:** the token is associated with the correct account/device/platform.
- [ ] **P07-031 [OWNER]** Manually submit a known synthetic token under another account without source authority. **Acceptance:** registration takeover is rejected.
- [ ] **P07-032 [OWNER]** Manually send a new-suite message to a force-stopped Android receiver. **Acceptance:** a generic notification arrives and opening the app displays the committed message.
- [ ] **P07-033 [OWNER]** Manually send a new-suite message to a background/locked provisioned iPhone. **Acceptance:** the generic alert works without NSE MLS decryption.
- [ ] **P07-034 [OWNER]** Manually capture the provider-bound payload in a controlled test setup. **Acceptance:** no protected text, display name, media key, or session state appears.
- [ ] **P07-035 [OWNER]** Manually inspect iOS shared extension storage after new-suite use. **Acceptance:** no new-suite private identity/session snapshot exists there.
- [ ] **P07-036 [OWNER]** Manually open the app and extension close together around message arrival. **Acceptance:** only the main app commits protocol state and no duplicate/divergent decryption occurs.
- [ ] **P07-037 [OWNER]** Manually disable previews and receive a new-suite message. **Acceptance:** notification and widget surfaces remain generic according to preference.
- [ ] **P07-038 [OWNER]** Manually sign out/switch accounts while notifications and widgets are present. **Acceptance:** old-account content disappears from those surfaces.
- [ ] **P07-039 [OWNER]** Manually revoke a device and send a later message. **Acceptance:** the revoked push binding receives no new-suite hint.
- [ ] **P07-040 [OWNER]** Manually simulate provider failure/invalid token with synthetic registration. **Acceptance:** message delivery state remains separate and retry/cleanup follows policy.
### P07-N — Extension/provider regressions

- [ ] **P07-042 [OWNER]** Manually verify the APNs provider-token JWT regression uses ES256 with raw r||s signature encoding. **Acceptance:** the previously fixed wire format is not reintroduced as DER or a wrong algorithm.
- [ ] **P07-043 [OWNER]** Manually verify the iOS ShareExtension does not receive new-suite private keys or plaintext message state. **Acceptance:** shared extension containers/Keychain groups expose no new-protocol secret material.

- [ ] **P07-045 [OWNER]** Manually inspect OS notification storage/history after new-suite messages with previews enabled in-app. **Acceptance:** no new-suite message text or display name is recoverable from the iOS notification database or Android Notification History, and the check records the OS version used (ADR 0080 §1).
- [ ] **P07-046 [OWNER]** Manually review the legacy-versus-new notification wording on both platforms. **Acceptance:** the UI and docs state that legacy conversations keep ADR 0050 rich previews until retirement while new-suite conversations are generic by design, without presenting this as a defect.

- [ ] **P07-044 [OWNER]** Manually review M07 for MC-015 and MR-01 on each available platform. **Acceptance:** unavailable APNs/FCM/device conditions remain BLOCKED rather than inferred from code.

## P08 — Recovery, secure device linking, and history transfer

**Prerequisites:** M02; M03/P04 history semantics; P00 recovery decision. **Exit:** M08. Identity backup, protocol-session backup, and message-history transfer are separate products with different security consequences.

### P08-A — Versioned identity backup

- [ ] **P08-001 [IMPL]** Draft ADR 0072 separating identity recovery, device approval, history transfer, and legacy decrypt-only keys. **Acceptance:** no flow promises that copying a private identity key is automatically secure multi-device linking.
- [ ] **P08-002 [IMPL]** Generate a high-entropy recovery secret locally using the approved design. **Acceptance:** the secret is shown only to the owner and is never uploaded in plaintext.
- [ ] **P08-003 [IMPL]** Define explicit recovery-secret encoding/checksum and confirmation UX. **Acceptance:** transcription errors are detected without weakening entropy or logging the secret.
- [ ] **P08-004 [IMPL]** If password wrapping is approved, use a password KDF with versioned parameters rather than treating HKDF as a password KDF. **Acceptance:** algorithm, memory/iteration parameters, salt, and limits are authenticated.
- [ ] **P08-005 [IMPL]** Define backup format version, protocol suite, account binding, device/key generation, and creation metadata. **Acceptance:** unsupported versions fail before key installation.
- [ ] **P08-006 [IMPL]** Authenticate the backup header/KDF parameters as associated data. **Acceptance:** parameter downgrade or header substitution causes decryption/validation failure.
- [ ] **P08-007 [IMPL]** Add monotonic backup generation/head metadata to the server contract. **Acceptance:** a newer committed backup cannot be silently replaced by an older generation.
- [ ] **P08-008 [IMPL]** Persist the last seen backup head/generation locally in protected owner-bound storage. **Acceptance:** restore compares the server response with the local checkpoint where available.
- [ ] **P08-009 [IMPL]** Implement backup creation without exporting live MLS group state as a reusable snapshot. **Acceptance:** the backup contains only the approved identity/recovery material and explicit history package references; group membership is re-established by Add/Welcome or external commit.
- [ ] **P08-010 [IMPL]** Make backup upload idempotent by account/generation/digest. **Acceptance:** retry does not fork the authoritative backup head.
- [ ] **P08-011 [IMPL]** Add backup upload/download attempt limits appropriate to the chosen secret/password design. **Acceptance:** server-side abuse is bounded without claiming an offline stolen backup becomes unguessable.
- [ ] **P08-012 [IMPL]** Update backup UI to explain FS/history limits and the consequence of losing the recovery secret. **Acceptance:** the owner is not told that server password reset alone can recover E2EE history.

### P08-B — Validate before activation

- [ ] **P08-013 [IMPL]** Validate outer backup version and KDF parameters before attempting derivation/decryption. **Acceptance:** unknown/downgraded parameters produce a typed refusal.
- [ ] **P08-014 [IMPL]** Validate inner key-bundle version and protocol suite before installation. **Acceptance:** `installKeyBundle` cannot ignore a version it does not support.
- [ ] **P08-015 [IMPL]** Validate backup account binding against the authenticated account and approved recovery context. **Acceptance:** a valid blob for another account cannot activate locally.
- [ ] **P08-016 [IMPL]** Derive/verify the public key from the restored private key or use the selected library's equivalent pair-validation API. **Acceptance:** mismatched public/private pairs are rejected before persistence.
- [ ] **P08-017 [IMPL]** Validate restored key generation against the local/server checkpoint policy. **Acceptance:** an old cryptographically valid backup is flagged as rollback rather than automatically trusted.
- [ ] **P08-018 [IMPL]** Store validated recovery material in a pending protected namespace. **Acceptance:** the current active identity pointer remains unchanged during validation.
- [ ] **P08-019 [IMPL]** Register the recovered/new device identity with proof and the approved recovery authority. **Acceptance:** directory publication targets the exact validated key bundle.
- [ ] **P08-020 [IMPL]** Activate the pending identity only after required local persistence and directory registration succeed. **Acceptance:** a publish failure leaves resumable pending state rather than a half-active identity.
- [ ] **P08-021 [IMPL]** Implement explicit retry/rollback of a pending restore. **Acceptance:** retry resumes the same generation and rollback cannot delete an unrelated active identity.
- [ ] **P08-022 [IMPL]** Update `RestoreKeysUseCase` to report validation, pending-registration, and active states separately. **Acceptance:** nonblank public-key text is no longer the activation criterion.
- [ ] **P08-023 [IMPL]** Keep legacy backup import isolated as legacy-decrypt-only where still supported. **Acceptance:** a legacy account key cannot become a new per-device identity by fallback.
- [ ] **P08-024 [IMPL]** Add restore audit/status metadata without secret material. **Acceptance:** the owner can diagnose a stuck pending restore without exposing keys.

### P08-C — Device approval without private-key copying

- [ ] **P08-025 [IMPL]** Generate a fresh identity on the new device before pairing. **Acceptance:** the QR flow does not begin by requesting the old device's private identity key.
- [ ] **P08-026 [IMPL]** Define a short-lived pairing request bound to account, new device public key, nonce, and protocol version. **Acceptance:** replay/expired requests cannot activate a device.
- [ ] **P08-027 [IMPL]** Require an approved existing device or recovery authority to approve the exact new-device fingerprint. **Acceptance:** Auth login alone is insufficient for cryptographic activation.
- [ ] **P08-028 [IMPL]** Authenticate/encrypt the pairing transcript against the displayed/compared device identities. **Acceptance:** a relay cannot substitute a different new-device key without detection under the documented ceremony.
- [ ] **P08-029 [IMPL]** Return an approval attestation/certificate rather than an account private key. **Acceptance:** relay payload inspection shows no private identity bytes.
- [ ] **P08-030 [IMPL]** Activate the new device directory entry only after valid approval and local proof commitment. **Acceptance:** an interrupted pairing leaves a pending/revocable device, not a silently trusted one.
- [ ] **P08-031 [IMPL]** Expire/cancel abandoned pairing requests and release their relay material. **Acceptance:** stale QR requests cannot be reused indefinitely.
- [ ] **P08-032 [IMPL]** Add pairing request/approval quotas. **Acceptance:** repeated QR generation cannot exhaust relay/storage resources.
- [ ] **P08-033 [IMPL]** Show the approving device and new-device fingerprint in the confirmation UI. **Acceptance:** the owner approves an identified device rather than a generic login prompt.
- [ ] **P08-034 [IMPL]** Notify existing devices of a newly approved device through key-history/device-list refresh. **Acceptance:** the owner can recognize and revoke an unexpected approval.

### P08-D — History transfer and all-device loss

- [ ] **P08-035 [OWNER][DECISION]** Choose whether history transfer is manual local export/import, approved-device encrypted transfer, or unavailable in the first release. **Acceptance:** the choice states trust, connectivity, and FS implications and stays within the ADR 0079 boundary — an unencrypted local export is not an available option.
- [ ] **P08-036 [IMPL]** Define a versioned history package bound to source/destination devices and included message/group generations. **Acceptance:** history access is explicit and cannot activate a different identity.
- [ ] **P08-037 [IMPL]** Encrypt history transfer for the approved destination device without sending plaintext to Supabase. **Acceptance:** relay/storage sees ciphertext only.
- [ ] **P08-038 [IMPL]** Validate history package integrity, account, destination, and completeness before import. **Acceptance:** truncated/tampered/wrong-device packages are rejected.
- [ ] **P08-039 [IMPL]** Import transferred messages as history records rather than live MLS group state. **Acceptance:** the new device joins as a new leaf and never reuses a copied group snapshot.
- [ ] **P08-040 [IMPL]** Define group pin/history bootstrap from the authenticated transferred package or eligible server deliveries. **Acceptance:** missing historical sender pins are not replaced by blind trust in the current roster.
- [ ] **P08-041 [IMPL]** Make history import resumable and idempotent by package/message identity. **Acceptance:** interruption does not duplicate history or partially overwrite identity state.
- [ ] **P08-042 [IMPL]** Delete temporary transfer ciphertext/plaintext according to the approved retention policy. **Acceptance:** completed/failed transfers do not leave unbounded sensitive packages.
- [ ] **P08-043 [IMPL]** Implement all-device-loss UX that distinguishes recoverable identity from unavailable history. **Acceptance:** no recovery secret/history package means no promise of message recovery.
- [ ] **P08-044 [IMPL]** Document that historical backup/transfer can preserve plaintext access beyond normal MLS epoch FS expectations. **Acceptance:** security labels and user consent match the actual data retained.

### P08-M — Owner-only manual acceptance

- [ ] **P08-045 [OWNER]** Manually create a synthetic identity backup and inspect upload/storage metadata. **Acceptance:** recovery secret/private plaintext is absent and version/generation metadata is present.
- [ ] **P08-046 [OWNER]** Manually restore the synthetic backup to a new device through the complete approval/registration flow. **Acceptance:** the device becomes active only after all required steps succeed.
- [ ] **P08-047 [OWNER]** Manually corrupt backup ciphertext/header/KDF parameters. **Acceptance:** restore refuses before changing the active identity.
- [ ] **P08-048 [OWNER]** Manually supply a mismatched public/private key bundle in a controlled fixture. **Acceptance:** pair validation rejects it before persistence/activation.
- [ ] **P08-049 [OWNER]** Manually replay an older valid backup generation. **Acceptance:** rollback is detected or requires the explicit documented recovery override; it is not silent.
- [ ] **P08-050 [OWNER]** Manually interrupt restore after local pending write but before directory publication. **Acceptance:** the old active identity remains unchanged and retry completes the same pending generation.
- [ ] **P08-051 [OWNER]** Manually pair a new synthetic device by QR and inspect the relay payload. **Acceptance:** no private identity key is transferred and the approved fingerprint matches the new device.
- [ ] **P08-052 [OWNER]** Manually replay/expire a pairing request. **Acceptance:** reuse is rejected and no extra active device appears.
- [ ] **P08-053 [OWNER]** Manually approve a new device, then revoke it from an existing device. **Acceptance:** device list/history reflect the change and future fan-out excludes it.
- [ ] **P08-054 [OWNER]** Manually transfer a synthetic history package if included in scope. **Acceptance:** the destination reads the approved history without importing live MLS group state and joins as a new leaf.
- [ ] **P08-055 [OWNER]** Manually interrupt and retry history import. **Acceptance:** no duplicate messages or partial identity activation appears.
- [ ] **P08-056 [OWNER]** Manually simulate all-device loss with and without the recovery secret/history package. **Acceptance:** UI accurately distinguishes identity recovery from unrecoverable history.
### P08-N — Recovery parameter completeness

- [ ] **P08-058 [OWNER][DECISION]** Approve the remaining backup KDF/encoding parameters. **Acceptance:** the decision records exact parameters and offline-guessing limits without treating HKDF as a password KDF. The secret format/entropy is already fixed by ADR 0079 §3.2 (256-bit, 64 hex characters); password KDF parameters apply only if P08-066 enables that route.
- [ ] **P08-059 [IMPL]** Record the approved recovery/KDF parameters in ADR 0072 and backup version metadata. **Acceptance:** parameters are authenticated and unsupported/downgraded values are refused.
- [ ] **P08-060 [OWNER]** Manually verify wrong recovery-secret/password attempts are bounded and do not create a useful validation oracle. **Acceptance:** failures are generic where required and no secret material is logged.

### P08-O — Recovery default implementation (ADR 0079)

- [ ] **P08-062 [IMPL]** Derive the recovery-authority and history-backup-wrap keys from the Recovery Secret under the distinct ADR 0079 §3.2 `info` labels. **Acceptance:** the two derivations are domain-separated, versioned, and neither key is used for the other purpose.
- [ ] **P08-063 [IMPL]** Require authenticated account access in addition to the recovery-authority key before activating a new leaf. **Acceptance:** a stolen Recovery Secret alone cannot register or activate a device.
- [ ] **P08-064 [IMPL]** Make history backup opt-in with no unencrypted or convenience fallback path. **Acceptance:** disabling backup leaves no server-side backup, and no code path writes a plaintext export to cloud storage (ADR 0079 §3.3).
- [ ] **P08-065 [IMPL]** Restrict history-package creation to a leaf that holds the decrypted content and record the generations it covers. **Acceptance:** a recently added leaf cannot emit a package implying completeness, and import surfaces gaps (ADR 0079 §5).
- [ ] **P08-066 [OWNER][DECISION]** Decide whether a password-wrapped recovery route is added later. **Acceptance:** the decision states the real offline-guessing bound, does not describe Supabase Vault or a software counter as an HSM equivalent, and does not reuse the legacy `key_backups` path implicitly (ADR 0079 §4).
- [ ] **P08-067 [OWNER][DECISION]** Decide whether a passkey/WebAuthn-PRF recovery route is added later. **Acceptance:** the decision addresses credential deletion causing permanent loss, platform support against `minSdk 24`, and multi-wrap envelope encryption so no single authenticator is a point of total loss (ADR 0079 §6).
- [ ] **P08-068 [OWNER]** Manually verify that with history backup disabled no backup row/object is created and no plaintext export path is reachable. **Acceptance:** server inspection shows no backup and the UI offers no unencrypted alternative.
- [ ] **P08-069 [OWNER]** Manually rotate the Recovery Secret from an authorized device without entering the old secret, then attempt the same from a device that has lost access. **Acceptance:** rotation succeeds only where key material is already held locally, re-wraps the current head, and is refused after access loss.

- [ ] **P08-061 [OWNER]** Manually review M08 for MC-005/MC-011/MC-012/MC-018/MC-023. **Acceptance:** backup, linking, and history-transfer limits are recorded separately.

## P09 — Compatibility, privacy review, and manual release candidate

**Prerequisites:** applicable M03–M08 gates; unresolved platform scope explicitly blocked. **Exit:** M09. No CI/CD, automated coverage, fuzz, or agent-run test result is required or substituted for owner evidence.

### P09-A — Capability negotiation and expand/contract cutover

- [ ] **P09-001 [IMPL]** Draft ADR 0073 for client/server capability negotiation and conversation-level cutover. **Acceptance:** rollback never rewrites new history into legacy/plaintext.
- [ ] **P09-002 [IMPL]** Add explicit client protocol-capability reporting. **Acceptance:** the server can distinguish legacy-only, new DM, new group, and recovery support.
- [ ] **P09-003 [IMPL]** Add conversation suite/epoch state without changing legacy history rows. **Acceptance:** old clients continue reading legacy data during expansion.
- [ ] **P09-004 [IMPL]** Implement cutover eligibility checks over all active eligible devices. **Acceptance:** one unsupported active device blocks or defers cutover under the approved policy.
- [ ] **P09-005 [IMPL]** Require completed initial session/distribution setup before the first new-suite write. **Acceptance:** the suite flag cannot advance while recipients are unready.
- [ ] **P09-006 [IMPL]** Add a visible upgrade/capability-blocked state for old clients. **Acceptance:** failure does not trigger silent plaintext or legacy downgrade.
- [ ] **P09-007 [IMPL]** Apply the P00 desktop decision to capability checks and UI. **Acceptance:** desktop cannot become an unreviewed writer through a shared code path.
- [ ] **P09-008 [IMPL]** Add an owner-controlled new-write cohort/feature setting without a deployment pipeline. **Acceptance:** enabling writes is an explicit configuration decision with recorded scope.
- [ ] **P09-009 [IMPL]** Add a kill switch that stops new-suite writes without deleting history. **Acceptance:** activation preserves read access and does not downgrade already-cut-over conversations.
- [ ] **P09-010 [IMPL]** Define legacy-write retirement conditions and grace behavior. **Acceptance:** offline old devices do not cause an automatic weak-protocol fallback.
- [ ] **P09-011 [IMPL]** Preserve legacy decrypt-only keys separately from active identity backup. **Acceptance:** retiring legacy writes does not unexpectedly erase readable history.
- [ ] **P09-012 [IMPL]** Document the exact migration deployment order for database, Edge Functions, and clients. **Acceptance:** each step has an owner manual verification point and no git-push-equals-deploy assumption.
- [ ] **P09-013 [IMPL]** Document rollback limits for each expanded schema/function change. **Acceptance:** no procedure drops the migration ledger or conversation history to simulate rollback.

### P09-B — Privacy, logging, and product claims

- [ ] **P09-014 [IMPL]** Create a field-level metadata inventory for Auth, directory, messages, groups, actions, Storage, Realtime, and push. **Acceptance:** each field is classified as required routing, optional product metadata, encrypted content, or secret.
- [ ] **P09-015 [IMPL]** Review application/Edge Function logs for plaintext, keys, tokens, and unnecessary identifiers. **Acceptance:** identified leaks have atomic fix tasks before M09 approval.
- [ ] **P09-016 [IMPL]** Redact any newly identified sensitive log field from client code. **Acceptance:** the specific field no longer reaches logs under the reviewed path.
- [ ] **P09-017 [IMPL]** Redact any newly identified sensitive log field from Edge Function code. **Acceptance:** provider/function logs retain only approved diagnostics.
- [ ] **P09-018 [IMPL]** Align security labels with actual verification state. **Acceptance:** unverified TOFU, verified identity, legacy E2EE, and new-suite E2EE are not visually conflated.
- [ ] **P09-019 [IMPL]** Align deletion/expiration copy with recipient-copy limits. **Acceptance:** no screen promises forensic erasure from other devices.
- [ ] **P09-020 [IMPL]** Align recovery copy with identity-versus-history behavior. **Acceptance:** password reset and recovery secret are not described as interchangeable, a recovery secret is not presented as a backup, and no claim asserts WhatsApp parity, an HSM, an attempt limit, or operator recovery (ADR 0079 §6).
- [ ] **P09-021 [IMPL]** Align notification copy with the generic-push decision. **Acceptance:** users understand why background previews may be generic.
- [x] **P09-022 [IMPL]** Update README security claims to the exact validated scope. **Acceptance:** planned features and unverified platform behavior are labeled as such, and the specific wording defects listed in `product-claims-policy.md` §6 are corrected — the Android rich-preview bullet is scoped to legacy, and "never logged" is not asserted before the log review is performed, and the §6a "not independently audited" disclosure is present. **Result:** the Android rich-preview bullet is scoped to **legacy** conversations and points at ADR 0080 for the new suite, including the OS-retention exposure; the unqualified "is never logged" assertion is replaced with an explicit statement that the log review has not been performed. A new **Security status** section carries the §6a "not independently audited" disclosure, the §4 residual-metadata disclosure, labels the MLS migration as planned and not implemented, and links both open Storage incidents. All 32 relative links verified to resolve. Documentation only — no build or device validation; owner wording review remains P09-047.
- [ ] **P09-023 [IMPL]** Update ADR statuses/relationships from owner decisions and evidence. **Acceptance:** historical ADRs remain traceable and new claims do not exceed M-gate results.
- [ ] **P09-024 [IMPL]** Update Supabase README with final grants/RLS/function lifecycle and residual metadata. **Acceptance:** backend operators can see the zero-knowledge content boundary and its limits.
- [ ] **P09-025 [IMPL]** Prepare a dependency/license notice for the actual distributed artifacts. **Acceptance:** only selected versions are listed and unresolved license restrictions remain release blockers.
- [ ] **P09-026 [OWNER][DECISION]** Approve retention periods for messages, tombstones, key history, push hints, exports, and orphan candidates. **Acceptance:** each period has an owner/product/privacy rationale rather than an undocumented code default.
- [ ] **P09-027 [IMPL]** Apply the approved retention periods to the documented backend/client policy. **Acceptance:** configuration and user-facing explanations agree.
- [ ] **P09-028 [IMPL]** Prepare store privacy disclosures from the metadata inventory. **Acceptance:** disclosures match actual SDK/backend collection, do not claim E2EE eliminates metadata, and use only claim wording permitted by `product-claims-policy.md` §3 with the §4 disclosure attached.
- [ ] **P09-029 [IMPL]** Create an owner-run release checklist derived from the applicable M-gates. **Acceptance:** every check has a platform/environment and no automated pipeline prerequisite.
- [ ] **P09-030 [IMPL]** Create a security incident/rollback note for key compromise, bad migration, Storage deletion failure, and push leakage. **Acceptance:** actions preserve evidence and do not promise impossible remote-copy erasure.

### P09-C — Owner manual regression and release-candidate review

The owner chooses realistic device/OS coverage. Each selected matrix row must be recorded; unselected support claims must be narrowed. Manual checks below are not automated test cases.

- [ ] **P09-031 [OWNER]** Manually define the release device matrix with account/device aliases and OS versions. **Acceptance:** Android, iOS, and desktop scope are explicit; unavailable combinations are BLOCKED or removed from claims.
- [ ] **P09-032 [OWNER]** Manually build the exact release candidate for Android. **Acceptance:** commit, version, signing configuration, and result are recorded.
- [ ] **P09-033 [OWNER]** Manually build the exact release candidate for iOS. **Acceptance:** provisioning, extensions, commit, version, and result are recorded.
- [ ] **P09-034 [OWNER]** Manually build/check desktop according to the approved scope. **Acceptance:** the result supports only the declared writer/read-only/excluded role.
- [ ] **P09-035a [OWNER]** Manually upgrade a seeded legacy Android installation to the candidate. **Acceptance:** history, drafts, outbox, and owner isolation survive without destructive downgrade.
- [ ] **P09-035b [OWNER]** Manually upgrade a seeded legacy iOS installation to the candidate. **Acceptance:** history, drafts, outbox, and owner isolation survive without destructive downgrade.
- [ ] **P09-035c [OWNER]** Manually upgrade/check a seeded legacy desktop installation if desktop is in the approved scope. **Acceptance:** the declared writer/read-only/excluded role survives without destructive downgrade.
- [ ] **P09-036 [OWNER]** Manually perform fresh signup/login and first device activation. **Acceptance:** Auth success and cryptographic activation are separately visible and correct.
- [ ] **P09-037a [OWNER]** Manually verify a new-suite DM peer identity on the candidate. **Acceptance:** the exact fingerprint becomes verified and TOFU is not relabeled.
- [ ] **P09-037b [OWNER]** Manually send and receive one new-suite DM text on the candidate. **Acceptance:** the intended device opens the exact text and no weak fallback occurs.
- [ ] **P09-037c [OWNER]** Manually receive a new-suite DM while offline and reconnect. **Acceptance:** the message commits once after reconnect without duplicate or state divergence.
- [ ] **P09-037d [OWNER]** Manually edit a new-suite DM on the candidate. **Acceptance:** the revision is audience-bound and server plaintext is absent.
- [ ] **P09-037e [OWNER]** Manually delete a new-suite DM on the candidate. **Acceptance:** the tombstone/hide behavior matches policy without claiming recipient-copy erasure.
- [ ] **P09-037f [OWNER]** Manually send a new-suite DM attachment on the candidate. **Acceptance:** registry/reference/key audience checks pass and the file opens only for authorized devices.
- [ ] **P09-038a [OWNER]** Manually create a new-suite synthetic group on the candidate. **Acceptance:** eligible devices receive the initial distribution.
- [ ] **P09-038b [OWNER]** Manually add a member/device to the candidate group. **Acceptance:** the signed epoch transition and distribution match the new roster.
- [ ] **P09-038c [OWNER]** Manually send a new-suite group message on the candidate. **Acceptance:** eligible devices open it once and removed devices do not.
- [ ] **P09-038d [OWNER]** Manually remove a member from the candidate group. **Acceptance:** future distributions exclude the removed identity.
- [ ] **P09-038e [OWNER]** Manually revoke a group member device on the candidate. **Acceptance:** only that device loses future group keys.
- [ ] **P09-038f [OWNER]** Manually reconnect an offline group device within the supported catch-up window. **Acceptance:** authorized history catches up without trusting a roster gap.
- [ ] **P09-039a [OWNER]** Manually check Android new-suite push on the candidate. **Acceptance:** the generic hint arrives and no protected payload content leaks.
- [ ] **P09-039b [OWNER]** Manually check iOS new-suite push on the candidate. **Acceptance:** the generic alert works without NSE MLS decryption.
- [ ] **P09-039c [OWNER]** Manually check Android widget preview/erase behavior on the candidate. **Acceptance:** disabled previews and account switch do not expose old content.
- [ ] **P09-039d [OWNER]** Manually check iOS widget preview/erase behavior on the candidate. **Acceptance:** disabled previews and account switch do not expose old content.
- [ ] **P09-039e [OWNER]** Manually check Android lock-screen/notification preview policy on the candidate. **Acceptance:** the selected show-preview preference is honored.
- [ ] **P09-039f [OWNER]** Manually check iOS lock-screen/notification preview policy on the candidate. **Acceptance:** the selected show-preview preference is honored.
- [ ] **P09-039g [OWNER]** Manually check Android account switch cleanup on the candidate. **Acceptance:** messages, drafts, notifications, widgets, and caches do not cross owners.
- [ ] **P09-039h [OWNER]** Manually check iOS account switch cleanup on the candidate. **Acceptance:** messages, drafts, notifications, widgets, and caches do not cross owners.
- [ ] **P09-040a [OWNER]** Manually create a synthetic identity backup on the candidate. **Acceptance:** version/generation metadata exists and no recovery secret/private plaintext is uploaded.
- [ ] **P09-040b [OWNER]** Manually restore the synthetic backup to a new device on the candidate. **Acceptance:** activation completes only after validation and directory registration.
- [ ] **P09-040c [OWNER]** Manually replay an older valid backup generation on the candidate. **Acceptance:** rollback is detected or requires the explicit documented override.
- [ ] **P09-040d [OWNER]** Manually pair a new synthetic device by QR on the candidate. **Acceptance:** no private identity key is transferred and the approved fingerprint matches.
- [ ] **P09-040e [OWNER]** Manually transfer a synthetic history package if included in scope. **Acceptance:** history imports without live MLS group-state copying or duplicate messages.
- [ ] **P09-041a [OWNER]** Manually run Storage retention dry-run with active protected references on the candidate. **Acceptance:** active message media and group photos are not candidates.
- [ ] **P09-041b [OWNER]** Manually force a partial Storage deletion failure with synthetic objects on the candidate. **Acceptance:** failed objects remain visible/queued and are not falsely reported deleted.
- [ ] **P09-041c [OWNER]** Manually delete a synthetic account with owned/shared-reference objects on the candidate. **Acceptance:** lifecycle matches policy without direct Storage SQL.
- [ ] **P09-041d [OWNER]** Manually create/export/delete a synthetic DSAR package on the candidate. **Acceptance:** temporary physical objects are cleaned through the Storage API.
- [ ] **P09-042 [OWNER]** Manually inspect server rows/function payloads for protected content and key leakage. **Acceptance:** only approved ciphertext/public metadata is present.
- [ ] **P09-043 [OWNER]** Manually inspect client/Edge/provider logs during the release scenarios. **Acceptance:** no plaintext, private/session key, recovery secret, or credential appears.
- [ ] **P09-044 [OWNER]** Manually exercise the new-write kill switch in a test environment. **Acceptance:** new writes stop, history remains readable, and no downgrade occurs.
- [ ] **P09-045 [OWNER]** Manually rehearse the documented backend/client rollback order with synthetic data. **Acceptance:** expanded data remains intact and unsupported clients fail visibly.
- [ ] **P09-046 [OWNER]** Manually review dependency versions/licenses against the actual candidate artifacts. **Acceptance:** every distributed cryptographic component is approved and no unresolved restriction remains.
- [ ] **P09-047 [OWNER]** Manually review security UI, privacy disclosures, retention, recovery, and deletion wording. **Acceptance:** claims do not exceed the recorded evidence, residual metadata is disclosed, every published claim maps to a `product-claims-policy.md` §3 row whose gate has actually passed, and the "not independently audited" disclosure required by §6a appears on each security-describing surface rather than only in a policy page.
- [ ] **P09-048 [OWNER]** If P00 required external review, manually obtain and review the external report and remediation evidence. **Acceptance:** critical/high findings are closed or release claims/scope are narrowed; this is not labeled a CI test.
- [ ] **P09-049 [OWNER]** Manually reconcile every MC finding to a closed, blocked, or explicitly out-of-scope subject. **Acceptance:** MC-009 is recorded as removed delivery scope, not working CI; ambiguous old subjects are resolved honestly.
### P09-D — Release documentation, supply chain, and manual non-functional checks

- [ ] **P09-051 [IMPL]** Create `SECURITY.md` with supported versions and private vulnerability-reporting instructions. **Acceptance:** reporters have a non-public path and no exploit details are requested in public issues.
- [ ] **P09-052 [IMPL]** Create/update `CHANGELOG.md` for the candidate release. **Acceptance:** security-relevant changes and known limitations are recorded without secret details.
- [ ] **P09-053 [IMPL]** Update affected module READMEs for the new crypto/data/database/network boundaries. **Acceptance:** developers can locate the protocol adapter, vault, registry, and manual acceptance references.
- [ ] **P09-054 [IMPL]** Prepare a manual SBOM/dependency notice for the exact distributed artifacts. **Acceptance:** cryptographic components, versions, licenses, and unresolved restrictions are listed without requiring a CI pipeline.
- [ ] **P09-055 [OWNER]** Manually verify that no CI/CD workflow, hosted runner, or automated deployment pipeline was added. **Acceptance:** the release diff/config inspection matches the owner decision.
- [ ] **P09-056 [OWNER]** Manually inspect built artifacts/configuration for service-role keys, private keys, or deployment credentials. **Acceptance:** no secret exposure is found or each finding blocks release.
- [ ] **P09-057 [OWNER]** Manually record a cold-start/local-unlock performance baseline on the declared devices. **Acceptance:** vault/schema changes do not introduce an unbounded startup or unlock path.
- [ ] **P09-058 [OWNER]** Manually check DM send/decrypt latency under weak-network and reconnect conditions. **Acceptance:** retry/confirmation remains correct and latency observations are recorded without an automated benchmark gate.
- [ ] **P09-059 [OWNER]** Manually check maximum approved group-size distribution memory/time on available devices/accounts. **Acceptance:** partial failures and device limits are recorded; untested devices are not claimed passed.
- [ ] **P09-060 [OWNER]** Manually check media upload/download memory and scratch cleanup with synthetic large files. **Acceptance:** incomplete plaintext is not presented as complete and temporary files follow policy.
- [ ] **P09-061 [OWNER]** Manually check background/battery/push behavior on the declared mobile devices. **Acceptance:** generic push and local commit paths do not require a permanent wake lock or copied MLS group state.
- [ ] **P09-062 [OWNER]** Manually check accessibility of verification, key-change, recovery, and device-revocation screens. **Acceptance:** security-critical actions are perceivable and operable with the platform accessibility tools the owner uses.
- [ ] **P09-063 [OWNER]** Manually verify the hidden-marker TTL fix is not reintroduced by retention changes. **Acceptance:** personal hide markers do not expire merely because an old TTL bug existed.
- [ ] **P09-064 [OWNER]** Manually verify the message security write guard still rejects forbidden plaintext/security-field mutations. **Acceptance:** a protected conversation cannot be downgraded through a direct write path.
- [ ] **P09-065 [OWNER]** Manually verify group E2EE capability/default-off behavior during expansion. **Acceptance:** unsupported clients cannot enable or write a new group suite by accident.
- [ ] **P09-066 [OWNER]** Manually verify the text message kind in a protected conversation. **Acceptance:** payload/action/search behavior matches the kind matrix.
- [ ] **P09-067 [OWNER]** Manually verify photo/album message kinds in a protected conversation. **Acceptance:** each object has a reference, authenticated manifest, and correct audience.
- [ ] **P09-068 [OWNER]** Manually verify the video message kind in a protected conversation. **Acceptance:** transcoding/scratch/cache rules do not leave unreviewed plaintext derivatives.
- [ ] **P09-069 [OWNER]** Manually verify the voice message kind in a protected conversation. **Acceptance:** recording scratch and uploaded ciphertext follow the approved lifecycle.
- [ ] **P09-070 [OWNER]** Manually verify the document message kind in a protected conversation. **Acceptance:** download/open-with behavior does not expose the content key or bypass registry references.
- [ ] **P09-071 [OWNER]** Manually verify the location message kind under the approved map privacy policy. **Acceptance:** message content is protected and external tile/geocode leakage matches consent.
- [ ] **P09-072 [OWNER]** Manually verify the poll message kind in a protected conversation. **Acceptance:** ballot/close authority and audience binding match the event contract.
- [ ] **P09-073 [OWNER]** Manually verify the sticker message kind and sticker-pack reference in a protected conversation. **Acceptance:** sticker content/backup lifecycle does not bypass encryption or retention references.
- [ ] **P09-074 [OWNER]** Manually exercise approved rate limits for directory, KeyPackage, commit/proposal, message, action, push, backup, and pairing paths with synthetic requests. **Acceptance:** server-side bounds hold and failures do not create unbounded rows or provider calls.
- [ ] **P09-075 [OWNER]** Manually review the final evidence index for platform/environment gaps. **Acceptance:** every claimed property maps to an executed manual procedure or is explicitly excluded/blocked.

- [ ] **P09-077 [IMPL]** Maintain the mapping from each published security claim to its recorded evidence identifier. **Acceptance:** every claim in README/store/onboarding/security UI resolves to a `product-claims-policy.md` §3 row and a passed gate, and an unsupported claim is removed rather than reworded more vaguely.
- [ ] **P09-078 [OWNER][DECISION]** Decide which consumer-protection and privacy regimes apply to the markets where the app is offered, and whether legal review of security wording is required. **Acceptance:** the owner records the applicable regimes (for example KVKK/GDPR/FTC depending on distribution) and who reviews claims; the engineering policy is not treated as legal advice.

- [x] **P09-079 [IMPL]** Correct the account-deletion erasure wording that INC-002 falsified, in user-facing strings and repository interfaces. **Acceptance:** no surface states that uploaded files are permanently deleted while `delete_account` only removes catalog rows; the constraint is documented at the edit site so it is not silently reverted; the historical ADR is annotated rather than rewritten. **Result:** `profile_delete_account_confirm_body` and `profile_delete_account_row_subtitle` no longer claim permanent deletion of photos/voice notes/stickers and now disclose that uploaded files may remain in server storage; `ProfileRepository.deleteAccount` and `UserRemoteDataSource.deleteAccount` KDoc scoped to relational data; ADR 0036 carries a correction notice invalidating its "Full compliance … and Storage objects" premise. XML verified well-formed. **Not built or device-verified** — owner review remains P09-047.

- [x] **P09-080 [IMPL]** Make the product-claims policy executable so the P09-022/P09-079 wording corrections cannot silently regress. **Acceptance:** every prohibited-claim family in `product-claims-policy.md` §5 has a check across all `strings.xml` locales and the README; the §6a not-audited disclosure is required on the README security surface; XML comments and mandated *negated* disclosures are not reported as violations; account-only deletion wording is distinguished from file erasure; and the tool states that it is a phrasing lint rather than a review of claim accuracy. **Result:** `tools/verify-product-claims.py` + `tools/test_verify_product_claims.py` (21 new tests; **51 across `tools/`**, all passing). 15 rules over 12 string files plus README; repository passes. Two false-negative/false-positive classes were found by deliberate probe rather than inspection and are now regression-tested: (a) an **English-only rule set let a Turkish overclaim pass in the same file as a failing English one** — `values-tr` ships and the owner is Turkish-speaking, so `*-tr` rules were added; (b) Turkish copular negation **follows** the phrase ("kuantum güvenli **değildir**") while the English cue precedes it, so a trailing-negation check was added alongside explicit handling of morphological negation ("denetlenmemiştir"). Verified end-to-end: a Turkish-only violation exits 1 while the guard-rail comment and the required disclosure stay clean. Comment exclusion matters concretely — the P09-079 comment in `feature/profile/.../strings.xml` literally contains *"permanently deleted"*, which a naive scan would report as the violation it exists to prevent.

- [ ] **P09-076 [OWNER]** Manually review M09 and sign the release-candidate evidence index. **Acceptance:** all applicable gates pass and unsupported platforms/properties remain excluded from claims.

## P10 — Owner-controlled release and post-release observation

**Prerequisites:** M09. **Exit:** M10. Release remains a manual owner action; no continuous deployment or hosted test pipeline is introduced.

- [ ] **P10-001 [OWNER][DECISION]** Choose the initial manual release cohort and duration. **Acceptance:** cohort, rollback trigger, and evidence owner are recorded.
- [ ] **P10-002 [OWNER]** Manually deploy the exact approved backend expansion/function changes in the documented order. **Acceptance:** live versions/hashes match the release-candidate evidence.
- [ ] **P10-003a [OWNER]** Manually verify the deployed device directory with synthetic accounts before enabling client writes. **Acceptance:** registration/proof/revocation behavior matches the approved environment.
- [ ] **P10-003b [OWNER]** Manually verify the deployed message-commit path with synthetic accounts before enabling client writes. **Acceptance:** membership/suite/idempotency behavior matches the approved environment.
- [ ] **P10-003c [OWNER]** Manually verify the deployed Storage lifecycle with synthetic objects before enabling client writes. **Acceptance:** active references and physical-delete confirmation behavior match the approved environment.
- [ ] **P10-003d [OWNER]** Manually verify the deployed push path with synthetic registrations before enabling client writes. **Acceptance:** token binding and generic payload behavior match the approved environment.
- [ ] **P10-004 [OWNER]** Manually distribute the signed Android candidate to the chosen cohort. **Acceptance:** recipients/build identifiers are recorded without a new CI/CD system.
- [ ] **P10-005 [OWNER]** Manually distribute the signed iOS candidate to the chosen cohort. **Acceptance:** provisioning/APNs environment and build identifiers are recorded.
- [ ] **P10-006 [OWNER]** Manually release desktop only if its approved scope passed M09. **Acceptance:** unsupported new-write capability remains disabled/excluded.
- [ ] **P10-007 [OWNER]** Manually enable new-suite writes for the initial cohort. **Acceptance:** the configuration change and observed first transactions are recorded.
- [ ] **P10-008a [OWNER]** Manually observe decrypt failures and send uncertainty during the cohort window. **Acceptance:** anomalies are recorded as tasks/incidents rather than hidden by aggregate success.
- [ ] **P10-008b [OWNER]** Manually observe key-change blocks during the cohort window. **Acceptance:** unexplained identity changes are reviewed and not silently trusted.
- [ ] **P10-008c [OWNER]** Manually observe partial fan-out results during the cohort window. **Acceptance:** partial device delivery is not reported as full delivery.
- [ ] **P10-009a [OWNER]** Manually observe push registration/delivery during the cohort window. **Acceptance:** token binding and delivery anomalies are recorded.
- [ ] **P10-009b [OWNER]** Manually observe provider payload behavior during the cohort window. **Acceptance:** no protected content leak is observed.
- [ ] **P10-010a [OWNER]** Manually observe Storage registry/cleanup failures during the cohort window. **Acceptance:** failed physical deletions remain visible and retryable.
- [ ] **P10-010b [OWNER]** Manually observe active-reference preservation during the cohort window. **Acceptance:** no active protected object is unexpectedly deleted.
- [ ] **P10-011a [OWNER]** Manually review recovery pending-state failures from synthetic or consented cohort reports. **Acceptance:** no half-active identity is observed.
- [ ] **P10-011b [OWNER]** Manually review pairing failures from synthetic or consented cohort reports. **Acceptance:** no private-key-copy regression is observed.
- [ ] **P10-012 [OWNER][DECISION]** Decide whether to expand, hold, or stop the rollout based on recorded evidence. **Acceptance:** the decision names the cohort window and unresolved issues.
- [ ] **P10-013 [OWNER]** If expansion is approved, manually increase the cohort in one recorded step. **Acceptance:** the new scope and observation window are explicit.
- [ ] **P10-014 [OWNER]** If a stop condition occurs, manually activate the new-write kill switch. **Acceptance:** history remains readable and no weak-protocol downgrade is triggered.
- [ ] **P10-015 [OWNER]** Manually communicate any security/compatibility limitation to affected users without exposing private data. **Acceptance:** the message matches actual impact and does not overclaim erasure or recovery.
- [ ] **P10-016 [OWNER][DECISION]** Decide general availability only after the chosen manual observation windows pass. **Acceptance:** the owner signs the release record; checkbox percentage alone is insufficient.
- [ ] **P10-017 [OWNER]** Manually enable the approved general cohort. **Acceptance:** configuration and live client capability distribution are recorded.
- [ ] **P10-018a [OWNER]** Manually verify a final production synthetic DM path. **Acceptance:** the exact production build/environment is recorded and the message commits once.
- [ ] **P10-018b [OWNER]** Manually verify a final production synthetic group path. **Acceptance:** eligible devices receive the message and removed/revoked devices do not.
- [ ] **P10-018c [OWNER]** Manually verify a final production synthetic media path. **Acceptance:** registry/reference/download/cleanup behavior matches policy.
- [ ] **P10-018d [OWNER]** Manually verify a final production synthetic recovery/pairing path. **Acceptance:** pending/active identity states and no-private-key-copy behavior match policy.
- [ ] **P10-018e [OWNER]** Manually verify a final production synthetic push path. **Acceptance:** the generic hint arrives without protected payload content.
- [ ] **P10-019 [OWNER][DECISION]** Decide when legacy writes may be retired under the grace policy. **Acceptance:** active unsupported devices and history access are considered explicitly.
- [ ] **P10-020 [OWNER]** If approved, manually disable legacy writes while preserving legacy read access. **Acceptance:** old clients receive the documented upgrade/read-only behavior.
- [ ] **P10-021 [OWNER]** Manually review post-release findings and add atomic fix tasks for any regression. **Acceptance:** new issues receive new IDs and failed checks are reopened rather than erased.
- [ ] **P10-022 [OWNER]** Manually close M10 with the release evidence index and remaining-risk statement. **Acceptance:** the product claims only the properties/platforms actually validated.

## P11 — Deferred advanced assurance and richer notification options

**Prerequisites:** a stable MLS release and a new owner decision. These tasks are explicitly deferred; leaving them unchecked does not block M10 unless the owner changes scope. They are excluded from the progress denominator only when marked `N/A: deferred advanced assurance; approved by owner` under the rules above. MLS itself is the selected baseline (P00-010) and is no longer deferred here.

- [ ] **P11-001 [OWNER][DECISION]** Reassess group ceiling, metadata goals, transparency independence, and maintenance cost after the MLS release. **Acceptance:** a measurable trigger justifies further protocol work rather than protocol churn.
- [ ] **P11-002 [IMPL]** If triggered, reassess OpenMLS version/features and alternative MLS implementations in a new ADR. **Acceptance:** RFC 9420/9750 Authentication Service and Delivery Service responsibilities remain separated and any replacement is justified by evidence.
- [ ] **P11-003 [OWNER][DECISION]** Decide whether to adopt standardized post-quantum MLS ciphersuites once they leave draft status. **Acceptance:** unsupported/draft features and unaudited components are explicit blockers, and no PQ claim precedes validation.
- [ ] **P11-004 [IMPL]** If triggered, design independent key-transparency witnesses beyond operator-controlled tables. **Acceptance:** the design states what equivocation/split-view attacks it detects and what it still cannot detect.
- [ ] **P11-005 [IMPL]** If triggered, design protocol/feature migration between MLS versions or storage formats without rewriting history. **Acceptance:** old groups remain readable and migration is reversible or explicitly one-way.
- [ ] **P11-006 [OWNER][DECISION]** Decide whether stronger metadata protection is required beyond what MLS provides. **Acceptance:** the decision names the exact residual leakage being addressed and its performance/cost impact.
- [ ] **P11-007 [IMPL]** If metadata work is approved, evaluate padding/cover-traffic or sealed-sender-style designs against the Supabase delivery model. **Acceptance:** the design does not claim MLS alone hides membership or timing.
- [ ] **P11-008 [OWNER][DECISION]** Decide whether richer iOS notifications justify a shared atomic MLS store or a separate notification envelope. **Acceptance:** copied MLS group state remains forbidden and the added attack surface is accepted explicitly.
- [ ] **P11-009 [IMPL]** If a shared store is selected, define crash-safe cross-process locking and key-access boundaries for the MLS provider. **Acceptance:** app and extension cannot corrupt each other's state or widen key access silently.
- [ ] **P11-010 [IMPL]** If a separate notification envelope is selected, define per-device notification keys and sender cost. **Acceptance:** notification decrypt does not mutate MLS group state and preview expiry/replay are bounded.
- [ ] **P11-011 [OWNER]** Manually validate any deferred transparency/metadata/notification design on the declared device matrix. **Acceptance:** new claims receive their own evidence and do not inherit baseline pass results.
- [ ] **P11-012 [OWNER]** Manually approve or reject the deferred release after its own security review. **Acceptance:** the decision records remaining limitations and does not silently expand the original roadmap.

## 4. Manual gate index

A gate is an owner review checkpoint, not another implementation task. Check the gate only after its listed evidence exists. Implementation progress can be high while a gate remains blocked.

- [ ] **M00 [OWNER]** Approve P00 decisions, policy alignment, live backend inventory, containment, and feasibility evidence. **Required:** all applicable P00 task results, including suffix-split and completeness tasks; no unresolved license/containment blocker.
- [ ] **M01 [OWNER]** Approve protected local storage, owner isolation, and non-destructive Room behavior. **Required:** P01 manual results on every claimed platform.
- [ ] **M02 [OWNER]** Approve per-device identity, verification, revocation, directory authorization, and corrected logout behavior. **Required:** all applicable P02 manual results, transparency decision, and key-history limits.
- [ ] **M03 [OWNER]** Approve MLS conversation messaging and durable delivery. **Required:** all applicable P03 interoperability, race/crash, KeyPackage claim, Welcome/external-commit, separate FS and PCS experiments, ciphersuite, and privacy evidence.
- [ ] **M04 [OWNER]** Approve MLS group membership, epochs, and fork safety. **Required:** all applicable P04 add/remove/revoke, commit ordering, staged-commit credential validation, fork detection/recovery, catch-up, history, Realtime-limit, no-fallback, and scale evidence.
- [ ] **M05 [OWNER]** Approve encrypted actions and auxiliary privacy behavior. **Required:** all applicable P05 audience, typing, local search, link-preview, location/kind-matrix, and metadata evidence.
- [ ] **M06 [OWNER]** Approve the complete media/Storage lifecycle. **Required:** all applicable P06 active-reference, partial-delete, account/DSAR, sticker/link-preview lifecycle, and controlled enablement evidence.
- [ ] **M07 [OWNER]** Approve generic push and extension boundaries. **Required:** all applicable P07 provider payload, token binding, real-device, widget, share-extension, APNs regression, and account-switch evidence.
- [ ] **M08 [OWNER]** Approve recovery, pairing, and history transfer. **Required:** all applicable P08 rollback, pair-validation, pending activation, no-private-key-copy, recovery-parameter, and history evidence.
- [ ] **M09 [OWNER]** Approve the manually validated release candidate. **Required:** all applicable P09 device matrix, atomic regression, kind/non-functional checks, security/supply-chain documentation, privacy/license review, rollback rehearsal, and finding reconciliation.
- [ ] **M10 [OWNER]** Approve general availability and remaining-risk statement. **Required:** P10 controlled rollout evidence and final production synthetic smoke path.

## 5. Manual evidence register

Use synthetic identifiers. Add one row per executed procedure; do not overwrite a failed result with a later pass. Link external redacted evidence by identifier rather than committing it.

| Date | Task/procedure ID | Commit/build | Platform/OS/device alias | Environment | Expected result | Actual result | Pass/Fail/Blocked | Evidence reference | Owner notes |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| — | — | — | — | — | — | — | Not run | — | — |
| 2026-11-08 | P00-001 | Roadmap v2.1 / process commit `9e268f6` | Delivery process; no device test | Local/Git repository | Owner approves no-CI/CD and owner-only manual validation for `MetoChat_E2EE_Remediation_Roadmap.md` v2.1 | Owner explicitly requested no CI/CD, manual device testing, per-task push, and command handoff; rules were persisted | Decision recorded; no device test claimed | Conversation 2026-11-08; `PROJECT_RULES.md` §§14/16; `docs/qa/e2ee-owner-handoff.md` | Implementation publication is not manual acceptance |
| 2026-11-08 | P00-009 | ADR 0064 amendment / P00-009 decision publication | Decision record; no device test | Local/Git repository | Written go/no-go for libsignal AGPL/distribution and unsupported-external-use risk | Owner requested a different alternative due to legal risk; libsignal path recorded as NO-GO and fallback candidates documented | Decision recorded; no device test claimed | Conversation 2026-11-08; `docs/adr/0064-e2ee-protocol-and-library-selection.md`; `docs/security/dependency-license-inventory.md` | Not a legal opinion; P00-010 alternative selection remains open |
| 2026-11-08 | P00-010 | ADR 0064 accepted for protocol/library selection | Decision record; no device test | Local/Git repository | Exact protocol/library/version recorded without claiming integration | Owner selected MLS (RFC 9420) via OpenMLS 0.9.2 (MIT); ADR 0064 records the decision, alternatives, and open sub-decisions | Decision recorded; no device test claimed | Conversation 2026-11-08: "OpenMLS 0.9.2 seçildi"; `docs/adr/0064-e2ee-protocol-and-library-selection.md` | No dependency added; P00 sub-decisions and feasibility gates still open |
| 2026-11-08 | P00-083 (partial) | Owner-reported OpenMLS 0.9.2 host build | Owner manual report; **not independently verified by the agent** | Owner local machine (outside this repository) | Exact resolved versions plus advisory status | Owner reported "derleme başarılı"; no toolchain version, resolved dependency graph, feature list, or advisory output was supplied | **Partial — task remains open** | Conversation 2026-11-08 | Establishes only that the crate compiled on the owner host; does not establish Android/iOS cross-compilation, FFI behavior, the applied feature set, or the pinned versions |
| 2026-11-08 | P00-066…P00-073 | MLS realignment of roadmap and security document set | Documentation artifacts only; no build, device test, or deployment | Local/Git repository | Every phase and security document describes the selected MLS stack without claiming implementation | P00 decisions, P02 credentials, P03 messaging, P04 membership/epochs, P05–P11 wording, gates M03/M04, SR-01…SR-41, threat model, trust-boundary and message-kind matrices, and the dependency inventory were rewritten for OpenMLS 0.9.2 | Documentation complete; no owner validation claimed | Commits on `arena/5c0fb8bf-metochat`; `docs/qa/e2ee-owner-handoff.md` | MLS parameters (P00-074…P00-082) and all owner feasibility/manual gates remain open |

## 6. Change and blocker log

Add new atomic tasks rather than hiding extra work inside a checked item. A checked implementation task whose manual acceptance later fails must be reopened or linked to a new fix ID. Keep the original failure record.

| Date | Task ID | Change/blocker/decision | Consequence | Owner approval/reference |
| --- | --- | --- | --- | --- |
| 2026-11-08 | Roadmap v2.0 | Owner requested Markdown, atomic checkboxes, no CI/CD, and owner-only manual testing. | Baseline plan created; no security implementation or device validation claimed. | Conversation instruction |
| 2026-11-08 | Roadmap v2.1 | Completeness review split compound manual procedures, normalized unchecked phase-review IDs to phase end, added navigation, PQ/group-library decisions, ADR 0074/0075 tasks, backend trust matrix, message-kind/location coverage, sticker/link-preview lifecycle, extension regressions, recovery parameters, SECURITY/CHANGELOG/SBOM tasks, and manual non-functional checks. | Planning gaps closed; no security implementation or device validation claimed. | Owner request: check the file and complete missing parts |
| 2026-11-08 | P00 batch 1 | Implemented ADR 0064/0074 drafts, dependency/license inventory, threat model, frozen SR requirements, Supabase trust-boundary matrix, message-kind matrix, retention containment migration, fail-closed `RunRetentionJobUseCase`, and retention UI/repository wording. | Implementation artifacts created; migration not deployed; owner manual acceptance and decisions remain open. | Owner request: start tasks professionally |
| 2026-11-08 | P00-009 / P00-010 | Owner rejected libsignal due to legal/distribution risk; ADR 0064 and inventory record NO-GO and alternative shortlist. | Original Option B blocked; OpenMLS 0.9.2 recommended for feasibility, Matrix `matrix-sdk-crypto` secondary; no protocol dependency added; P00-010 remains open. | Conversation 2026-11-08: request for a different alternative |
| 2026-11-08 | P00-010 | Owner selected OpenMLS 0.9.2; ADR 0064 rewritten as an accepted MLS selection with Option A/B/C/M/X comparison. | Signal-family Option B retired; MLS becomes the single DM+group protocol target; roadmap realignment tracked as new P00-066…P00-073 tasks. | Conversation 2026-11-08: "OpenMLS 0.9.2 seçildi" |
| 2026-11-08 | P00-066…P00-073 | Roadmap version 2.2: MLS realignment completed. | Task set grew from 690 to 729 (new P00-066…P00-084, P02-056…P02-062, P03-078…P03-085, P04-058…P04-062); P03/P04/P11 rewritten; SR-36…SR-41 added. No dependency added, no build/test/deployment performed. | Owner selection of OpenMLS 0.9.2 |
| 2026-11-09 | INC-001 / P00-086…P00-091 | Read-only connector inspection confirmed MC-001 is active in production: guard unapplied, scheduler armed, 72 objects deleted, one referenced group photo missing, three live encrypted media objects unprotected before the next run. | Incident note added; P00-028 blocker and P00-037 premise updated; six new tasks. No write, DDL, deploy, or scheduler change performed; recovery Unknown. | Owner question about where to run the inventory queries |
| 2026-11-09 | INC-002 / P00-092…P00-095 | Vendor documentation plus live `pg_proc` inspection showed the direct-SQL deletion anti-pattern also drives the erasure paths: four live functions bypass `storage.protect_delete`, and SQL deletion orphans rather than removes bytes. | Erasure gap recorded as distinct from INC-001 data loss; read-only S3 reconciliation runbook added; P00-089 method corrected. Nothing restored, deleted, or deployed. | Continuation of the INC-001 recoverability question |
| 2026-11-09 | INC-001 containment verified / P00-096 | Owner deployed the retention guard; agent re-read confirmed no executable Storage delete, no guard bypass, the containment marker, ledger head `20270118120300`, and all three live media objects intact. | Runbook's headline substring test corrected to a statement regex plus marker (it false-positived on the guard's own comment) and an invalid `regproc` cast fixed. Production-first gate deviation recorded for ratification. INC-002's three erasure paths remain unsafe. | Continuation |
| 2026-11-09 | INC-002 interim containment / P00-097…P00-101 | The three remaining erasure paths destroy the authoritative path index as well as orphaning bytes, so future reconciliation loses owner attribution. | Added an unvalidated, undeployed deletion-journal migration plus an owner design decision, test-env validation, production deploy, and post-upgrade re-check. Erasure itself is still unfixed (P06). | Continuation |
| 2026-11-09 | Claim corrections / P09-079, P09-022; P00-091 reconciled | Scanned for wording falsified by INC-002 and for the §6/§6a defects the accepted claims policy already required. | Account-deletion UI no longer promises permanent media erasure; README bullet scoped to legacy with the log claim withdrawn, and a Security status section added carrying the not-audited and metadata disclosures plus both incidents. P00-091's checkbox was corrected to match its already-recorded Result. Docs/strings only; nothing built or deployed. | Continuation |
| 2026-11-09 | P00-103 | Building a repeatable ratchet against the direct-SQL Storage deletion anti-pattern independently reproduced the INC-002 catalog inventory (3 unsafe functions) from the migration history alone, and showed why 6 anchor files yield 3 live offenders: later migrations supersede the rest. | `tools/verify-storage-erasure.py` + 19 tests added; fails on new offenders, baseline growth, and stale entries, proven end-to-end with exit 1. No CI, no build dependency, no deployment; erasure still unfixed (P06). | Continuation |
| 2026-11-09 | P00-104 | Audit of every client/Edge deletion call site showed the non-SQL surface is clean (Storage API only; the sole PostgREST delete targets `device_tokens`), but nothing prevented a future `postgrest.from("objects")` from orphaning objects. | Ratchet extended to prohibit catalog access outright with a zero baseline; 6 tests added. A generator-induced backspace character that had disabled a regex branch was found and is now regression-tested. Nothing deployed. | Continuation |
| 2026-11-09 | P09-080 | The claims policy had prohibited-claim and mandatory-disclosure rules but no enforcement, so the hand-corrected P09-022/P09-079 wording could regress unnoticed. | `tools/verify-product-claims.py` added: 15 rules, 12 locale files + README, §6a disclosure required. Probes exposed an English-only blind spot for the shipping `values-tr` locale and Turkish trailing negation; both fixed and regression-tested. 21 new tests. Phrasing lint only — not a claim-accuracy review. | Continuation |
| 2026-11-09 | P00-105 | Running every toolchain-free verifier showed the chat-encryption gate red on stale post-refactor assertions, while the Room schema check was red correctly. A permanently-red security gate trains reviewers to ignore it. | Baseline documented for 9 verifiers + 66 tests; stale assertions repaired and proven by mutation to still catch both regressions; Room left red as an owner export action; tracked `.pyc` untracked; exit-code-after-pipe measurement trap recorded. | Continuation |
| 2026-11-09 | P01-035 / P00-106…P00-108 | Owner reported BUILD SUCCESSFUL and pushed 21 Room exports (`2b6411e`). Verified: `--current-only` green, `21.json` matches the source entity set, all files pass an integrity sweep. But `15.json` is missing (a real intermediate version) and `23.json` declares a version the source never had, adding two `peer_mls_*` columns absent from this commit. | P01-035 closed for export/documentation only; M00 untouched. Verifier blind spot closed so out-of-range exports surface. Two owner tasks opened; nothing deleted, renumbered, or fabricated. | Owner report: "BUILD SUCCESSFUL in 31s … Room schema exports verified for version(s) 21..21." + "şemaları da pushladım" |
| 2026-11-09 | P00-109 | The committed schema exports made it possible to compare each migration's declared column delta against the compiler's schema delta — a check the existing migration test does not perform. | 13 ALTER-only migrations / 29 columns agree exactly; 5 rebuilds skipped and 2 blocked by missing `15.json`, reported separately rather than as passes. Mutation-proven to fail on undeclared columns and type drift. Static only; no database opened. | Continuation |
| 2026-11-09 | P00-110 | P00 has 54 open tasks and 53 are owner actions, so further agent tooling would not move M00. The gate evidence was scattered across the roadmap, two incident notes and several runbooks. | One briefing assembles it: 5 open decisions, 4 evidence families assessed, dependency-ordered queue, and the P06↔M00 circular dependency the owner must rule on. Records no GO/NO-GO and checks no box; M00 assessed as not passable on current evidence. | Continuation |
| 2026-11-09 | P00-111 | The P00-B inventory values had been observed in earlier turns but never filed, so P00-022b…e and P00-026a…d had to be started from scratch — avoidable cost on the owner-only critical path. | Re-read live and filed in runbook §7a: 10 function hashes, 3 Edge identities, ledger head 77/`20270118120300`. Two hashes stay Unknown; `verify_jwt=false` justified from source. OWNER boxes untouched: ratification and provenance matching remain the owner's. | Continuation |
| 2026-11-09 | P00-112 | Claims policy §5 still described four unsafe SQL erasure paths after retention was contained; the gate reports three. A prohibited-claims register that misstates the live backend is itself a claims defect. | Corrected to three, named explicitly, with `retention_run` containment attributed and the prohibition unchanged. INC-002 §4 heading retitled "four found, three still unsafe". SQL functions distinguished from the three Edge functions of P00-026a…d. | Continuation |
| 2026-11-09 | P00-113 | Owner ran the P00-083 capture commands and hit `could not find Cargo.toml`, an unpinned Homebrew 1.99.1, and a missing `cargo audit`. The repo-root commands were the agent's error, not the owner's. | Verified host-spike runbook added; briefing retracted in 4 places; P00-083 evidence filed and left open. Upstream `clonable`-via-`test-utils` hazard to private signing keys recorded; feature assertion anchored and mutation-proven. | Continuation |
| 2026-11-09 | P00-114 | The license inventory listed the openmls_* workspace crates but not the core's own non-optional dependencies — 8 of 9 missing, including `zeroize`, which ADR 0076's secret-clearing rule relies on. | §2.1a added from a tomllib parse of the pinned tag; licenses read upstream with provenance limits stated; proc-macro/build-time separated from runtime for notice obligations. Line-regex mis-classification caught and recorded. | Continuation |
| 2026-11-09 | P00-108, P00-090 | Owner answered both open decisions that needed no environment. | **P00-108 closed:** `23.json` declared a leftover from an earlier experiment; removed via `git rm` with blob/md5 recorded for recovery. Full-history check now red for one reason only (`15.json`). **P00-090 deferred, still open:** establish scope via P00-092 before deciding notification; rationale recorded in claims policy §6c. Static sweep found no live media-durability claim needing correction meanwhile. | Owner decision |
| 2026-11-09 | P00-115 | The recorded storage baseline had gone stale while the project stayed in use, and the P00-092 runbook asserted a fixed three-object expectation that would have failed falsely on the owner's first run. | Re-read live: 3 pre-brake objects still byte-identical at 895,720 B, plus 7 new uploads; all 10 referenced by live messages. §5 rewritten to a predicate. Containment narrowed to definition-verified, not execution-verified — no cron run since 11:40. Snapshot table recomputed (was 792/71). | Continuation |
| 2026-11-09 | P00-096 | The production-first containment deviation needed the owner's own attestation; no amount of agent reading could substitute. | Owner attested `supabase db push`, production first and only, and accepted the deviation because the app is not publicly released. Recorded that this limits user-facing impact but does not retroactively satisfy P00-033/P00-034, which stay open. P00-055 raised in priority; no duplicate task. P00-087/088 untouched. | Owner decision |
| 2026-11-09 | P00-055 | The owner endorsed a second environment, but no procedure existed and two reviewed changes had nowhere valid to run. | Runbook written. Vendor pricing confirms 2 free active projects (no cost). Found the ordering trap: a naive push applies 78 migrations vs production's 77, installing the unvalidated journal and silently doing P00-099's deploy. Two-stage build with dry-run assertions; pg_cron/extension/bucket facts verified; production restores forbidden. | Continuation |
| 2026-11-09 | P00-055 (branching) | The owner found the dashboard's Branches option and asked whether it replaces a second project. | Evaluated against vendor docs: Pro-only ($25/mo + ~$9.68/mo per branch), and merging auto-deploys to production, contradicting ADR 0074. Rejected in §0a with the point in its favour recorded (dashboard branches rebuild from migration history, avoiding the 78-vs-77 trap). Second Free project remains the path. | Owner question |

## 7. Primary references and verification boundaries

These references support design constraints; they are not evidence that MetoChat implements or has passed them.

### 7.1. Selected protocol (MLS / OpenMLS)

1. MLS RFC 9420: https://www.rfc-editor.org/rfc/rfc9420.html — protocol mechanics, credential/KeyPackage lifecycle, and epoch key schedule.
2. MLS RFC 9750: https://www.rfc-editor.org/rfc/rfc9750.html — architecture; Authentication Service and Delivery Service responsibilities.
3. OpenMLS source/license: https://github.com/openmls/openmls — MIT, RFC 9420 implementation; upstream mobile targets are built but not tested, so mobile acceptance remains owner/manual.
4. OpenMLS `v0.9.2` tree: https://github.com/openmls/openmls/tree/v0.9.2 — exact selected version; crate manifests and workspace MSRV were read here.
5. OpenMLS user manual (`v0.9.2`): https://github.com/openmls/openmls/tree/v0.9.2/book/src/user_manual — persistence/trusted storage provider, group config, message processing, credential validation, KeyPackage creation, Welcome join, external commit, past-epoch deletion, fork resolution, AAD.
6. OpenMLS security advisories: https://github.com/openmls/openmls/security/advisories — exact patched-version mapping must be rechecked at the pinned version.
7. UniFFI: https://github.com/mozilla/uniffi-rs — MPL-2.0 binding generator; a project-owned boundary, not an official OpenMLS mobile binding.
8. JNA license: https://github.com/java-native-access/jna/blob/master/LICENSE — `Apache-2.0 OR LGPL-2.1-or-later`; record the chosen license at the pinned version.

### 7.2. Rejected or deferred alternatives (historical context only)

9. libsignal source/license: https://github.com/signalapp/libsignal — owner NO-GO recorded 2026-11-08; AGPL and external-use/support warning are rejection rationale, not an approved path.
10. Signal X3DH: https://signal.org/docs/specifications/x3dh/ — historical Option B context; not implemented or planned.
11. Signal Double Ratchet: https://signal.org/docs/specifications/doubleratchet/ — historical context; MLS epoch/ratchet semantics are not Double Ratchet semantics.
12. Signal PQXDH: https://signal.org/docs/specifications/pqxdh/ — historical context; no PQXDH claim applies to the MLS baseline.
13. Signal SPQR: https://signal.org/blog/spqr/ — historical context; not assumed.
14. Signal Sesame: https://signal.org/docs/specifications/sesame/ — historical multi-device context; MLS uses leaves instead.
15. Signal private groups: https://signal.org/blog/signal-private-group-system/ — historical context; not the selected group design.
16. Matrix Rust SDK: https://github.com/matrix-org/matrix-rust-sdk — Apache-2.0 fallback; `matrix-sdk-crypto` has Matrix-shaped semantics.
17. vodozemac: https://github.com/matrix-org/vodozemac — Apache-2.0 Olm/Megolm; Megolm lacks post-compromise security by itself.
18. mls-rs: https://github.com/awslabs/mls-rs — Apache-2.0 OR MIT fallback; upstream does not claim a full third-party security audit.
19. Matrix libolm deprecation: https://matrix.org/blog/2024/08/libolm-deprecation/ — maintenance-risk example.

### 7.3. Backend, platform, and assurance boundaries

20. Supabase RLS: https://supabase.com/docs/guides/database/postgres/row-level-security — authorization, grants, and policy boundaries.
21. Supabase Storage deletion: https://supabase.com/docs/guides/storage/management/delete-objects — use the Storage API; direct SQL can orphan physical objects.
22. Supabase Auth sign-out: https://supabase.com/docs/guides/auth/signout — local/current-session semantics and access-token expiry boundary.
23. Supabase Realtime authorization: https://supabase.com/docs/guides/realtime/authorization — private-channel authorization and token/policy lifetime considerations.
24. Apple PQ3: https://security.apple.com/blog/imessage-pq3/ — per-device/protocol context; not a claim of equivalence for MetoChat.
25. Matrix client-server specification: https://spec.matrix.org/latest/client-server-api/ — Olm/Megolm, device verification, and key-forwarding context.
26. OWASP Password Storage: https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html — password KDF guidance; HKDF is not a password KDF.
27. RFC 9106: https://www.rfc-editor.org/rfc/rfc9106.html — Argon2id parameter/security considerations.
28. Apple Notification Service Extension: https://developer.apple.com/documentation/usernotifications/unnotificationserviceextension — extension execution constraints, not permission to copy MLS group state.
29. Firebase Cloud Messaging encryption: https://firebase.google.com/docs/cloud-messaging/encryption — provider transport boundaries; not application E2EE.

Library maintenance/audit/license facts must be rechecked at the exact selected version before dependency approval. A library audit does not certify MetoChat's integration, backend policies, local storage, or product claims. The owner's manual checks provide declared-scope evidence; they are not a substitute for an independent audit where the owner has required one.

## 8. Final completion rule

This roadmap is complete for the chosen release only when all applicable implementation tasks are checked, every required OWNER procedure has a recorded manual result, all M00–M10 gates are approved, deferred P11 advanced-assurance items are explicitly excluded, and every original finding is closed or honestly outside the approved scope. No CI/CD result, automated test count, commit, or source-only inspection may replace those conditions.

