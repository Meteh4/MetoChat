# Per-group commit sequence, claimed prior epoch, and the epoch-cursor deadlock — what holds and what stays open

**Box:** P04-014 — **left OPEN on purpose after measurement on 2026-11-17.**

Implement a single authoritative per-group commit **sequence** under a per-group lock, recording
the committer's claimed prior epoch separately.
**Acceptance:** ordering is linear and clients never observe an epoch without its commit, while the
DS does not claim the ordered commit is cryptographically valid and does not hard-advance an epoch
it cannot inspect (ADR 0077).

Client-side commit-before-epoch checks and DS non-validation hold, but the checked-in schema still
uses `epoch` as its sole ordering cursor and the server hard-advances that uninspected value. The
separate-sequence and no-hard-advance clauses therefore remain unmet. The source-derived findings
are four winning functions with group-row locks, one append-only commit-event insert and zero
updates/deletes, three ascending-epoch replay clauses, two client catch-up entry points, native
SHA-256/epoch-adjacency/confirmation-tag checks, and zero server-side MLS framing/signature checks
(§1, §2). Separate commit-sequence and claimed-prior-epoch fields both measure zero. Two winning
RPCs hard-gate later commits and application-message ledger rows against
the current value `max(mls_group_commit_events.epoch)`; no invalid-commit skip path exists. One unparseable commit at
the target `epoch = n + 1` therefore leaves honest members stuck at epoch `n` under RFC 9750 §5.3.2 (§3),
alongside two adjacent protocol divergences (§4).

**Owned by:** server group lifecycle and canonical message ledger in `supabase/migrations/`;
client catch-up and transport in `core/data/src/commonMain/kotlin/`; and native commit/receive
boundaries in `native/mls-core/src/`. The analysis cites the concrete migrations, coordinator,
directory, incoming/outgoing, and Rust entry points.

**Guarded by:** `tools/verify-mls-group-commit-sequence-and-prior-epoch-ordering.py`, which
re-derives all ten `MEASURED:` values from source and refuses `[x]` while any §5 closing
precondition is unmet. It also fails if a measured value or companion box changes.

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

Companion open boxes include `P04-015` (`MetoChat_E2EE_Remediation_Roadmap.md:1446`),
and `P04-063` (`MetoChat_E2EE_Remediation_Roadmap.md:1505`), `P04-064`
(`MetoChat_E2EE_Remediation_Roadmap.md:1506`), `P04-065`
(`MetoChat_E2EE_Remediation_Roadmap.md:1507`), and `P04-066`
(`MetoChat_E2EE_Remediation_Roadmap.md:1508`).

MEASURED: winning SQL functions locking mls_conversation_groups for update=4;
  winning SQL inserts into mls_group_commit_events=1;
  winning SQL updates or deletes on mls_group_commit_events=0;
  order by epoch asc clauses in get_mls_group_commit_events=3;
  client synchronizeAcceptedEvents catch-up entry points=2;
  separate commit sequence columns or parameters across MLS schema=0;
  claimed prior-epoch columns or parameters across MLS schema=0;
  DS MLS framing or signature checks in accept_mls_group_commit=0;
  winning SQL functions hard-gating on max(mls_group_commit_events.epoch)=2;
  commit supersede or invalid-commit skip paths across SQL and client=0

## 1. The per-group ordering and catch-up chain, hop by hop

Every per-group commit and epoch-gated application write traverses one serialized database row and
one ordered client catch-up loop across the winning migrations, `core/data`, and `native/mls-core`:

| # | Stage | Site | What it enforces | Consequence or ADR 0077 gap |
| --- | --- | --- | --- | --- |
| 1 | group-row lock | `20261114143610_mls_group_lifecycle.sql:83-86`, `20261114144144_mls_group_lifecycle_runtime_hardening.sql:73-79`, `20261114173908_mls_account_deletion_handoff.sql:45-48`, `20270118125200_mls_message_conflict.sql:89-99` | Locks `public.mls_conversation_groups` `for update` by `conversation_id` in all **4** winning functions that lock this group binding | True per-group serialization on Postgres's primary (`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md:39`) |
| 2 | opaque hash check | `20261114144144_mls_group_lifecycle_runtime_hardening.sql:40-53, 83-90` | Checks non-empty bounded text, `p_epoch >= 1`, `decode(p_commit, 'base64')` (`EM016`), and `encode(sha256(decoded_commit), 'hex') = lower(p_commit_hash)` (`EM018`) | **0** TLS, signature, `confirmation_tag`, `GroupId`, or epoch checks on `decoded_commit`; arbitrary bytes pass |
| 3 | slot lock & retry | `20261114144144_mls_group_lifecycle_runtime_hardening.sql:92-110` | Locks `mls_group_commit_events` at `(conversation_id, group_id, epoch = p_epoch)` `for update`; replays receipt if all **6** columns match, else raises `EM019 mls_commit_conflict` | Keyed on target `epoch`, not `(group_id, seq)`; a rejected row at `n + 1` blocks every later `n + 1` commit |
| 4 | hard epoch advance | `20261114144144_mls_group_lifecycle_runtime_hardening.sql:115-120` | Rejects unless `p_epoch = coalesce(max(e.epoch) + 1, 1)` with `EM020 mls_epoch_conflict` | Treats uninspected `max(e.epoch)` as authoritative group epoch; **0** `seq` or `claimed_prior_epoch` fields |
| 5 | append & receipt | `20261114144144_mls_group_lifecycle_runtime_hardening.sql:125-169`, `20261114143610_mls_group_lifecycle.sql:34-49` | Claims listed `p_key_packages` (`EE024`), runs the sole `INSERT` into RLS-locked `mls_group_commit_events` (`UNIQUE (conversation_id, group_id, epoch)` and `commit_hash`), increments `leaf_count`, returns `(receipt_id, group_id, epoch, commit_hash, accepted_at)` | Append-only (**0** `UPDATE`/`DELETE`), no validity flag; claimed `KeyPackage`s stay spent if clients reject the commit |
| 6 | message epoch gate | `20270118125200_mls_message_conflict.sql:322-329`, `20270118130900_mls_projection_ledger_requirement.sql:54-75` | Computes `current_epoch := coalesce(max(e.epoch), 0)` under the group lock, refuses fresh rows with `p_mls_epoch <> current_epoch` (`EM020`), and blocks unledgered `public.messages` inserts (`EE031`) | An unmergeable commit at `n + 1` also freezes new application-message commits from honest members at epoch `n` |
| 7 | ordered replay RPC | `20270118130800_mls_group_commit_welcome_redaction.sql:94-116` | Filters `e.epoch > greatest(coalesce(p_after_epoch, 0), 0)`, numbers and budgets over `order by e.epoch asc` (`:103, :109`), returns `order by o.epoch asc` (`:116`) with non-null `o.commit` and `o.commit_hash` | Gapless linear delivery of commit bytes with every positive epoch; paged by `epoch` rather than DS `seq` |
| 8 | committer merge | `lifecycle.rs:336-396`, `MlsDeviceLifecycleCoordinator.kt:304-344` | Stages `add_members` into `PendingGroupCommit` at `pending_commit().epoch()`, sends `p_epoch = group.epoch`, verifies `receipt.groupId`, `receipt.epoch`, and `receipt.commitHash` (`:321-325` and `lifecycle.rs:382`) before `merge_pending_commit` + `flush()` | Committer never advances locally without an exact DS receipt; sends only target `epoch`, no `prior_epoch` |
| 9 | recipient catch-up | `MlsIncomingMessageProcessor.kt:99`, `MlsDeviceLifecycleCoordinator.kt:128, 775-823`, `MlsDeviceDirectorySource.kt:478-536` | Runs before inbound decrypt (`:99`) and outbound prepare (`:128`), rejects malformed rows (`:499-504, 522-527`), sorts by `epoch` (`:803`), fails if `newest <= cursor` (`GroupCommitCatchUpStalled`, `:812-820`) | Clients fetch commits in linear order before using a later epoch; `!joinAcceptedEventInternal` aborts at `:809` with **0** skip paths |
| 10 | native epoch bind | `lifecycle.rs:433-494, 571-612, 647-702, 796-928`, `receive.rs:510-512` | Verifies `Sha256(accepted_commit)`, `PublicMessage` `ContentType::Commit`, `epoch + 1 == accepted_epoch`, OpenMLS signature / `StagedWelcome`, and `confirmation_tag` equality before `flush()`; rejects application messages for uninstalled epochs | The local lifecycle path does not merge an invalid commit; a rejected row stalls hop 9 before application receive |

## 2. What holds today: per-group locking, append-only order, non-validation, and commit-before-epoch

Four guarantees in the source tree were also corroborated against the live catalog (§6):

1. **Per-group row locks serialize transitions.** Four winning functions take `FOR UPDATE` on the
   same group binding:
   - group creation, `get_or_create_mls_group`
     (`20261114143610_mls_group_lifecycle.sql:83-86`);
   - commit acceptance, `accept_mls_group_commit`
     (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:73-79`);
   - creator handoff, `handoff_mls_group_creator_before_profile_delete`
     (`20261114173908_mls_account_deletion_handoff.sql:45-48`); and
   - application-message ledger commit, `commit_mls_message`
     (`20270118125200_mls_message_conflict.sql:89-99`).
   Separate event-row locks protect commit retry/conflict handling
   (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:92-97`) and Welcome acknowledgement
   (`20261114143626_mls_group_welcome_acknowledgements.sql:73-77`). The composite group-binding key
   is defined at `20261114143610_mls_group_lifecycle.sql:8-9`; transitions for one binding serialize
   on Postgres's row lock.
2. **The commit log is append-only, unique per slot, and replayed in ascending order.** The group
   and event tables have RLS enabled and zero policies. The migrations revoke direct table privileges
   from both API roles, anon and authenticated (`20261114143610_mls_group_lifecycle.sql:17-18, 48-49`).
   Winning SQL bodies write one event row in the accept_mls_group_commit function
   (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:155-161`) and contain no event-row
   updates or deletes. Rows can still disappear through `ON DELETE CASCADE` when a conversation or
   group binding is erased (`20261114143610_mls_group_lifecycle.sql:22-23`); the zero-survivor handoff
   deletes the group row (`20261114173908_mls_account_deletion_handoff.sql:62-63`). Constraints
   require positive epochs, a bounded non-empty commit, a 64-hex commit hash, and unique
   conversation/group/epoch and conversation/group/hash keys
   (`20261114143610_mls_group_lifecycle.sql:34-42`). The replay RPC
   (`20270118130800_mls_group_commit_welcome_redaction.sql:41-118`) orders by ascending epoch in all
   three clauses: window numbering (`20270118130800_mls_group_commit_welcome_redaction.sql:103`),
   byte-budget frame (`20270118130800_mls_group_commit_welcome_redaction.sql:109`), and outer result
   (`20270118130800_mls_group_commit_welcome_redaction.sql:116`). It returns the commit and hash
   (`20270118130800_mls_group_commit_welcome_redaction.sql:94`) and redacts only the Welcome value
   (`20270118130800_mls_group_commit_welcome_redaction.sql:95`).
3. **Clients stage and verify a commit before advancing local state.** Epoch `0` is the local
   creator-only tree before a peer leaf is added (`lifecycle.rs:314-332`); SQL uses the same
   epoch-zero fallback (`20270118125200_mls_message_conflict.sql:322`). The committer retains an
   uncommitted PendingGroupCommit (`lifecycle.rs:355-370`) until `acceptGroupCommit` returns a
   receipt matching `groupId`, `epoch`, and `commitHash`
   (`MlsDeviceLifecycleCoordinator.kt:321-339`). Before merging, native code rechecks the receipt
   at source line `lifecycle.rs:382`; staged flush follows at `lifecycle.rs:390-396`. Incoming
   receive (`MlsIncomingMessageProcessor.kt:99`) and outgoing preparation
   (`MlsDeviceLifecycleCoordinator.kt:128`) are the two catch-up entry points. They replay accepted
   events from the durable local epoch (`MlsDeviceLifecycleCoordinator.kt:786-823`), reject malformed
   rows (`MlsDeviceDirectorySource.kt:499-504, 522-527`), and refuse a stalled cursor
   (`MlsDeviceLifecycleCoordinator.kt:812-820`). The row-field predicate is pinned at
   the directory row-field cite `MlsDeviceDirectorySource.kt:523`; the join_group path
   (`lifecycle.rs:427-472, 571-612`) checks the accepted-commit hash, exact framing, PublicMessage
   Commit type, group ID, advancing epoch, and member sender, then binds its confirmation tag to the
   staged Welcome's resulting group before flushing. Existing-member commit processing uses two
   handlers:
   - process_existing_group_commit (`lifecycle.rs:640-702`); and
   - apply_existing_group_commit (`lifecycle.rs:796-928`), which validates hash/framing, group,
     adjacent epoch, sender, OpenMLS processing, and confirmation tag before staged state is flushed.
   Application receive uses OpenMLS group.process_message (`receive.rs:510-512`) against the local
   group; an uninstalled future epoch is rejected with MessageInvalid.
4. **The DS does not validate commits or mark them cryptographically valid.** The
   accept_mls_group_commit RPC (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:5-170`)
   checks commit length (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:42, 51`), base64
   decoding (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:84`), and SHA-256 equality
   (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:88`). SQL performs no MLS framing,
   wire-format, content-type, group-ID, epoch-header, sender, confirmation-tag, or Ed25519 signature
   checks. Neither event row nor receipt has a validity column
   (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:15-21`); recipients re-verify with
   OpenMLS before merging (`lifecycle.rs:519, 843`).

## 3. What fails the demand and acceptance: epoch-as-sequence conflation and the RFC 9750 §5.3.2 deadlock

ADR 0077 Decision 4 (`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md:20`) and its mandatory
mitigations (`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md:72-75`) require the Delivery
Service to separate authoritative `seq` from the committer's claimed `prior_epoch`. The ADR states
verbatim:

| Source | Verbatim requirement |
| --- | --- |
| ADR 0077 Decision 4 | *"The DS stores its `seq` and the committer's **claimed** `prior_epoch` as separate values. `seq` is authoritative for ordering; `prior_epoch` is a claim, not DS truth."* |

It also forbids rejecting a later commit merely because the server assumes an earlier uninspected
commit succeeded. Each part of that contract fails in the current tree:

1. **There is no separate per-group commit sequence.** Across `public.mls%` tables, winning `*mls*`
   function signatures/return types, and Kotlin receipt/event models
   (`MlsDeviceDirectorySource.kt:88-131`), zero fields are named `seq`, `commit_seq`, or `sequence`.
   The two project `mls%` PostgreSQL sequences are unrelated audit IDs: mls_device_key_history_id_seq
   and mls_device_revocation_audit_id_seq. ADR 0077's four additive surfaces—mls_commits,
   mls_proposals, mls_welcomes, and mls_group_info—are absent
   (`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md:51-54`). Instead, the current ordering
   cursor is the epoch column on mls_group_commit_events
   (`20261114143610_mls_group_lifecycle.sql:24`), which is also the unique slot
   (`20261114143610_mls_group_lifecycle.sql:41`), replay order/cursor
   (`20270118130800_mls_group_commit_welcome_redaction.sql:43, 103, 109, 112, 116`), and server's
   current-epoch truth.
2. **There is no separate claimed prior-epoch field.** The same schema, RPC parameters, and Kotlin
   models have zero columns or arguments named `prior_epoch`, `claimed_epoch`, `claimed_prior_epoch`,
   or `base_epoch`. The native target is the pending commit's epoch, read from
   The epoch expression `group.pending_commit()?.epoch().as_u64()`
   (`lifecycle.rs:349-353`) yields `n + 1`. Kotlin
   forwards it as `p_epoch` (`MlsDeviceLifecycleCoordinator.kt:307`) and calls the directory RPC at
   The directory RPC is `MlsDeviceDirectorySource.kt:453`. Neither row nor receipt distinguishes sequence item `k`
   submitted by a member claiming prior epoch `n` from a group actually reaching epoch `n + 1`.
3. **Two winning server functions hard-advance the uninspected epoch.** A comment in the
   accept_mls_group_commit RPC (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:112`)
   says *"A commit is ordered by the DS epoch cursor."* The RPC locks the event row for the target
   epoch and rejects non-identical retries with EM019
   (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:92-107`), then enforces the predicate
   that `p_epoch <> coalesce(max(e.epoch) + 1, 1)` with EM020
   (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:115-120`). The second RPC is
   commit_mls_message (`20270118125200_mls_message_conflict.sql:319-320`); its comment says
   *"Membership commits are the server's epoch cursor. Epoch zero is the initial group state; after a
   commit is accepted, an application message must name the latest committed epoch."* Its SQL cursor
   expression is `current_epoch := coalesce(max(e.epoch), 0)`
   (`20270118125200_mls_message_conflict.sql:322-326`); it rejects a fresh row unless the requested
   epoch equals current_epoch, raising EM020
   (`20270118125200_mls_message_conflict.sql:327-329`). The ordinary sender submits the canonical
   MLS ledger before the message RPC (`MlsOutgoingMessageSender.kt:971, 1009`): that ledger RPC is
   epoch-gated, while the send_mls_message projection-guard discrepancy is described in §4. The
   client maps EM019 and EM020 to retryable ForkSuspected/StaleEpoch
   (`MlsRemoteRejection.kt:166, 173, 203`), assuming it can catch up to the server epoch.
4. **Zero supersede or invalid-commit skip paths create a one-member deadlock.** Suppose a group is
   healthy at epoch `n` (`max(e.epoch) = n`, or `0` before its first commit). An active participant
   bound to `p_group_id` submits the 32 non-MLS bytes in the PGlite fixture (`Buffer.alloc(32, 7)`,
   base64-encoded), with target `p_epoch = n + 1`, a non-empty opaque `p_welcome`, no KeyPackages,
   and a purported matching `p_commit_hash`. Given valid participant/device preconditions, the SQL
   path checks bounded length, base64 decoding, and SHA-256 equality
   (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:36-168`); it does not parse MLS framing.
   No live or local run of this invalid-commit scenario is claimed. The PGlite fixture calculates a
   Node SHA-256 and uses `welcome-envelope` (`mls-group-lifecycle.test.mjs:65-67, 116-119`), but the
   local public.sha256 helper is an identity function, not evidence of production PostgreSQL SHA-256
   correctness. If accepted at `epoch = n + 1`, max(e.epoch) would remain advanced
   for the life of the group binding:
   - Honest members remain at local epoch `n`. Incoming and outgoing paths synchronize accepted
     events first (`MlsIncomingMessageProcessor.kt:99-103`, `MlsDeviceLifecycleCoordinator.kt:128`).
     The exact TLS parser rejects the sample bytes (`lifecycle.rs:665-702, 813`); OpenMLS rejects a
     well-framed but invalid commit at `lifecycle.rs:843`. The coordinator returns `false`
     (`MlsDeviceLifecycleCoordinator.kt:688`); catch-up aborts at the coordinator, with the failure
     pinned at `MlsDeviceLifecycleCoordinator.kt:809`; no invalid-commit skip branch exists while companion
     box P04-064 remains open (`MetoChat_E2EE_Remediation_Roadmap.md:1506`).
   - An honest member cannot publish a replacement at `n + 1` because the slot conflict raises
     EM019; a member at `n` cannot construct a valid OpenMLS commit for target epoch `n + 2`.
   - commit_mls_message rejects a fresh application-message ledger row at epoch `n` because its cursor
     is `n + 1`, raising EM020. A direct first-send call to send_mls_message without a matching
     ledger row is rejected by the canonical-ledger trigger with EE031; §4 explains why an existing
     ledger row can satisfy the current trigger too broadly.
   - The incoming processor returns keepSealed when catch-up fails
     (`MlsIncomingMessageProcessor.kt:99-103`), leaving inbound MLS messages sealed.
   - If the attacker supplies valid peer p_key_packages, the migration sets claimed_at = now() on up
     to 64 packages inside a commit no client will merge
     (`20261114144144_mls_group_lifecycle_runtime_hardening.sql:130-151`).

## 4. Two adjacent protocol divergences exposed by the same read

1. **The shipped wire-format policy differs from ADRs 0064 and 0077.** ADR 0064
   (`docs/adr/0064-e2ee-protocol-and-library-selection.md:125-130`) and ADR 0077
   (`docs/adr/0077-mls-as-ds-split-and-commit-ordering.md:68`) choose the pure policy. The ADR
   constant `PURE_CIPHERTEXT_WIRE_FORMAT_POLICY` differs from the shipped setting for group creation and
   Welcome join. The code sets `MIXED_PLAINTEXT_WIRE_FORMAT_POLICY` at
   source lines `operational_policy.rs:99, :111`; its comment at `operational_policy.rs:97-98` says
   *"The DS needs to order and recipients need to bind the public commit to the Welcome; application
   messages remain encrypted regardless of this handshake policy."* The three recipient commit
   paths require PublicMessage (`lifecycle.rs:458, 668, 823, 831`). This does not change §3: SQL has
   zero parsers for opaque commit bytes and no ratchet tree or verified signing keys for
   signature/proposal checks. The pure policy would make DS inspection of encrypted handshakes
   impossible in principle, as well as in this SQL implementation.
2. **ADR 0068's cursor description and the projection-trigger join width differ from the shipped guard.**
   ADR 0068 records the `p_epoch <> coalesce(max(e.epoch) + 1, 1)` check
   (`docs/adr/0068-mls-group-lifecycle-and-admin-authority.md:119-121`); §3 explains why a strictly
   increasing but uninspected `max(e.epoch)` still deadlocks on an unmergeable `max + 1` row. The
   trigger is named require_mls_canonical_ledger_row
   (`20270118130900_mls_projection_ledger_requirement.sql:54-59`). It joins public.messages to the
   MLS ledger table public.mls_messages on the conversation/sender/client key, but does not compare
   any of the canonical group/epoch/transport/digest fields. The send_mls_message RPC
   (`20270118124800_mls_message_attempt_binding.sql:78-411`) does not query the group or event tables.
   If a valid ledger row exists for the same sender/client ID before its public projection is
   inserted, a direct RPC caller can submit a different valid envelope at epoch `m`; the trigger
   still matches only the three IDs. The RPC checks p_mls_epoch against its envelope but does not
   compare those fields with the existing ledger row. Recipients still validate against local group
   state (`receive.rs:510-512`); binding the full canonical tuple in the trigger would remove this
   server-row discrepancy.

## 5. The closing precondition, stated as measurements

The roadmap checkbox at `MetoChat_E2EE_Remediation_Roadmap.md:1444` stays `[ ]` until one migration
and the client/native changes land all five preconditions together:

1. **Introduce an authoritative monotonic per-group commit sequence under the per-group lock**
   (the measured `separate commit sequence columns or parameters across MLS schema` must exceed 0).
   Add a gapless per-group `commit_seq` with `UNIQUE (conversation_id, group_id, commit_seq)` while
   holding a group-row lock. Return it in the acceptance receipt and acknowledgement contract, then
   page the get_mls_group_commit_events RPC by `p_after_seq` in ascending commit-seq order rather than
   epoch.
2. **Record the committer's claimed prior epoch separately from the commit sequence**
   (the measured `claimed prior-epoch columns or parameters across MLS schema` must exceed 0). Persist
   the client claim `claimed_prior_epoch >= 0` beside commit_seq and commit_hash across SQL, the
   receipt/event models, and native preparation. Keep DS MLS framing/signature checks at zero; do not
   assert server-side cryptographic validity.
3. **Eliminate unvalidated server epoch hard-advancement**
   (the measured `winning SQL functions hard-gating on max(mls_group_commit_events.epoch)` must be 0).
   Neither the accept_mls_group_commit RPC nor the commit_mls_message RPC may reject a new commit or
   application message solely because an earlier uninspected row wrote a higher epoch. Bind the
   projection guard to the canonical mls_messages tuple: group ID, epoch, transport, and digest.
4. **Land deterministic first-valid-commit convergence and authorized supersede recovery**
   (the measured `commit supersede or invalid-commit skip paths across SQL and client` must exceed 0;
   companion boxes P04-063 and P04-064). Follow RFC 9750 §5.2.3 and §5.3.2-§5.3.3: for any claimed
   prior epoch `n`, honest members apply the first cryptographically and policy-valid commit in
   strict commit-seq order and skip/supersede invalid or losing candidates without stalling on that
   claim. Bind each Welcome to the winning commit_hash (P04-063) and protect mailbox availability
   against unmergeable-commit package drain.
5. **Reconcile the wire-format decision and prove non-deadlock in automated and owner tests**
   (with P04-066). Either align the policy value with the ADRs or record an explicit owner-approved
   amendment explaining the metadata exposure of MIXED_PLAINTEXT_WIRE_FORMAT_POLICY. Local PostgreSQL
   plus Kotlin/Rust tests must show that an invalid commit at `(seq = k, claimed_prior_epoch = n)`
   leaves members able to order and merge the next candidate at sequence `k + 1` with the same
   claimed prior epoch `n`, then send application messages.

## 6. Corroboration against the deployed Supabase catalog

Five `select`-only catalog reads ran on **2026-11-17** against project ref `wflcfgmqwymgqnuuxwqc`.
They covered information_schema.columns, information_schema.role_table_grants, pg_class,
pg_constraint, pg_policies, and pg_proc.prosrc. Definition lookups used pg_get_constraintdef,
pg_get_triggerdef, and pg_trigger; all five reads made zero writes. The measured deployed shape
agrees with the migrations:

- The group commit-event table has **12** columns and **10** constraints. Its related tables—the
  conversation-group, group-commit-acknowledgement, and message ledgers—have **5**, **7**, and **9**
  columns. All four have RLS enabled, zero policies, and zero table grants to anon/authenticated.
  The reads returned **13** relevant triggers, including zero non-internal event-table triggers.
  The projection guard messages_projection_requires_ledger_row is a BEFORE INSERT trigger on
  public.messages.
- The pattern `(seq|prior_epoch|claimed_epoch|supersed|valid)` matches zero of **97** columns across
  the public.mls% relations. Two unrelated audit sequences are named mls_device_key_history_id_seq
  and mls_device_revocation_audit_id_seq. Four ADR 0077 design tables—mls_commits, mls_proposals,
  mls_welcomes, and mls_group_info—are absent.
- Across all **25** MLS functions, zero contain the terms commit_seq, sequence_no, prior_epoch,
  claimed_epoch, or supersed. Four lock the group row for update:
  - Group creation: `get_or_create_mls_group`.
  - Commit acceptance: `accept_mls_group_commit`.
  - Creator handoff: `handoff_mls_group_creator_before_profile_delete`.
  - Message-ledger commit: `commit_mls_message`.
  Two more lock the event row: `accept_mls_group_commit` and `acknowledge_mls_group_commit`. One
  function inserts into the event table; none update or delete it. Two read max(e.epoch) and raise
  EM020. The acceptance RPC checks sha256(decoded_commit) without MLS inspection; the replay RPC
  orders its windows/results by ascending epoch; the send RPC reads none of the group, event, or
  ledger tables.

## 7. Layer verdicts and what is deliberately not claimed

**Layer status.** `gradle`: not re-run in this session because no JDK/Gradle toolchain is
available. The dated owner JVM result in `docs/qa/e2ee-owner-handoff.md:16214`
(`AUDIT-398`, 2026-11-17) was `TOTAL 584 tests 0 failed 0 errors 0 skipped (76 classes)`. It
included `MlsDeviceLifecycleCoordinatorCatchUpTest` (**3** tests for cursor start, page advance, and
stall refusal) and `MlsRemoteRejectionTest` (**5** tests); neither class covers a DS-ordered invalid
commit or separate sequence/claimed-prior-epoch cursors. `cargo`: not re-run because no Rust toolchain
is on `PATH`; the last dated owner result was `36 passed; 0 failed` across **36** `#[test]` functions
in `native/mls-core/src`, none testing sequence fields, prior-epoch separation, or invalid-commit
supersede. `unit-test`: `Ran 1317 tests`, OK: 1253 prior tests plus this gate's **64** mutation
cases. `device`: not run; the last owner environment had `adb: no devices/emulators found`. The builder also reported
a DeviceException: `com.android.builder.testing.api.DeviceException: No connected devices!`.
The verdict is `probe`: not run; no invalid
commit row was written to live project `wflcfgmqwymgqnuuxwqc` (which would deadlock the group under
§3). The inspected but unexecuted PGlite suites include `tools/mls-group-lifecycle-tests` and
the `tools/p03-041-tests` through `tools/p03-044-tests` directories, plus `tools/p03-097-tests`.

**What is deliberately not claimed.** P04-014 is not closed or satisfied; it remains `[ ]` open on
purpose. No claim is made that an attacker or the Delivery Service can force an honest client to
*merge* a forged commit or decrypt an epoch without its verified commit. OpenMLS and
StagedMlsStorageBackend prevent invalid merges; §3 records the liveness deadlock caused by treating
an uninspected `epoch` as authoritative. This page neither claims an application-message plaintext
leak from the shipped `MIXED_PLAINTEXT_WIRE_FORMAT_POLICY` nor resolves ADR 0064's handshake
wire-format conflict. No claim is made that P04-015, P04-029, P04-058 through P04-067, or any fresh
gradle, cargo, device, or live-write probe is closed by this record; §6's select-only catalog read
speaks only to 2026-11-17.
