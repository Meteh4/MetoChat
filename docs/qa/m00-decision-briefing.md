# M00 decision briefing — evidence, blockers, and the shortest path

**Prepared:** 2026-11-09 (P00-110).
**Audience:** the owner, for **P00-065** (review M00) and the **M00** gate itself.
**This document decides nothing.** It assembles the evidence so the GO/NO-GO can be recorded in one
sitting. No box is checked here, and no production change is implied.

---

## Current operating update — 2026-11-09, extended with the P00-117 and P00-062 closures (supersedes conflicting historical text below)

The remainder of this briefing is the earlier P00-110 snapshot. Its counts, environment
instructions, inventory statuses and priorities are historical; consult the roadmap task lines and
this update rather than treating them as current instructions. In particular:

- **Validation environment:** the owner chose production-only validation and marked the separate
  environment requirement P00-055 N/A. Prior dev-first sequencing is superseded, not passed.
  Every destructive action requires its own approval after explaining the target, consequences and
  recovery limits; backend deployment requires separate explicit approval. The owner performs the
  applicable manual checks. Production-first is not a waiver of test evidence.
- **Room history:** P00-107 is owner-approved N/A for the chosen release scope; supporting an old
  installation requiring the missing `15.json` is out of scope. No historical migration test was
  passed and no schema file was fabricated. P00-108 was separately decided and `23.json` removed.
- **Inventory:** P00-021 and P00-022a–e are recorded, with source-comparison limits in the roadmap;
  P00-023a/b and P00-026a–d were accepted as described there. The agent is authorized to record
  separately identified read-only backend inventory results; this is not a delegation of deployment,
  tests or phase decisions. Do not generalize the status of these tasks to P00-024/025/027/028.
- **Retention:** P00-038 records the owner's production guard deployment; live definition inspection
  is not runtime verification. P00-033/034/039/087/088 remain open. The last recorded retention run
  at 2026-11-09 03:00 UTC predates the guard and is not post-guard evidence.
- **Erasure:** INC-002 remains open: `delete_account`, `reconcile_user_data_export_jobs` and
  `purge_expired_link_previews` retain direct SQL Storage deletion paths. The proposed P06-001 ADR
  is not an implemented registry or worker. The interim journal was not deployed, preserves only
  object identity and does not physically erase blobs. Owner prioritizes the permanent fix over
  deploying that journal. P00-092 requires physical backend reconciliation; catalog counts alone
  cannot show which bytes survived or were erased.
- **Feasibility/license:** P00-083 is owner-attested host-only. P00-116 is complete for its bounded
  exact resolved-version declaration check: owner supplied locked Cargo metadata and accepted its
  comparison to tagged manifests (§2.1b of the dependency inventory). Package checksums, the full
  transitive distribution review and license compatibility are not established by this result.
- **Client build guard (P00-117, closed 2026-11-09):** the owner re-ran the detached worktree at
  `510789c` after freeing disk space: 17 synthetic key-guard cases PASS and `:androidApp:assembleDebug`
  completed (`BUILD SUCCESSFUL in 16m 5s`), artifact SHA-256 `33c8c8ff…f3ad9`, built with invented
  credentials and never installed. Header/payload **shape** checks never authenticate a JWT signature
  or prove a publishable-looking string is genuine, the real project key and backend authentication are
  unverified, runtime is untested, and the negative configuration-time rejection was last owner-observed
  at `fc1b6cf` (the `check(...)` wiring is unchanged at `510789c` by diff). AUDIT-069 separately records
  that the earlier disk exhaustion left stale `build-logic` outputs which masqueraded as a missing
  convention plugin; only regenerable outputs were deleted.
- **Client credential inspection (P00-062, closed 2026-11-09):** the owner rebuilt at `4728f7f` with the
  real `local.properties` and scanned the debug APK by hash (`a4e1f07c…915a`; 1,813 entries all read, 0
  errors, 25 dex). The single `sb_secret_` hit is upstream supabase-kt 3.8.0's `checkIsNewApiKey` format
  constant (`SupabaseClient.kt:89`), verified against the downloaded tag archive; the single `AIza…` hit
  is byte-identical to the configured `FIREBASE_API_KEY` and the only such token; `service_role` does not
  appear in the artifact. Limits: debug artifact only, so nothing is established about release or
  installed builds; pattern scanning is not an exhaustive credential review; the publishable and Firebase
  keys are embedded by design. No credential value was shared or recorded.
- **Census for the gate:** P00 now counts **124 tasks, 94 done, 28 applicable remaining** (total across
  the roadmap: 797/101/694), and the remaining P00 items are overwhelmingly owner actions or owner
  decisions. The assessment below is unchanged by these two closures: containment of the three erasure
  paths, runtime retention tests, physical blob reconciliation and the open decisions are still the
  blocking evidence families, and implementation count is not gate evidence.
- **Decision:** M00 and P00-065 remain owner decisions, not agent approvals. P01 requires M00;
  P06 lists M00 containment among its prerequisites, while the permanent P06 work is needed for the
  erasure lifecycle. This circularity is visible for the owner to resolve; this update neither
  amends the gate nor claims that containment, execution tests or physical erasure have passed.

**Owner sequencing decision (2026-11-09):** When offered a narrow exception to begin P06
implementation before resolving M00, the owner chose to preserve the existing prerequisites and
review M00 first. This is a sequencing decision, **not** an M00 GO or NO-GO and not approval for a
deployment or destructive action. Continue gathering applicable evidence and present the outstanding
gate items for owner review; do not start P06 implementation under an inferred exception.

**Owner sequencing update (2026-11-09):** Owner chose to leave M00/P00-065
undecided and continue gathering applicable evidence, rather than record NO-GO now.
Existing prerequisites remain unchanged; deferred checks stay open. This does not
authorize implementation exceptions, deployment, destructive actions or a gate GO.

**P00-092 method correction (2026-11-09):** the previously proposed project S3-endpoint diff
is not established as independent of the catalog. Upstream Storage source routes S3 listing to a
database listing; the deployed version is not established by this observation. Stop the historical
procedure and seek a documented independent method as described in the P00-092 runbook. A matching
or empty listing is not proof that orphaned bytes are absent, and P00-092 remains open.

For the current production-focused preservation procedure, see
`docs/qa/production-retention-preservation-procedure.md`; it is not authorization to execute it.

---

## 1. Why this exists

P00 has **122 tasks: 70 done, 52 open**. Of the 52 open, **51 are owner actions**. The only open
non-owner task, **P00-028**, is itself blocked on owner ratification of P00-021…P00-027.

**The critical path is no longer implementation.** Adding more agent-side tooling does not move M00.
This briefing exists so the remaining work is visible as a decision queue rather than 52 scattered
checkboxes.

## 2. What M00 actually requires

Verbatim from the roadmap:

> **M00 [OWNER]** Approve P00 decisions, policy alignment, live backend inventory, containment, and
> feasibility evidence. **Required:** all applicable P00 task results, including suffix-split and
> completeness tasks; no unresolved license/containment blocker.

And **P00-065**: *"the owner records GO or NO-GO for P01; implementation count alone is insufficient."*

Assessed against those four evidence families:

| Family | State | Basis |
| --- | --- | --- |
| **Decisions** | 26 of 30 recorded; **4 open** | §3 |
| **Policy alignment** | Done | Claims policy + §6a disclosure; license resolved (AGPL-3.0 + `NOTICE`, P00-011) |
| **Live backend inventory** | **Not ratified** | P00-021…P00-027 open; agent connector reads are not owner acceptance |
| **Containment** | INC-001 contained; **INC-002 open** | §4 |
| **Feasibility** | **Not established** | P00-040…046, P00-084, P00-085 open. **P00-083 now closed** on the pinned 1.91.0 (`EV-2026-11-09-P00-083-macos`); host only, not the P00-047 GO (§5) |

**Assessment: M00 is not currently passable on the recorded evidence.** Three of the five families
have open blockers, and the gate explicitly forbids substituting implementation count. This is an
evidence assessment, not a decision — the owner may still record NO-GO with a scope reduction, or GO
against an explicitly amended gate. Both are legitimate; neither can be inferred by the agent.

## 3. The four open decisions

| ID | Decision | Blocked by |
| --- | --- | --- |
| **P00-047** | Do OpenMLS/vault feasibility results permit MLS implementation? | The entire feasibility chain (§5). A failure may reopen P00-010 with `mls-rs`/Matrix as fallback. |
| **P00-090** | Must affected users be notified of the INC-001 media loss? | **Deferred by the owner 2026-11-09; now blocked by P00-092.** Scope must be established before a notice can say what was lost. Rationale in claims policy §6c. |
| **P00-093** | Restore catalog rows for INC-001 objects whose bytes survived? | **P00-092** must first prove which bytes survived. |
| **P00-094** | How to handle the INC-002 erasure gap for already-deleted accounts? | Partly **P00-092**; the claims-correction half is decidable now. |

**Update 2026-11-09 — the owner answered both environment-free decisions.** **P00-108 is closed:**
`23.json` was declared a leftover from an earlier experiment and removed (never renumbered), with the
blob identity recorded for recovery. The full-history Room check now fails for one reason only,
the missing `15.json` (P00-107).

**P00-090 was deferred, not decided.** The owner chose to establish scope first, so it moves from
"decidable now" to **blocked by P00-092** — the read-only S3 orphan inventory that shows whether the
bytes survived. This is a deferral with a named unblock, not a decline; the box stays open and the
rationale is recorded in claims policy §6c. The practical effect on this queue: **P00-092 now unblocks
three decisions** (P00-090, P00-093, P00-094) rather than two, which raises its priority.

## 4. Containment state — one closed, one open

**INC-001 (retention data loss): contained and verified.** Live head `20270118120300`; `retention_run`
carries no executable Storage DELETE and no guard bypass; both flags `false`; the three live media
objects survived with one reference each. **The 72 already-deleted objects remain Unknown** — never
assert recovered or unrecoverable until P00-092 runs.

Two items keep this from being fully clean:

- **P00-096 — RESOLVED 2026-11-09.** The owner attested the deployment (`supabase db push`,
  production first and only) and **accepted** the production-first deviation on the rationale that the
  app is not publicly released. P00-033/P00-034 remain open; P00-055 (isolated environment) was raised
  in priority so the next change does not repeat it.
- **P00-088** — verify containment held by observing the scheduled run. Next occurrence
  **2026-11-10 03:00 UTC** (jobid 3, `0 3 * * *`). Unscheduling is not a substitute for observing it.

**INC-002 (erasure) is open.** Three live functions still delete `storage.objects` rows via SQL while
bypassing `storage.protect_delete`: `delete_account`, `reconcile_user_data_export_jobs`,
`purge_expired_link_previews`. Supabase documents that this **orphans** bytes rather than removing
them, so account deletion removes access, not data. The real fix is P06, which is behind M00 — a
circular dependency the owner should weigh explicitly:

> P06 fixes erasure → P06 requires M00 → M00 requires no unresolved containment blocker.

The interim journal (ADR 0081, accepted) preserves object identity before the index is destroyed, but
it is **syntax-parsed and never executed**. It deploys nothing until P00-099/P00-100. It does not
resolve INC-002; it limits further irreversible index loss.

**This is the sharpest question for the gate:** does "no unresolved containment blocker" mean *no
active data loss* (INC-001 contained, journal pending) or *no known unfixed erasure defect* (INC-002
open until P06)? The roadmap does not settle it. The owner must, and the answer determines whether
M00 can pass before P06.

## 5. Feasibility — the longest chain

P00-047 cannot be recorded honestly until this runs. Nothing here is agent-executable: it needs the
owner's devices, signing identities, and Mac.

```
P00-056 (Android toolchain: Rust 1.91.0, NDK, cargo-ndk 4.1.2)
   └─ P00-040 (Android candidate) ──┐
P00-057 (iOS provisioning + Rust cross-compile)
   └─ P00-041 (XCFramework) ────────┤
                                    ├─ P00-042 (Android→iOS MLS flow)
                                    ├─ P00-043 (iOS→Android message)
                                    ├─ P00-044 (Android key survives restart)
                                    ├─ P00-045 (iOS lock/first-unlock)
                                    ├─ P00-046 (storage-unavailable behaviour)
                                    └─ P00-084 (FFI secrets/panic boundary)
P00-083 (host build) — DONE 2026-11-09: pinned 1.91.0, allowlist + advisory captured (EV-2026-11-09-P00-083-macos)
P00-085 (desktop native lib) — required only if desktop participates in MLS writes
```

**Correction, 2026-11-09 (P00-113).** An earlier revision of this briefing called P00-083 "the cheapest
unblock in the whole phase" and listed the four capture commands as if they ran at the repository root.
Both parts were wrong, and the owner's attempt proved it:

- **The commands cannot run here.** This repository contains no Rust project — no `Cargo.toml`,
  `Cargo.lock`, `rust-toolchain.toml`, or `.rs` file is tracked, and no Gradle file has cargo/NDK wiring.
  Creating the core crate is **P03-086**, still open. The 2026-11-08 build happened in a spike directory
  outside the repo, so the commands must be run **there**. The owner predictably got
  ``could not find `Cargo.toml` ``.
- **It was not the cheapest unblock.** The toolchain in use is `1.99.1 (Homebrew)`, not the pinned
  `1.91.0`, and `cargo-audit` is not installed. So "build with the pinned toolchain" is unmet, not merely
  unrecorded, and environment setup precedes any capture. Homebrew's `rust` formula is not a rustup
  proxy and ignores `rust-toolchain.toml`, so adding a pin file alone would silently change nothing.

The corrected, verified procedure is `docs/qa/openmls-host-spike-runbook.md`, and **the owner has now run it
successfully** — P00-083 closed 2026-11-09 with `EV-2026-11-09-P00-083-macos` on the pinned 1.91.0. The correction
above is retained because it explains the earlier failure. The cheapest unblock is now **P00-092**, the read-only
S3 orphan inventory, which needs no build toolchain and unblocks four decisions.

Note: the owner's reported `:androidApp:assembleDebug` success does **not** advance this chain.
`androidApp/build.gradle.kts` has no cargo/NDK/Rust integration, so that build exercises no Rust and no
MLS code. P00-056/P00-057 remain open.

## 6. Dependency-ordered queue

Ordered by how much each unblocks, not by ID.

**Tier 1 — no prerequisites, unblock the most:**

| Action | Unblocks |
| --- | --- |
| ~~**P00-083** host spike~~ **DONE** 2026-11-09 (`EV-2026-11-09-P00-083-macos`) | Unblocked **P00-116** (license re-verification); still feeds P00-047 |
| **P00-055** isolated Supabase test environment | **P00-033, P00-034, P00-099** |
| **P00-092** read-only S3 orphan inventory | **P00-089, P00-090, P00-093, P00-094** — now the highest-fan-out owner action |
| **P00-107** recover `15.json` | Full-history Room check; 2 blocked migration comparisons |
| **P00-021…027** ratify inventory | **P00-028**, and the inventory evidence family |

**Tier 2 — after Tier 1:** P00-099 (journal test env, then P00-100/P00-101), P00-033/034 (test-gate
deviation), P00-093/094 (need P00-092 output), P00-056/057 (toolchains).

**Tier 3 — the feasibility chain** (§5), then **P00-047**.

**Time-gated:** P00-088 after **2026-11-10 03:00 UTC**.

**Owner-only attestation:** P00-096 is **done** (2026-11-09). The remaining owner-only items are the manual procedures below, not this attestation.

## 7. What the agent has already established

Static evidence only. None of it is a device test, a deployment, or a passed gate.

- All 78 migrations parse (SQL + plpgsql); six apparent plpgsql errors are **proven parser false
  positives** (user-defined enums in multi-item `INTO`).
- Erasure ratchet: 3 known-unsafe functions baselined; client/Edge catalog access prohibited.
- Claims lint: 15 rules, 12 locales + README, English **and Turkish**.
- Migration/schema cross-check: 13 migrations / 29 columns agree; 5 rebuilds skipped, 2 blocked by
  `15.json`.
- Room: `--current-only` green; `21.json` matches source; 21 files pass integrity.
- Verifier baseline: 10 verifiers + 76 `tools/` tests + 15 `scripts/tests` tests.

**These reduce regression risk. They do not satisfy M00**, which asks for owner-validated evidence.

## 8. Recording the decision

When the owner decides, record it against **P00-065** and **M00** with:

1. **GO or NO-GO**, explicitly.
2. Which of the four open decisions are resolved, and the rationale for any declined notification. Note P00-090 is currently **deferred pending P00-092**, not declined.
3. The §4 interpretation: whether INC-002 blocks M00 or is accepted as a P06-scoped defect.
4. Any gate amendment, stated as an amendment — not a silent reinterpretation.
5. Evidence identifiers per ADR 0074 / P00-064 (`EV-<date>-<task>-<platform>`, PASS/FAIL/BLOCKED).

Until then **M00 stays unchecked and no P01 implementation may begin.** ADR 0066 being Accepted and
P01-035 being closed do not change that.
