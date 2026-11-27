# Per-group commit sequence, claimed prior epoch, and recovery evidence — current source and open obligations

**Box:** P04-014 — **left OPEN on purpose after local changes on 2026-11-17.**
P04-063 was independently closed on 2026-11-17.

Implement a single authoritative per-group commit **sequence** under a per-group lock, recording
the committer's claimed prior epoch separately.
**Acceptance:** ordering is linear and clients never observe an epoch without its commit, while the
DS does not claim the ordered commit is cryptographically valid and does not hard-advance an epoch
it cannot inspect (ADR 0077).

The sequence/prior-epoch migration is applied to the authorized dev project, and live read-back
confirmed `superseded_by_seq`; the isolated PGlite lifecycle fixture also passes its sequence and
supersede-reference cases. Owner-reported native validation passed 38/38 Rust tests. The owner also
reported a two-device disposable-conversation probe: the losing Welcome was marked and skipped
before decode, its stale receipt was deleted, catch-up completed, and recipient B retained no native
group state. This does not demonstrate a positive winning-Welcome join or validate an invalid-commit
recovery path. P04-063 and P04-064 are closed on their bounded evidence; P04-014 remains open.

**Owned by:** lifecycle and canonical message-ledger migrations in `supabase/migrations/`,
client catch-up in `core/data/src/commonMain/kotlin/`.
The native code lives in `native/mls-core/src/`; this audit distinguishes source from the last catalog.

**Guarded by:** `tools/verify-mls-group-commit-sequence-and-prior-epoch-ordering.py`, which
re-derives ten measurements and checks source pins, mutation tests, roadmap state, and evidence.
It does not turn source inspection or PGlite into acceptance evidence for a native or production run.

**Related authorities (cited, not re-proved):**
- `docs/adr/0064-e2ee-protocol-and-library-selection.md` (P00-010).
- `docs/adr/0068-mls-group-lifecycle-and-admin-authority.md` (P04-001).
- `docs/adr/0077-mls-as-ds-split-and-commit-ordering.md` (P00-077).
- `docs/security/mls-commit-binding-and-replay-context.md` (P04-005).
- `docs/security/mls-duplicate-delivery-before-second-mutation.md` (P04-009).
- `docs/security/mls-rotation-on-removal-revocation-and-compromise.md` (P04-010, open).
- `docs/security/mls-group-commit-log-and-welcome-tables.md` (P04-011).
- `docs/qa/p04-012-admin-sql-authority.md` (P04-012).
- `docs/security/mls-staged-commit-credential-and-roster-verification.md` (P04-013, open).

Companion open boxes include `P04-015` (`MetoChat_E2EE_Remediation_Roadmap.md:1450`). Their
other references are `P04-063` (`MetoChat_E2EE_Remediation_Roadmap.md:1536`), `P04-064`
(`MetoChat_E2EE_Remediation_Roadmap.md:1538`), `P04-065` (`MetoChat_E2EE_Remediation_Roadmap.md:1540`),
and `P04-066` (`MetoChat_E2EE_Remediation_Roadmap.md:1542`).

MEASURED: winning SQL functions locking mls_conversation_groups for update=4;
  winning SQL inserts into mls_group_commit_events=1;
  winning SQL updates or deletes on mls_group_commit_events=0;
  order by epoch asc clauses in get_mls_group_commit_events=0;
  client synchronizeAcceptedEvents catch-up entry points=2;
  commit-sequence identifier hits in MLS table columns, SQL parameters, Kotlin/Rust source=37;
  prior-epoch identifier hits in MLS table columns, SQL parameters, Kotlin/Rust source=44;
  DS MLS framing or signature checks in accept_mls_group_commit=0;
  winning SQL functions hard-gating on max(mls_group_commit_events.epoch)=0;
  commit supersede or invalid-commit skip paths across SQL and client=5

## 1. Current ordered path, hop by hop

The current repository path separates DS order from a claimed MLS prior epoch. The earlier epoch-only
path is retained as history below, not described as the winning source definition.

| # | Stage | Site | Current enforcement | Remaining limit |
| --- | --- | --- | --- | --- |
| 1 | group-row lock | `20261114143610_mls_group_lifecycle.sql:83-86`, `20270118131700_mls_group_commit_sequence.sql:152-158` | `public.mls_conversation_groups` is locked `for update` before sequence allocation. | Four winning functions still serialize group transitions on this row; no MLS validity follows from the lock. |
| 2 | opaque hash check | `20270118131700_mls_group_commit_sequence.sql:160-169` | SQL decodes `p_commit` and checks `sha256(decoded_commit)` against the supplied hash. | This is byte/hash consistency, not MLS framing, signature, sender, or confirmation-tag verification. |
| 3 | same-epoch supersede link | `20270118131700_mls_group_commit_sequence.sql:196-208` | `p_supersedes_seq` must name an earlier event with the same `claimed_prior_epoch`; both fields stay separate. | The reference records caller intent only; SQL cannot decide that the earlier candidate was rejected. |
| 4 | DS sequence allocation | `20270118131700_mls_group_commit_sequence.sql:152-158, 212-218` | Under the group-row lock, `max(e.commit_seq)` assigns the next `next_commit_seq`; epoch is not the ordering cursor. | The assigned order is authoritative only for this DS log, not a proof of MLS acceptance. |
| 5 | append & sequence receipt | `20270118131700_mls_group_commit_sequence.sql:76-85, 251-267` | One append returns `commit_seq`, `claimed_prior_epoch`, optional `supersedes_seq`, hash, and `accepted_at`. | The event remains immutable; the returned sequence does not attest that a client merged it. |
| 6 | message epoch non-gate | `20270118131700_mls_group_commit_sequence.sql:681-702` | `p_mls_epoch` is checked against its exact transport envelope, not against the Delivery Service's epoch truth. | Recipient OpenMLS state still decides whether the ciphertext is usable; this does not resolve every ledger/projection issue. |
| 7 | sequence-ordered replay | `20270118131700_mls_group_commit_sequence.sql:280-367` | The page is bounded and ordered by `commit_seq asc`; `p_after_sequence` is independent of the claimed-epoch filter. | An empty page means no more rows match those filters, not that an unresolved rejected candidate was applied. |
| 8 | committer receipt merge | `MlsDeviceLifecycleCoordinator.kt:421-421`, `lifecycle.rs:356` | The client checks `receipt.claimedPriorEpoch` and `receipt.commitSeq` before `native.commitGroup`. | The owner-reported module test run succeeded, but no per-class test count or sequence-specific runtime proof is claimed. |
| 9 | recipient sequence catch-up | `MlsIncomingMessageProcessor.kt:99-103`, `MlsDeviceLifecycleCoordinator.kt:1794-1817`, `MlsDeviceDirectorySource.kt:600-613` | `afterSequence` advances through the DS page; a typed `Rejected` candidate leaves native epoch unchanged. | If no replacement verifies, catch-up fails and the message remains sealed; no permanent skip is written. |
| 10 | native epoch bind | `lifecycle.rs:356, :839, :952-968, :1170-1171`, `receive.rs:510-512` | OpenMLS framing, group, sender, adjacency, and `confirmation_tag` checks precede state flush. | No Rust test in this change exercises a rejected candidate followed by a real valid replacement. |

## 2. What the current migration changes

The migration adds `commit_seq`, `claimed_prior_epoch`, and `supersedes_seq` to each group event.
Legacy rows receive a sequence in their old ascending-epoch order. Their prior claim is `epoch - 1`,
a compatibility backfill of rows written under the former hard epoch gate. New sequence assignment
is serialized by the owning group row. The prior-epoch field is a sender
claim. The database checks its nonnegative shape and target adjacency, but does not infer whether
that claim is true. The new schema has 15 effective event columns and 14 effective constraints — the
account-deletion handoff's sender-FK drop (`20261114173908:24-25`) is counted at its catalog name.
The earlier 15-constraint figure included that already-dropped FK because the static replay used a
synthetic name for inline references. A 2026-11-24 select-only `pg_constraint` read on
project `wflcfgmqwymgqnuuxwqc` returned 14 constraints, corroborating the source-derived count at that time;
it did not test commit ordering or recovery.

The old uniqueness rule on `(conversation_id, group_id, epoch)` is replaced by sequence uniqueness,
so multiple candidates can refer to the same claimed prior epoch. A supersede reference must point
to an earlier candidate in the same group with that same claim. It is not a validity flag or a server
verdict. Welcome may be empty for a no-Welcome Commit; a null value in the page response still means
recipient redaction. The page preserves recipient-specific Welcome redaction while returning commits
in DS sequence order.

The existing acceptance RPC still checks participant/device eligibility, group binding, bounded
input, base64 decoding, and SHA-256. It does not parse or cryptographically validate an MLS Commit.
For comparison, the old winning definition said *"A commit is ordered by the DS epoch cursor."*
That definition is superseded in repository source by the new migration; the quote remains evidence
of the production-era behavior described by the last catalog read. The old message RPC likewise said
*"Membership commits are the server's epoch cursor. Epoch zero is the initial group state; after a
commit is accepted, an application message must name the latest committed epoch."* It is historical,
not the current message-ledger gate.

| Source area | Pinned locations | What the pin establishes |
| --- | --- | --- |
| Old lifecycle table and group lock | `20261114143610_mls_group_lifecycle.sql:34-42, :83-86` | Historical event constraints and the group-row lock. |
| Old acceptance implementation | `20261114144144_mls_group_lifecycle_runtime_hardening.sql:73-79, :83-90, :92-110, :112, :115-120, :155-161` | Historical hash check, target-epoch slot, hard epoch advance, and append. |
| Acknowledgement and deletion locks | `20261114143626_mls_group_welcome_acknowledgements.sql:73-77`, `20261114173908_mls_account_deletion_handoff.sql:45-48, :62-63` | The ACK row path and lifecycle deletion behavior remain distinct. |
| Previous message epoch gate | `20270118125200_mls_message_conflict.sql:89-99, :319-320, :322-329` | Historical gate evidence; the current migration replaces the winning message-ledger function. |
| Previous replay and projection guard | `20270118130800_mls_group_commit_welcome_redaction.sql:94-116`, `20270118130900_mls_projection_ledger_requirement.sql:54-59, :54-75` | Old epoch replay order and the still-relevant projection trigger shape. |
| Existing send RPC | `20270118124800_mls_message_attempt_binding.sql:78-411` | The public send function is still separate from group commit ordering. |
| Current sequence migration overview and schema | `20270118131700_mls_group_commit_sequence.sql:1-6, :39-53` | Sequence, claim, supersede constraints, and the explicit non-validation boundary. |
| Current acceptance RPC | `20270118131700_mls_group_commit_sequence.sql:64-85, :152-158, :196-218, :251-267` | Separate receipt fields, group lock, optional supersede validation, next sequence, and append. |
| Current replay/message RPCs | `20270118131700_mls_group_commit_sequence.sql:280-367, :681-702` | Sequence ordering/cursor and the removal of the max-event-epoch message gate. |
| Roadmap dependencies | `MetoChat_E2EE_Remediation_Roadmap.md:1448, :1536-1542` | P04-063/064 are closed; P04-065/066 still block P04-014. |

## 3. Catch-up and recovery semantics

The current coordinator keeps the durable native MLS epoch separate from an in-call DS sequence
cursor. It validates increasing sequence order in each page. An applied event updates the local epoch
from the native result; a rejected candidate advances only `afterSequence`. `Unavailable` refuses the
operation rather than being treated as a cryptographic rejection. A later candidate from the same
prior epoch can be tried, but an empty page after a rejection still returns failure. No failed event
is deleted, relabeled valid, or permanently skipped.

A device without local group state skips only an event whose Welcome was not addressed to it. An
addressed but empty or redacted Welcome is a refusal, not a successful join. Directory rows validate
both cursors and sender binding. Incoming failures keep messages sealed; outgoing preparation catches
up first. Current coordinator pins are `MlsDeviceLifecycleCoordinator.kt:421-421, :850-860, :1794-1817`.
Directory pins: `MlsDeviceDirectorySource.kt:88-142, :558-564, :600-613, :639-642`.
Outgoing call sites: `MlsOutgoingMessageSender.kt:1076, :1114`.
Legacy rejection mappings: `MlsRemoteRejection.kt:166, :173, :203`.

The isolated PostgreSQL fixture passed locally with the new migration. It verifies first sequence 1,
a replacement at sequence 2 with a same-prior supersede reference, a future claimed prior epoch at
sequence 3, and the two page filters. The fixture deliberately supplies non-MLS bytes whose SHA-256
matches and an opaque Welcome. It therefore tests storage ordering and RPC shape, not whether OpenMLS
rejects the first event, accepts a later real Commit, or permits an application message afterward.
Its exact source pins are `mls-group-lifecycle.test.mjs:76-78, :133-145, :147-159, :161-190`.

ADR 0077's Decision 4 pins its invariant at `docs/adr/0077-mls-as-ds-split-and-commit-ordering.md:20`.
The separation reads: *"The DS stores its `seq` and the committer's **claimed** `prior_epoch` as
separate values. `seq` is authoritative for ordering; `prior_epoch` is a claim, not DS truth."*

P04-064's owner-selected rule remains binding: an active member using an active device may initiate
supersede from the epoch it still holds only after explicit user confirmation. There is no automatic
retry or rejoin, no separate administrator or quorum, and the original ordered event is not mutated.
The implementation exposes a separate Devices recovery action behind explicit confirmation. It
requires a locally held group epoch matching the rejected event's claimed prior epoch, re-reads that
specific event before and after preparing a local self-update Commit. It sends that exact sequence
via `supersedes_seq`, checks receipt binding, and applies only through local native commit.
The flow publishes no Welcome or KeyPackage and is not part of cadence or ordinary catch-up.

The owner's Mac invocation compiled the profile implementation main. The filtered core-data and
profile JVM test tasks reported **BUILD SUCCESSFUL in 1m 56s** (78 actionable tasks, 21 executed,
57 up-to-date; no test count printed). P04-064 is closed
on this source/host-test evidence. No live invalid-Commit or controlled multi-device recovery was
run; those limits remain assigned to P04-066. The owner policy is pinned at ADR 0077
(`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md:72-75`).
The roadmap pin for P04-064 is `MetoChat_E2EE_Remediation_Roadmap.md:1538`.

## 4. Remaining adjacent protocol discrepancies

1. **The shipped wire-format value still differs from the ADR choice.** ADR 0064 and ADR 0077
   choose the pure wire format, `PURE_CIPHERTEXT_WIRE_FORMAT_POLICY`.
   Native policy still sets `MIXED_PLAINTEXT_WIRE_FORMAT_POLICY` for group creation and Welcome
   join. Its comment says:

   > The DS needs to order and recipients need to bind the public commit to the Welcome;
     application messages remain encrypted regardless of this handshake policy.

   SQL still does not inspect MLS handshake bytes. The policy difference and its metadata exposure
   remain open; this sequence change neither aligns nor amends that decision.
   The ADR cite is `docs/adr/0064-e2ee-protocol-and-library-selection.md:125-130`.
   The native comment cite is `operational_policy.rs:97-98`.

2. **The canonical projection guard still joins a narrow identity tuple.** The trigger checks the
   conversation, sender, and client identifiers, not every group/epoch/transport/digest field of the
   stored MLS ledger row. The send RPC remains separate and does not read the group event log.
   The trigger source is `20270118130900_mls_projection_ledger_requirement.sql:54-75`.
   The send function source is `20270118124800_mls_message_attempt_binding.sql:78-411`; neither
   proves that the old max-event-epoch gate remains in the current `commit_mls_message` definition.

## 5. Acceptance evidence still required

The repository source now has an independent DS sequence, stores the committer's prior-epoch claim,
removes both server max-event-epoch gates from the winning definitions, and has a client-side
sequence cursor that can examine a later candidate after OpenMLS rejects an earlier one. Those source
changes are necessary but do not complete the acceptance criteria.

1. **Native and Kotlin verification:** the owner ran the focused coordinator, catch-up, security-
   center, cadence, and Devices UI JVM filters; Gradle reported **BUILD SUCCESSFUL in 1m 56s**
   (78 actionable tasks, 21 executed, 57 up-to-date; no test count printed). This closes P04-064's
   host-test gate; no new Rust source changed. A full suite and native/runtime recovery are not claimed.
2. **Explicit recovery authorization:** P04-064 is closed on the source and host-test evidence.
   The Devices action requires confirmation; tests cover no automatic cadence trigger, the exact
   rejected sequence, refusal if that target is already superseded, and successful local application.
   Event-log append-only behavior and the DS non-validation boundary remain verified by the P04-014
   source guard. The owner-selected policy and its limits are recorded in §3 above.
3. **Welcome binding and owner test:** P04-063's winning-commit binding is closed on the bounded
   evidence in `docs/security/mls-welcome-bound-to-winning-commit.md`. P04-066's manual recovery
   exercise remains outstanding; it must show an invalid ordered candidate followed by a real valid
   same-prior candidate at the next sequence, with application messaging restored afterward.
4. **Deployment and catalog evidence:** the reviewed sequence migration was already applied to the
   authorized dev project and its schema was read back for P04-063. P04-064 adds no SQL migration,
   and no new live database action was taken for this client implementation.
5. **Wire-format decision:** align the policy with the ADRs or record the explicit owner-approved
   amendment and its exposure analysis (P04-066).

The P04-014 checkbox at `MetoChat_E2EE_Remediation_Roadmap.md:1448` remains open.
P04-063 and P04-064 are closed at lines 1536 and 1538, independently of P04-014.
P04-065 and P04-066 remain open at lines 1540 and 1542; both still block P04-014 closure.
P04-015 remains open at `MetoChat_E2EE_Remediation_Roadmap.md:1450`.

## 6. Last read-only corroboration against the deployed Supabase catalog

Five `select`-only catalog reads ran on **2026-11-17** against project ref `wflcfgmqwymgqnuuxwqc`.
They covered information_schema.columns, information_schema.role_table_grants, pg_class,
pg_constraint, pg_policies, and pg_proc.prosrc. Definition lookups used pg_get_constraintdef,
pg_get_triggerdef, and pg_trigger; the reads made zero writes. This snapshot predates the local
sequence migration and still reflects the deployed pre-change catalog.

- The deployed group commit-event table had **12** columns and **10** constraints. Its related
  conversation-group, acknowledgement, and message ledgers had **5**, **7**, and **9** columns.
  All four had RLS enabled, zero policies, and zero table grants to anon/authenticated. The reads
  returned **13** relevant triggers, including zero non-internal event-table triggers.
- The pattern `(seq|prior_epoch|claimed_epoch|supersed|valid)` matched zero of **97** columns in
  public.mls% relations. Audit names mls_device_key_history_id_seq and
  mls_device_revocation_audit_id_seq are unrelated. Four ADR 0077 design tables remain absent.
- Across all **25** MLS functions in that deployed snapshot, zero contained commit-sequence,
  prior-epoch, or supersede fields. Four locked the group row for update; one inserted into the
  event table; none updated or deleted event rows. Two read `max(e.epoch)` and raised EM020. The
  acceptance RPC checked SHA-256 but did no MLS parsing; the old replay function ordered by epoch.

## 7. Layer verdicts and what is deliberately not claimed

**Layer status.** `gradle`: not re-run locally; the focused command could not start because the
environment has no `JAVA_HOME` and no `java` executable. The dated owner JVM baseline (`AUDIT-398`,
2026-11-17) reported `TOTAL 584 tests 0 failed 0 errors 0 skipped (76 classes)`; it predates this
change. Its source record is at `docs/qa/e2ee-owner-handoff.md:16214`. The sandbox has no Rust
toolchain; `cargo`: not run here. The earlier dated owner Cargo run reported `36 passed; 0 failed`
(36 executed tests at that time). The owner has now reported `./native/mls-core/validate.sh` with pinned
Rust 1.91.0 passed **55/55 Rust tests**, including the mismatched Commit/Welcome refusal-before-flush
regression; formatting, default build, feature audits, and Kotlin binding generation also passed. The
current Rust source census is **55** `#[test]` functions; this remains owner evidence, not a sandbox run.
The earlier owner run at **38/38** predates later source additions and is retained in the change log. The local PGlite
lifecycle command (`node mls-group-lifecycle.test.mjs`) passed, but is not live database or
OpenMLS evidence. At the earlier checkpoint the `MlsDeviceLifecycleCoordinatorCatchUpTest` had 11 source
cases; the current `MlsDeviceLifecycleCoordinatorCatchUpTest` (**53** tests) includes preparation preflight,
pending- and fresh-Commit echo, membership verdict-preflight and fake clock cases. A pending-echo cancellation
case covers two membership entry points. The owner reported focused JVM commands BUILD SUCCESSFUL (AUDIT-442,
AUDIT-446, AUDIT-448, AUDIT-450, AUDIT-452 and AUDIT-454); none of the outputs showed checkout SHA or test counts.
The owner reported a five-class filtered JVM command BUILD SUCCESSFUL in 5m 9s after AUDIT-455 (AUDIT-456),
without checkout SHA or test counts in the output. The owner reported the four-class filtered JVM command
BUILD SUCCESSFUL in 5m 21s after AUDIT-457 (AUDIT-458); checkout SHA and test counts were not shown.
The owner reported the combined core/profile filtered JVM command BUILD SUCCESSFUL in 6m 29s after AUDIT-459
(AUDIT-460), without checkout SHA or test counts.
The `MlsRemoteRejectionTest` (**5** tests) number is also a source count; no per-class run count is available.
The owner reported command
running `./gradlew :core:data:testAndroidHostTest :feature:profile:impl:jvmTest --no-daemon`
**BUILD SUCCESSFUL in 50s** (139 actionable tasks: 30 executed, 4 from cache, 105 up-to-date; no
test count printed). This module-level result does not prove which individual cases ran or demonstrate
live sequence recovery. The recorded whole-suite baseline is `Ran 1994 tests`, OK
(measured 2026-11-17 after P04-018 added 46 cases, P04-019 added 41, P04-021 added 48, and P04-022
through P04-026 added 49 each; the `1317` reading that preceded this series was the AUDIT-407 one).
The current tree is **not green**: an earlier run reported 1,317 tests with 83 failures, and the next
run reported 77 failures. Both runs predate the latest guard edits, and the remaining failures are
pinned-line and census drift left by this migration; a fresh full-suite result is still required. The
sequence guard's **64** mutation cases passed in their focused run, but that is not a whole-suite
verdict. The `device`: not run; the last owner build reported `No connected devices!`. The `probe`:
not run; no invalid commit row was written to live project `wflcfgmqwymgqnuuxwqc`.

**What is deliberately not claimed.** P04-014 is not closed or satisfied; it remains `[ ]` open on
purpose. P04-064 is closed on the owner-reported focused host tests and source evidence, but no
live invalid-Commit or controlled multi-device recovery was run. The earlier two-device probe
only demonstrates the losing-Welcome pre-decode skip and stale-receipt cleanup, not a winning-Welcome
join or a production recovery run.
The Delivery Service does not validate MLS Commits; the local DS sequence orders rows and native
OpenMLS still decides what is applied. No claim is made that the wire-format divergence is resolved,
or that P04-015, P04-029, P04-058 through P04-067, a fresh full-suite run, or P04-014's controlled
invalid-commit recovery exercise is complete.
