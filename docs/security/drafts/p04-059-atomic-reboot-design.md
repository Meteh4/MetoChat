# P04-059 atomic reboot — design work in progress

**Status: analysis and requirements, not an approved protocol or deployable migration.** Reboot
and readd remain disabled. Do not execute the rejected SQL in `p04-059-group-id-rotation-rejected.md`.
The design below does not claim a secure implementation, a live test, or a selected authority
policy. The DS orders opaque bytes; it cannot verify MLS validity, UI consent or a device's view.

## Source-derived blockers

1. `supabase/migrations/20270118131700_mls_group_commit_sequence.sql` locks the current group row,
   accepts only its current `group_id`, allocates sequence within that group and claims KeyPackages
   in the same transaction. A separate rotation followed by acceptance is not atomic. An exception
   after a standalone rotation can leave the current binding changed with no accepted reboot event.
2. The same migration's `get_mls_group_commit_events` filters by conversation, prior epoch and
   sequence, **not group ID**, and orders by `commit_seq`. Resetting sequence for a new group causes
   duplicate cursors and can conceal the new epoch when an old client's prior-epoch filter is high.
   Recipient catch-up and pending-ack lookup in `MlsDeviceLifecycleCoordinator.kt` use that API;
   simply adding a generation table or globally increasing a sequence does not by itself solve both
   cursor and epoch compatibility.
3. `MlsNativeOutgoingProcessor.pending_group_commits` is a process-local `HashMap` (`send.rs`).
   `PendingGroupCommit` and `StagedMlsStorageBackend` contain the staged OpenMLS group and writes;
   staged rows include private key material (`lifecycle.rs`, `receive.rs`). A restart loses that
   process-local candidate. A durable SQL receipt or operation ID alone cannot reconstruct it.
4. A transport failure can be an **unknown outcome**: the DS may have committed before its response
   was lost. Previously `MlsForkRecovery.kt` discarded staging for every failed accept call. A new
   conservative in-flight marker and uncertain-result handling avoid that discard and block retry,
   but do not persist the native candidate or provide reconciliation. A process restart still loses
   staging, and the barrier can block even after a crash before submission. A local flush failure
   after acceptance also lacks a fork-recovery retry journal. Do not infer safe end-to-end readd from
   fake-DS host tests; the owner reported a successful focused JVM run (AUDIT-437), but the
   pasted output did not include a checkout SHA or test count. Readd has since been disabled before
   reservation and direct entry (AUDIT-438); this does not repair prior ambiguous operations.
5. `ProtectedMlsForkSuspicionStore.isStorable()` rejects an empty divergent set even though
   `MlsForkRecoveryPlanner` maps an empty set to reboot. Current comparison-generated divergent
   peers and a future explicitly unknown set must not be conflated; define how an authenticated
   unknown-set suspicion is represented, persisted and surfaced before enabling that path.
6. The prior draft's backfill misses groups created later; it also retains the previous group's
   leaf count, assumes a globally permanent group-ID tombstone despite delete cascades, and grants
   any active participant device a destructive switch without resolving policy. See the rejected
   draft for details. Current `prepare_fork_reboot` checks its provided KeyPackages against the old
   native group membership, but this is not a proof that a DS-provided directory is complete.

## Local execution witness — existing replay and historical foreign keys (AUDIT-467)

`tools/mls-group-lifecycle-tests` replays eight listed migrations, including both echo migrations, in
an isolated PGlite fixture with simplified auth/device tables and fixture crypto helpers. The ordinary
accept RPC returns the original exact receipt on the same request, but checks current membership,
active sender device and current group binding **before** its hash-keyed replay lookup. The fixture
observed EE007 after membership removal, EE025 after sender revocation, and EM017 after a hypothetical
binding change, even for the exact old request. Altering the KeyPackage list under the same hash
produced a conflict. This is not a general replay authority after rotation or revocation, nor a native
candidate journal.

Existing commit history references `mls_conversation_groups.group_id`; the echo table independently
references the same group ID. With local history and an echo, an ordinary binding update failed
with SQLSTATE 23503 at the history FK, then at the echo FK when only the history FK was temporarily
removed. To examine other hazards, the fixture temporarily removes **both** FKs inside a transaction,
changes the binding and submits a synthetic first new-group event. That deliberately weakened,
rollback-only test is not a migration or recommended transition. It observed duplicate sequence 1
across old/new group, the new row hidden independently by an old sequence cursor or old prior-epoch
cursor, and an old-group echo read refused after the hypothetical switch. A deliberately invalid
follow-up accept rolled back to a savepoint left the new binding with no event inside the transaction;
the previous leaf count was also carried over before and after a zero-package synthetic acceptance.
This demonstrates a potential split-operation gap and stale accounting, not a concurrent race or the
correct MLS leaf count. Full rollback restored both FKs, the old receipt and the old echo. A redesign must preserve historical event and echo referential
integrity and define authorized historical echo access rather than dropping constraints.

This single-connection fixture does not demonstrate real Supabase deployment, concurrency, complete
RLS behavior, authentic MLS/echo cryptography, durable client state or crash recovery. The rejected
rotation SQL was not executed, and no live Supabase mutation occurred. Readd and reboot remain disabled.

## Isolated exact-receipt lookup prototype (AUDIT-477)

`tools/mls-group-lifecycle-tests/p04-059-receipt-lookup-draft.sql` is executed only by the local
PGlite fixture, after the existing eight migrations. It adds a **draft-only** read function for
ordinary accepted Commits; it is not in `supabase/migrations`, is not wired to the app, and has not
been deployed. It returns the stored receipt only after current participation and active sender-ID
checks and a stored-field match on conversation/group, sender account/device field, epoch/prior epoch,
supersede pointer, serialized Commit/hash, Welcome and ordered KeyPackages. Hash case and null/empty
package arrays are normalized, and the caller must supply the prior epoch even for older submissions
that omitted it. A changed request or
missing row returns no receipt. The local fixture observed exact retrieval, changed-field misses,
anonymous and cross-account denial, revocation/removal denial, a rolled-back accept disappearing,
and historical lookup after a *rollback-only* hypothetical binding change. The latter does not
remove or override real foreign keys and is not a rotation implementation.

**Security and liveness limits:** the device ID is an untrusted caller-supplied string, not proof
of which installation called; a second session of the same account can assert the same active ID.
Current membership and active-device prerequisites also prevent recovery after revocation/removal;
choosing a different policy requires explicit authorization review. A missing result is **unknown**,
not permission to retry or discard: a DS accept could still commit concurrently, and this fixture
uses one connection. The lookup cannot recover a lost native candidate or partial provider flush,
resolve incident state, prove roster correctness, authenticate an MLS Commit, or safely reboot.
The draft is a bounded experiment, not an idempotency/atomic-generation RPC or production evidence.

## Proposed implementation contract — all must hold together

### Server transaction and recovery receipt

- Introduce a dedicated versioned reboot operation, not a free-standing switch. While holding the
  conversation's group lock, authorize the caller using an explicitly reviewed policy, compare the
  expected old group, validate bounds and the exact request identity, claim the selected KeyPackages,
  insert the immutable new-generation event and its Welcome, establish a new group's leaf count,
  and switch the current binding **in the same database transaction**. Any failure must roll back
  the package claims, event and binding together. No historical event or echo is relabelled.
- Define an operation/idempotency key scoped to the authorized conversation/device and bound to the
  full immutable request (including old/new IDs, hash, epoch, Welcome, package identities and
  security-relevant metadata). A replay of the exact accepted operation must return the same receipt
  even after the binding changed; same key with different fields must fail. Confirm the authorized
  replay/read path is available after role and device changes without leaking another device's data.
- Serialize concurrent ordinary commits, new group creation and competing reboots under a common,
  specified lock order; test the actual PostgreSQL behavior, including uniqueness conflicts, aborts
  and deletions. Backfill and initial creation must insert any needed generation record atomically.
  Explicitly choose ID reuse/retention semantics when a conversation is deleted; do not claim
  forever-unique IDs if the tombstone is cascade-deleted.
- Server authorization is not equivalent to proof of user confirmation or MLS validation. Specify
  who may reboot and how the client proves local user action; never trust a client boolean as proof.
  Re-evaluate policy against ADR 0077, ADR 0078 and membership policy before exposing an RPC.

### Client durable state and unknown outcomes

- Before submitting any potentially accepting request, durably persist enough **protected,
  authenticated native state** to recover the exact staged candidate across process death, not just
  its public commit or operation ID. Define atomic persistence and replay with the MLS provider,
  owner/device binding, deletion/tombstone behavior, concurrency, size bounds, corruption handling,
  retention and secure erasure. Never log, put in ordinary preferences, upload to Supabase, or export
  private staged OpenMLS bytes as diagnostic evidence. Verify that the selected storage API really
  provides the required crash-atomic semantics; an in-memory cache is not such a journal.
- Reserve the bounded attempt durably before starting the helper, and reconcile the **same**
  operation after a crash or ambiguous network response without spending a new attempt or preparing
  another candidate. A receipt must match the exact submitted operation and authenticated local
  candidate. A definite server rejection and an unknown outcome are separate states: do not discard
  on an ambiguous response. Local merge/flush must be retryable or recoverable and remain blocked
  on uncertainty. Cover partial provider writes and restart, not merely an in-process retry.
- Resolve the fork verdict only after receipt verification and durable local commit, then arrange
  the exact accepted-event echo and recipient acknowledgements. An echo failure must not silently
  claim every device converged. The existing executor's success and best-effort echo behavior need
  redesign and tests; publishing echo is not proof of delivery to all peers.

### Generation-aware recipient transition

- Define an explicit, authenticated generation transition and a cursor bound to its generation;
  recipients must discover the new ID and the winning Welcome without treating the old epoch/sequence
  as belonging to the new generation. Preserve old-event access and pending acknowledgements without
  exposing Welcome bytes to nonrecipients. Verify the Welcome and pinned sender/roster before local
  commit; no automatic external rejoin. Handle devices offline across one or multiple rotations.
- Old clients currently call the conversation-scoped RPC and understand neither generation cursors
  nor reboot transitions. Define a capability/version gate or another fail-closed compatibility path
  **before** a rotation is possible; a metadata flag that old clients ignore is not a gate. An old
  client must not report catch-up success or continue sending under a stale binding. Define a safe
  rollback/roll-forward policy; rolling back DDL cannot undo committed events or MLS state.

## Minimum validation matrix before enabling reboot

- Real PostgreSQL integration tests in an isolated, explicitly authorized test environment: new and
  existing group initialization; successful exact replay; same-key payload conflicts; invalid and
  unauthorized callers; claimed-package conflicts; failure injection after every transaction step;
  concurrent commits/reboots; deleting conversations; ACL/RLS and history preservation.
- Client/native tests: process termination before submission, after database commit before receipt,
  after receipt before local flush, during partial flush, and after flush before local marker/echo;
  replay same operation without duplicate event or attempt; rejection vs unknown; storage locked,
  corrupt or wrong owner; exhausted attempts; unknown-set handling; no plaintext leakage.
- Two-device and offline-device tests: both generation transition and Welcome binding, old cursor
  and old-client refusal, skipped or out-of-order pages, stale acknowledgements, history remains
  read-only, context extensions and roster preserved, and no silent external rejoin. Owner-controlled
  P04-061 evidence remains outside the Git tree. Two devices are sufficient for that box; unrelated
  three-device cases remain blocked until a third physical device is available.
- Static gate and mutation tests should detect a removed preflight, transaction boundary, idempotency
  checks and compatibility guard; they supplement, not replace, actual database and device tests.

## Open design decisions

Choose the secure staged-state persistence mechanism and its atomicity, client compatibility/version
policy, server authorization, stable receipt identifier and replay authorization after device changes,
ID retention on deletion, and generation cursor format. The guard in `MlsForkRecovery.kt` stays closed
until these are implemented and validated. No migration, database writes or device run are implied by
this document.


## Ordinary accepted flush: fail-closed refinement (AUDIT-469)

The ordinary lifecycle now interprets a legacy Boolean `false` native group flush as **Unknown**,
retains the exact receipt/candidate and keeps its per-coordinator quarantine rather than assuming a
safe retry. The typed `NotStarted` path requires proof no native call/provider mutation began; only
fakes currently use it. A local debug snapshot/count does not return a purported ready value while
this quarantine is active. This narrows same-instance replay risk at the cost of availability; it does
not survive process death, prevent other native callers or reconstruct protected staged state. A full
P04-059 protocol still needs durable recovery and transaction validation.
