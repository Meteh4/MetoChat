# What one MLS state advance durably commits — and the window where a torn flush only blocks

**Box:** P04-007 — **left open on purpose on 2026-11-17; this page does not tick it.** The Rust callback correction was checked successfully; the atomic host batch is still not wired end to end. The
batch described in §5 exists in Rust; user-supplied `cargo check --all-targets` runs completed successfully in **2.37s** and **0.46s**, each with zero errors and four `dead_code` warnings. Those warnings are not failures. That verifies compilation of the callback correction at those points, not atomic host acceptance: the figure `durable transactions wrapped around one staged flush=0` reflects that the only Kotlin `applyBatch` implementation is still unreachable.

The other half is missing and the gate names it: the UniFFI foreign callback interface remains the six
primitive methods; the generated Kotlin binding has no `commitBatch` callback. A foreign callback trait cannot
define a default method body. `ForeignMlsStorageBackend` therefore inherits the generic Rust
`MlsStorageBackend::commit_batch` replay default, which calls those six callbacks one at a time. The Android host
opens a transaction per primitive. `MlsStoragePrimitives.applyBatch` — the method that opens the single
`transactions.write` — is defined and **called from nowhere**.

The owner's earlier `cargo check --all-targets` exposed why the attempted callback was not viable: UniFFI rejected the
default method implementation at `storage.rs:204`. That method was removed from the foreign interface rather
than weakening the boundary or pretending it was atomic. The owner subsequently reported a successful check in
**2.37s**, with four `dead_code` warnings and zero errors; the warnings are not failures. The box remains open: the
current Rust side can stage a batch but its foreign adapter replays it per key; the Kotlin atomic method is still
unreachable.

**What ends this state.** Provide a UniFFI-supported batch callback with exported mutation/result types (without a
default body), regenerate the Kotlin binding, and implement the host callback so it applies every mutation plus
the fence writes in one `transactions.write`. Then rerun `cargo check --all-targets` and the focused Gradle tests
for `MlsStoragePrimitives` and `applyBatch`. Only after the generated binding has a real caller and those builds
pass do the binding and uncompiled-change notes come out. The gate pins that seam rather than treating a Rust-side
batch as end-to-end atomicity. The title's demand
is fully in the tree: group state, pending proposals, and staged commits all persist through the
encrypted MLS storage provider (§1, §2, §4). The acceptance clause is not. *"state and consumed-proposal
markers commit atomically"* holds of the app rows (one Room transaction, §3) and of the in-memory staged
view (§2), but not of durable storage — the flush that writes them is a loop of individually committed
host calls (§5), and what closes that window is recovery refusing, not a transaction rolling back.
**Owned by:** `native/mls-core` (the provider, the staged view, the fence) and `core/data`'s `e2ee`
package (the atomic-commit coordinator and the crash journal). **Guarded by:**
`tools/verify-mls-group-state-persistence-and-staged-flush.py`, which re-derives every number on this
page from the files it cites — including the two that say something is absent — and keeps the checkbox
open while a flush still commits per key.

MEASURED: operations the storage trait answers between OpenMLS and durable storage=7; individual backend
mutation calls issued by the provider implementation=38; labels the provider serializes under=18;
proposal-queue functions on the provider=5; production flush sites pushing a staged view into the
host=6; parts of the receive commit that share one Room transaction=4; parts of the outgoing commit that
share one transaction=2; durable transactions wrapped around one staged flush=0; savepoint or
begin-transaction tokens in the four files a flush crosses=0

## 1. The provider surface: seven operations, and one of them takes a batch

| # | Fact | Site |
|---|------|------|
| 1 | the generic `MlsStorageBackend` has six primitives plus the `commit_batch` default; the UniFFI `MlsStorageBackendBridge` exposes only the six primitives | `native/mls-core/src/storage.rs:31-83,156-189` |
| 2 | the `StorageProvider` impl issues **38** separate `self.write`/`append`/`delete`/`delete_list` calls | `storage.rs:349-966` |
| 3 | **18** labels: `Tree`, `GroupContext`, `EpochSecrets`, `MessageSecrets`, `QueuedProposal`, `ProposalQueueRefs`, … | `storage.rs:315-332` |
| 4 | the adapter "owns no database, file, memory, or plaintext fallback" | `storage.rs:6` |
| 5 | the Kotlin side is six thin overrides over the primitives | `AndroidMlsProviderStateReaderFactory.kt:237-361` |

The foreign callback crossing from Rust into the phone's store remains exactly six methods, and the file itself
explains why it is synchronous: "because OpenMLS's `StorageProvider` trait is synchronous" (`storage.rs:31`) —
with "the host remains responsible for entering the same authenticated Room transaction domain used by messages
and the outbox" (`:7`). The generic Rust trait adds a seventh operation, `commit_batch`, but its default replays
each mutation through the six primitives. The provider's 38 mutation calls therefore still become one backend
round trip per record (`write_tree`, `write_context`, `write_confirmation_tag`, message secrets, epoch key pairs);
the 18 labels mean "the group state" is not one row to commit but that many keys. Because there is no alternate
store (row 4), atomicity must come from the host transaction. The Android bridge is exactly what its doc says —
the "owner/device-bound implementation of all six OpenMLS storage primitives" (`:237`) — and each override is
a `runBlocking` (`:205`, `:389`) into one primitives call, with no ambient transaction around the caller's sequence.

## 2. The staged view: one OpenMLS operation's worth of atomicity, in memory

`StagedMlsStorageBackend` (`native/mls-core/src/receive.rs:634-640`) is the tree's answer to
"one operation, many records": *reads are loaded lazily from the authenticated host; all writes are
retained until `flush()`*. Its cache is one `BTreeMap` of `(kind, label, key)` rows (`:647`) plus a
`dirty` set of touched logical keys (`:650`), and its `Drop` (`:653-672`) zeroizes every owned buffer
because the map holds decrypted OpenMLS state and private keys while it lives. Reads inside the
operation see the buffer, so a multi-record advance — tree, context, confirmation tag, proposal queue —
behaves like a transaction *while it is in memory*. `state_digest()` (`:738`) hashes the whole projected
view; that hash is what the fence marker (§5) carries and what the journal stores as
`post_state_digest`.

Six production sites flush a buffer into the host: four lifecycle paths (`lifecycle.rs:325`,
`:853`, `:1171`, `:1495`) and the two fenced application-message commit paths (`receive.rs:387`,
`send.rs:1329`). The staged-construction scanner reports nine matches and the direct-construction
scanner twelve; these are source-pattern counts, not proof of durable transaction boundaries. For
example, application-message preparation constructs staged providers (`receive.rs:494`, `send.rs:1162`),
while receive maintenance constructs a provider over the bare host (`receive.rs:413`, `:452`).

## 3. What does commit atomically: the app-side parts, one Room transaction

The coordinator is `MlsAtomicCommitCoordinator`
(`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsAtomicCommit.kt:281`), and its
unit of work is an `MlsAtomicCommitPart` (`:12-19`):
`GroupState`, `CanonicalMessage`, `DedupeMarker`, `Outbox`, `Journal`. The receive path
(`commitInsideAdmission`, `:551-590`) opens **one** `transactions.write { }` (`:558`) and does four
things inside it: replaces the serialized group state through `store.writeGroupState`, which reaches
`MlsStoragePrimitives.writeWithinTransaction` via `MlsGroupStateStorage.kt:106-110` and
`RoomMlsAtomicCommitStore.kt:32`; inserts the canonical event row; inserts the dedupe marker; and
removes the journal entry (`:568-576`). A part that returns a refusal raises `AtomicCommitAbort`
(`:591-599`) and the whole scope rolls back; the WAL-hygiene checkpoint runs only after the commit lands
(`:581-585`). The outgoing path (`commitOutgoing`, `:330`) holds **two** parts in one transaction
(`:393-398`) — the group state and the sealed retry payload — because "a refusal or a Room exception
therefore rolls back both effects" (`:327-328`). The provider-backed receive variant
(`commitProviderBackedInsideAdmission`, `:492-506`) carries three (canonical, dedupe, journal removal),
and its own comment says where the state went instead: *"The native provider has already persisted the
complete mutation."*

The nested-transaction refusal is stated, coded, and tested. `MlsStoragePrimitives.kt:160-164` says
calling the plain `write` from inside a larger commit "would open a nested Room transaction and could
allow group state to commit independently of the canonical event and dedupe rows";
`RoomMlsAtomicCommitStore.kt:15` — the class this box's title could stop at — says it "never opens
another transaction"; and `RoomMlsAtomicCommitStoreTest.kt:130` asserts `writes == 1` with the message
"the group-state writer must not open a nested transaction". Outside that scope, each of the four
mutating primitives — `write` (`:149`), `append` (`:204`), `delete` (`:216`), `deleteList` (`:233`) —
opens its own `transactions.write { }`. The interface contract underneath is one line wide: DAO calls
made inside a `write` "join the transaction"
(`core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/LocalTransactions.kt:13-36`,
whose Room implementation is `database.withWriteTransaction`).

## 4. Pending proposals: queued, listed, removed — two calls each way

The proposal queue is not a table; it is two labels on the provider. `queue_proposal` (`storage.rs:352`)
writes the serialized proposal under `QueuedProposal` (`:365`) and appends its ref under
`ProposalQueueRefs` (`:370`) — two backend calls. `remove_proposal` — the *consumed-proposal marker* of
the acceptance clause — deletes the ref from the list with an authenticated item deletion (`:963`), then
hard-deletes the proposal row (`:965`): two more. `clear_proposal_queue` (`:845`) reads the ref list and
deletes one proposal at a time before dropping the list itself (`:856-860`). Five queue functions
(`:352`, `:450`, `:460`, `:845`, `:953`), each compiled onto §1's six operations.

Through a staged provider (§2) the two removals land in the same dirty-key set as the tree and context
writes, so state and proposal markers flush in one ordered pass — the strongest true statement this tree
supports about the acceptance clause. Through a direct provider (§2, seven sites) each removal is its own
durable transaction, twice over: a crash between `:963` and `:965` leaves a ref with no proposal row,
and `queued_proposals` refuses on exactly that (`:479` — `MissingRequiredValue`), so the group stalls
rather than proceeding on a half-removed queue. Stalled and correct is the tree's standard answer; it is
not the same thing as atomic.

## 5. The fence: what a torn flush becomes — and it is not a rollback

`commit_staged` is the flush's transactional substitute. Before touching the durable rows it writes an
in-progress fence — `fence_marker(1, post_digest)`, the digest of the projected staged view —
(`receive.rs:378-384`), then calls `flush()` (`:387`), then rewrites the fence with the post-marker
(`:389-390`); the outgoing direction repeats the sequence around its own flush (`send.rs:1317-1339`).
Neither the fence writes nor the flush's per-key calls share a transaction: the durable step is two
fence writes plus two host calls per dirty key (delete, then a write or one append per list row —
`receive.rs:760-807`), every one committed on its own, and across `storage.rs`, `receive.rs`,
`MlsStoragePrimitives.kt`, and the Android factory there are **0** occurrences of `savepoint`,
`BEGIN IMMEDIATE`, or `beginTransaction`. What stands in place of a rollback is the crash journal
(`MlsCommitJournal.kt:164-180`), but it does not serialize independent processes or make flush atomic.
On startup the coordinator compares the authenticated provider digest with the journal. A PREPARED
pre-state now leaves the journal blocked (`MlsCommitJournal.kt:324-327`): another instance might still
be about to apply it. A matching post-state also blocks (`MlsCommitJournal.kt:330-334`); neither
observation proves exclusive ownership. Divergent or unavailable states remain blocked as well.
When a partial flush exposes the in-progress marker, the journal remains blocked; no global guarantee
is made for callbacks still in flight, older clients or other instances. `MlsCommitJournalTest` now
contains 11 source cases, including a fake interleaving where recovery observes pre-state while another
provider call is suspended (`:73-105`), and
`restart_fence_rejects_in_progress_and_unknown_markers` (`receive.rs:1068`) pins the native half of the
same boundary. The journal, for its part, never stores state: its payload is "enough to repair
application rows, but not enough to decrypt a message", and it "never creates or writes a second MLS
state snapshot" (`MlsCommitJournal.kt:23-28`); `RoomMlsCommitJournalStore.kt` opens 0 transactions of
its own, because its row deletion belongs to the commit in §3.

**What closes the box.** One measured fact, not a campaign: a UniFFI-supported required callback must carry the
whole mutation batch, and the host must apply it plus the fence writes in one transaction. The shape already exists
for exactly one caller (`MlsStoragePrimitives.kt:165`, `writeWithinTransaction`), but the six-primitive bridge has
never used it. Re-measure; the last two zeroes above flip; the tick can then ride on them. Until then, leaving this
box open is the measurement, like P04-004's — not a verdict on the code's recovery design, which §5 shows is
deliberately block-instead-of-guess.

## 6. Layer verdicts and measured absences

**Read from the tree.** Every figure here is a checkout fact. No live database read was made for this
box, and none could stand in for it: the box is about the client's Room store and the native buffer in
front of it, and a `select`-only catalog sees neither. The deployed Supabase schema is relevant to this
box at exactly zero points.

**Layer status.** `gradle`: ran on 2026-11-17 on the owner's machine; `bash scripts/selftest` →
**BUILD SUCCESSFUL** at every step and `TOTAL 584 tests, 0 failed, 0 errors, 0 skipped (76 classes)`,
recorded in `docs/qa/e2ee-owner-handoff.md` (AUDIT-398) and read from JUnit XML. The classes closest to
this box, same batch, all `0 failed`: `MlsAtomicCommitTest 30`, `RoomMlsAtomicCommitStoreTest 5`,
`RoomMlsCommitJournalStoreTest 4`, `MlsStoragePrimitivesTest 12`, `MlsGroupStateDeletionTest 11`;
`MlsCommitJournalTest` contains 10 recovery source cases, including the in-flight interleaving §5 notes. **None of them executes a real partial flush
under process death** — the divergent-state case is a faked digest, and the probe that could make it
real is unrun. `cargo`: **initial check FAILED 2026-11-17 (1 error)** because UniFFI does not allow a default implementation
on the foreign callback trait (`storage.rs:204`). The attempted callback was removed; `ForeignMlsStorageBackend`
now inherits the generic trait's replay default. The user then reported successful `cargo check --all-targets` runs on
2026-11-17 in **2.37s** and **0.46s**, each with zero errors and four `dead_code` warnings. The warnings are not failures. This verifies
the correction at those points; it does not verify atomic host batching, nor the later P04-068 self-update edits. The user subsequently reported `native/mls-core/validate.sh` **passed** on 2026-11-17: Rust formatting passed; Cargo reported `test result: ok. 37 passed; 0 failed` (that run predates the self-update regression test; the current Rust source census is **66** `#[test]` functions); default build and default/bindgen feature audits passed, and UniFFI Kotlin binding generation completed. Four `dead_code` warnings were emitted by the build and are not failures; optional ktlint auto-formatting was unavailable (warning only). That historical run does not validate the new source or atomic host acceptance. Of `storage.rs`'s 4 unit tests exactly **1** names the queue
(`proposal_queue_uses_authenticated_item_deletion_and_hard_deletes_proposal`) and pins the call sequence, not durable
atomicity; of `receive.rs`'s 5 exactly **1** (`restart_fence_rejects_in_progress_and_unknown_markers`) touches §5's
fence. So `37 passed` does not certify the flush boundary. `unit-test`: ran on 2026-11-17 —
`python3 -m unittest discover -s tools -p 'test_*.py'` → `Ran 946 tests`, OK, which counts this
gate's own cases inside the run that shows them passing rather than asserting them beside it. `device`:
none — the experiment this box would want is a kill between the first and last host call of
`receive.rs:387`'s flush on real hardware, timed so the provider is provably mid-loop; nothing in this
checkout observes it. `probe`: present, not run — `MlsReceiveProcessDeathProbe.kt` writes a real
owner/device journal row and a real protected fence record and lets a debug Activity kill the process
"because a random `am force-stop` cannot prove which commit boundary was interrupted" (`:22-25`); no
recorded run of it exists in this repository, and §5 says what one would settle.

**What is deliberately not claimed.** No claim that a staged flush commits atomically — §2 and §5 count
the transactions it actually is. No claim that the fence rolls a torn flush back — it blocks, and the
blocked state is itself measured (`ProviderStateDiverged`). No claim that anything in the box's title is
missing: persistence through the encrypted provider is implemented for all three nouns it names; what
this page withholds the tick for is the acceptance clause's adverb. No claim that a build passed as of
this writing: the `gradle` and `cargo` verdicts above are dated quotes of recorded runs, and no gate here
asserts them.

### AUDIT-479 — batch refusal rollback correction

The previously unwired `MlsStoragePrimitives.applyBatch` could return an authentication refusal from
inside `transactions.write` after earlier mutations; a normal return commits the transaction. It now
throws an internal abort inside the write block and translates that specific abort to `Refused` only
after the transaction exits. It also checkpoints successful replacement writes and avoids sealing a
`DeleteItem` comparison value. Other exceptions and cancellation propagate; a checkpoint exception
occurs **after** commit and does not prove rollback. The new source tests cover rollback after a
refusal, ordering, cancellation, pre-transaction vault refusal, a DAO exception and a post-commit
checkpoint error. A local Kotlin 2.4.21/JVM harness ran the six checked-in test bodies against the
actual primitive with fake protected storage, DAO and transaction semantics; the prior implementation
failed the rollback test as a negative control. This is not real Room, vault, process-death or native
integration evidence. The native callback still does not call `applyBatch`; P04-007 remains open.

### Receive same-processor guard (AUDIT-481)

A receive-side flush may partially mutate the host before a callback returns an error. Previously,
its retained native operation could be committed again or discarded; discard wrote the old pre-fence
back even after partial mutation. The native source now marks the operation before the first commit
callback and refuses same-processor retry and discard after an attempted commit fails, retaining the
group reservation. A successful commit releases it; unstarted discard has the additional checks
described in AUDIT-484. This is a conservative availability trade-off, including for errors that actually occurred before any host write. It is not
an atomic flush, durable native candidate, cross-processor lock or restart guarantee. In particular,
startup recovery's pre-state observation does not by itself exclude another in-flight operation.

Two checked-in Rust test bodies exercised the actual relevant source methods, staged flush and
foreign replay in a temporary extracted-source harness, with a fake callback that deletes before
reporting failure. A newer, non-pinned Rust compiler ran that harness; the hash and OpenMLS admission
were test doubles. The previous source failed the retry and discard assertions in negative controls.
The full Rust crate and pinned toolchain validation were **not** run, and Android/iOS binaries were
not rebuilt. Until those binaries are rebuilt and integrated, this source guard does not protect
shipped applications. It does not justify enabling P04-059 recovery or closing P04-007.

### Outgoing same-processor guard (AUDIT-482)

The native application-message sender had the same uncertain-outcome hazard as the receive path:
a host delete could land before its callback reported failure, after which retry replayed the staged
flush and discard could write the pre-fence over partial provider state. The source now marks the
candidate before its first commit callback and refuses retry or discard after an attempted failure,
while retaining the group reservation. A successful commit releases it; unstarted discard has the
additional checks described in AUDIT-484.
Even a genuine pre-write failure may therefore block the group for that processor's lifetime.

The existing exact status-2 fence confirmation is unchanged: the managed sender may attempt that
check after a failure and regard a matching result as confirmed, including when the final marker was
written but the callback response was lost. This check is not a cross-process or crash-safe proof.
The source guard does not release a retained native reservation on confirmation, so this route can
leave subsequent same-processor work blocked. It does not protect a recreated processor, another
instance, a database rollback, old binaries or already-started work. It cannot establish atomicity.

Two checked-in Rust test bodies ran in an extracted-source harness with the real outgoing commit,
discard, confirmation, staged flush and foreign replay methods and a fake host that deletes before
refusing. Hash and external cryptography were test doubles; the compiler was Rust 1.99.0, not the
pinned 1.91.0. Previous outgoing methods failed retry and discard negative controls. The complete
crate, real native/Room integration and platform binaries were not built or run; the source guard
has no effect in deployed binaries until those are rebuilt. P04-007 and P04-059 remain open.

### Unproven receive pre-state (AUDIT-483)

A PREPARED journal and an authenticated pre-state are only point-in-time observations. A second
process can read them while the first process is paused between journal preparation and provider
apply. The old recovery path deleted the journal and declared rollback in that window; the first
process could then resume its write without the journal. Recovery now keeps the row and returns
`ProviderPreStateUnproven`, so startup receive admission stays blocked instead of declaring Ready.
The PROVIDER_APPLIED/pre-state mismatch retains its separate blocked reason. The post-state repair
path was unchanged by AUDIT-483; AUDIT-485 below later disabled it for the same ownership gap.

This deliberately reduces availability: if the original process really died before applying, there
is no implemented proof of exclusive ownership or safe release, so the journal and startup receive
gate may remain blocked indefinitely. A foreground writer that is still alive can finish its own
operation; there is no general operator repair or automatic release for a truly abandoned journal. This
change does not prevent an existing in-flight provider call, serialize separate processes, stabilize
post-state checks, or stop old clients. Other cross-process races and the non-atomic native flush
remain open; this is not a crash-safe recovery protocol.

Six checked-in Kotlin test bodies were compiled against the actual journal coordinator and extracted
startup admission class in a temporary standalone JVM harness. They include a controlled suspended
writer interleaving and verify blocked admission, repeat recovery, post-state and divergent outcomes.
The database, transaction, provider and atomic commit were fakes; real Room, native callbacks,
process death, concurrent processes and the full Gradle suite were not run. The previous coordinator
failed the pre-state, interleaving and startup negative controls. P04-007 and P04-059 remain open.

### Unstarted discard and stale pre-fences (AUDIT-484)

Receive and outgoing preparation already write their status-0 pre-fence before returning a candidate.
Previously, an unstarted discard wrote that marker again without checking whether another processor
had changed it, potentially replacing a newer in-progress or committed fence with stale pre-state.
Both paths now do **no host write** on discard. They check for a tombstone and compare the current
marker to the candidate's exact, well-formed status-0 marker; mismatch, absence, read failure, or a
tombstone returns an error and retains the pending candidate and same-instance group reservation.
A matching observation releases the local candidate without changing the protected row. This is an
availability trade-off: an unresolved mismatch can keep the local group reserved indefinitely.

The checks are point-in-time reads, not a conditional transaction or ownership proof. A competing
writer can run immediately after a check, produce an identical marker (ABA), or race the tombstone;
prepare and commit still write markers without cross-instance compare-and-exchange. The fix prevents
this particular stale *discard write* but does not fence other writers, stabilize provider state,
prove safe journal deletion, protect old binaries, or make the flush atomic. Readd/reboot remain
disabled and P04-007/059 remain open.

Two existing checked-in test bodies now exercise a newer in-progress marker, a missing marker,
tombstoning, successful unstarted discard without a host write, and successful commit. They passed
in extracted-source Rust 1.99 harnesses with fake storage and hash; old discard methods failed the
newer-marker and matching-marker/no-write negative controls. Neither full pinned Rust 1.91, real Room/vault/native integration,
concurrent processes, process death nor platform binaries were run. Source changes have no effect
in deployed binaries until rebuilt and integrated.

### Unproven receive post-state (AUDIT-485)

A matching status-2 provider marker is also only a point-in-time observation. The original receive
writer may have persisted that marker but still be suspended inside the callback, before recording
PROVIDER_APPLIED and completing its app transaction. A second recovery instance previously wrote the
canonical event and dedupe marker and deleted that writer's journal in this window. On resumption,
the original writer could no longer mark its journal and release its plaintext. A later writer could
also change provider state after the recovery read; a second read would not establish exclusive
ownership. Neither the startup mutex nor the group-operation admission serializes other instances.

For either valid journal phase, a matching post-state now returns `ProviderPostStateUnproven`
without app repair or journal deletion. Foreground processing after its own successful provider
callback is unchanged; this does not stop a writer already in flight. **Availability impact:** even
a genuine crash after a completed provider flush now leaves that journal and startup receive
admission blocked indefinitely. No safe automatic or operator unblock is provided. Restoring recovery
requires durable ownership/fencing, stable provider observations and atomic, idempotent reconciliation;
this change does not provide them, protect older binaries or make provider flush atomic.

Eight checked-in Kotlin test bodies ran against the production recovery coordinator and extracted
startup admission in a standalone JVM harness with fake journal, provider and app transaction. They
cover PREPARED and PROVIDER_APPLIED post-state retention, repeated startup blocking, and an original
writer suspended after its final marker. The previous post-state branch failed three independent
negative controls. Real Room/native concurrency, process death and full Gradle/platform builds were
not run. P04-007/059 remain open; recovery/readd/reboot remain disabled.

### AUDIT-487: uncertain foreground receive admission

A failed or cancelled journal prepare, provider flush, phase update or application transaction can
leave a journal or provider operation with an unknown outcome. Previously the same startup instance
could remain Ready and admit another receive immediately. The native receive path now arms an
instance-local quarantine immediately before journal prepare. While holding the admission mutex, it
marks startup Failed on every exit unless an Applied or Replayed result was acknowledged. Both of
those results require an acknowledged journal delete call in the app transaction. At AUDIT-487 the Room adapter
reported Applied even when no row matched; AUDIT-488 below changes that behavior. Neither result
proves ownership. Reset or an empty later
journal read cannot clear this instance-lifetime quarantine. At AUDIT-487 a pre-journal refusal did
not arm it; AUDIT-489 extends it to returned native candidates. Post-commit maintenance or release
failure does not undo the acknowledged commit.

This deliberately trades availability for a narrower safety boundary: even an `AlreadyExists` or
invalid prepare result can require replacing the admission instance. That replacement is **not**
a safe recovery protocol: a different instance, process, older binary or in-flight native provider
can still race, and restart cannot establish durable ownership. The native candidate and provider writes remain separate without an enclosing transaction. No automatic recovery, readd or reboot is enabled by this change.

Seven checked-in Kotlin test bodies ran in a standalone JVM harness using the production journal
coordinator and extracted admission/receive path, request models and provider-backed atomic-commit
methods. The journal, provider, group admission, atomic store and transaction were fakes; transaction
rollback and real Room semantics were not tested. Cases include a waiting receive during cancellation,
uncertain prepare, native and phase failures, app write and replay-delete refusal, acknowledged replay,
and post-commit release failure. Eight earlier-source negative controls failed as expected. This is not
an Android/Gradle build, native integration, process-death or cross-process proof. P04-007/014/058/059/
060/061 remain open.

### AUDIT-488: journal deletion must affect a row

The Room DAO previously discarded the DELETE count, and its adapter returned Applied even for a
missing row. Consequently the provider-backed application transaction or replay branch could return
Applied/Replayed and disarm the local quarantine despite no matching journal row. The DAO now returns
the affected count: exactly one is Applied, zero is Missing, and any other count is Conflict. The
existing coordinator aborts its app transaction on any non-Applied deletion, so the receive stays
quarantined. A missing row is no longer treated as an idempotent successful deletion; this intentionally
reduces availability and does not add an automatic unblock.

The predicate matches owner, device, binary group and canonical ID only. One deleted row does not
prove its phase, full payload, original writer, stable owner or generation; a replacement row can have
the same key. The check does not provide cross-instance/process fencing, a durable native candidate,
provider-write atomicity or rollback resistance. Restart or replacing the admission instance is not a
safe resolution protocol. Recovery/readd/reboot stay disabled and P04-007/014/058/059/060/061 stay open.

Seven checked-in Room adapter test bodies ran with the actual DAO/entity declarations and adapter in
a standalone Kotlin/JVM harness with fake DAO/annotations. Eight checked-in receive tests ran with
production coordinator and extracted receive/admission and provider-backed commit methods, using fake
dependencies and fake transactions. Missing delete was exercised on both app-write and replay paths;
four old-behavior negative controls failed. Three SQLite tests execute the extracted DAO DELETE against
a simplified in-memory schema, including a simulated transaction rollback; four removed-key-predicate
mutations are rejected. This is not Room/KSP transaction or crash testing, a full Gradle build, or a
native/cross-process proof.

### AUDIT-489: returned candidate cleanup can be uncertain

A native receive candidate holds a processor-local reservation. On an epoch or AAD mismatch, the old
path ignored a false or lost `discard` result and left startup Ready. This could admit another operation
while the original reservation or cleanup outcome was unresolved. A returned candidate now arms the
same instance-local quarantine before validation; a pre-journal discard must return true before it is
disarmed. Exceptions and cancellation keep it armed unless a later cleanup is acknowledged. Once
journal preparation starts, even an acknowledged native discard cannot clear the journal uncertainty.
The admission mutex ensures a waiting receive sees the Failed state before it can enter. A clean
validation refusal still leaves the admission ready if discard returns true.

This is intentionally availability-biased: a discarded response, owner change or false cleanup can
block the whole startup instance indefinitely. It only covers candidates actually returned to the
common path. `prepare` can return null or throw after an uncertain native pre-fence write, and a
`withContext` result can be lost before a candidate is delivered; those pre-return cases still do not
arm this Kotlin quarantine. AUDIT-490 below adds a narrower same-processor group reservation after
the native pre-fence write starts. The adapter currently collapses ordinary native refusals and unknown outcomes,
so blindly quarantining every null would let a malformed message block the instance. Correctly closing
that gap needs typed outcome propagation and durable ownership, not an inferred success.

A successful discard is a point-in-time native check, not proof against another processor, process,
old binary, tombstone change or an ABA marker. There is no durable fence, native atomic flush, safe
restart resolution, automatic recovery, readd or reboot here. P04-007/014/058/059/060/061 remain open.
Ten checked-in receive test bodies passed in a standalone Kotlin/JVM harness with the production journal
coordinator and extracted admission, receive and provider-backed commit methods; native adapter, store,
transaction and provider were fakes. Five old-source negative controls failed, including epoch/AAD
mismatches with false/throwing discard and cancellation with a waiting receive. No real Room/KSP,
Android/Gradle, native integration, process-death or cross-process behavior was tested.

### AUDIT-490: retain the native group after an uncertain prepare fence write

Native preparation writes a status-0 pre-fence before returning its candidate. The host callback can
persist that marker and then return an error or panic; the old code released the same processor's group
reservation on every prepare error. It could therefore admit a later prepare against a marker whose
write outcome was not acknowledged. The native path now records that the pre-fence write has started
before calling the host. On an error or panic from that point onward, the same processor retains the
group reservation, so its next prepare for that group refuses. A failure before the write begins still
releases the reservation; an ordinary successful candidate follows its existing commit/discard path.

This is a per-processor, per-group in-memory barrier only. It intentionally retains the group even if
the callback actually wrote nothing, potentially indefinitely. It does not quarantine Kotlin startup
when a result is lost, bind a durable journal to this operation, serialize another processor or process,
protect old binaries, or resolve pre-fence state on restart. A successful native prepare whose response
is lost still retains its ordinary pending reservation only in that processor. Native provider writes
remain separate host operations; the pre-marker itself is not proof of exclusive ownership. The Android
library must be rebuilt before the source change affects a device. Recovery/readd/reboot stay disabled.

Three new checked-in Rust test bodies plus two earlier bodies passed in a standalone Rust 1.99 extracted
harness using production prepare wrapper, reservation and pre-fence-write helpers with fake host and a
fake OpenMLS prepare body. The tests cover a callback that persists then returns error or panics, an
error after an acknowledged write, and a clean pre-write refusal; four old/mutated behavior controls
failed. The pinned 1.91 full crate, actual OpenMLS, generated platform libraries, Room/vault, restart
and cross-process behavior were not tested. P04-007/014/058/059/060/061 remain open.

### AUDIT-491: outgoing prepare's uncertain pre-fence write

The outgoing application-message prepare had the same unconditional error cleanup. It now arms a
flag immediately before the status-0 host write and retains the same processor/group reservation
on any later error or panic. A normal refusal before the write releases the reservation; a different
group remains available after an ordinary callback error. The existing processor-wide prepare mutex
is held through the callback: a panic poisons it, so *all* groups on that processor subsequently
refuse, including if the panic occurred before the write. This is an availability cost, not recovery.
Plaintext is still wrapped in `ZeroizingBytes` before validation and the exported panic boundary remains.

Three checked-in fake-host test bodies, two existing outgoing tests and three wrapper witnesses passed
(8/8) in an extracted Rust 1.99 harness using the production wrapper, reservation and pre-fence helper but a **stubbed OpenMLS
prepare body**. Write-then-error/panic, a later error after acknowledged write, pre-write refusal and
other-group behavior were exercised; four deliberately broken cleanup/arming controls failed. This
is not a full pinned Rust crate, OpenMLS, UniFFI, Android or process-death integration test.

This volatile reservation is not durable ownership or cross-processor exclusion. A lost successful
result, processor replacement, restart, other clients, ABA and non-atomic provider flush remain open.
Recovery/readd/reboot stay disabled; P04-007/014/058/059/060/061 remain open.

### AUDIT-492: uncertain outgoing local commit acknowledgment

The outgoing sender previously treated any exception from the local outbox/state commit as a
pre-flush failure, discarded the native candidate and returned `Refused`. A transaction can instead
commit and lose its reply; the repository's ordinary `Refused` handling would then persist a stale
in-memory delivery over the possibly committed envelope. The sender now arms an instance-local
quarantine immediately before invoking the local commit, stops automatic candidate discard, and
clears quarantine only after `Applied` has been handed into its pending map. Refusal, replay,
exception or cancellation leaves it armed. Subsequent preparation and submission through this sender
refuse; `LocalCommitUnknown` directs the repository to return without its immediate stale `fail`/
persist path. The repository checks the quarantine before starting a delivery and no longer queues
its otherwise unnecessary pre-commit delivery write on the MLS route. The new delivery check is a
point-in-time check, not a lock spanning the repository work.

This deliberately sacrifices availability: even a clean, acknowledged local refusal blocks all
further deliveries through this sender instance, including unrelated groups, until replacement. That
replacement is **not** a proven safe recovery procedure. The quarantine and native candidate are
volatile; this change does not provide an outgoing journal, durable group ownership, cross-process or
cross-instance exclusion, atomic native flush, proof of Room rollback, or crash reconciliation. Other
repository paths and concurrent outbox writers can still write a stale view; the point-in-time
admission cannot serialize them. AUDIT-493 below narrows the queued-save case for the same writer
when a stored MLS envelope can be read, without resolving other writers or delete/reinsert races. A result lost at native prepare before the candidate
reaches this path remains a separate gap. No in-flight RPC is retracted. Recovery/readd/reboot remain
disabled; P04-007/014/058/059/060/061 remain open.

Two checked-in Kotlin regression tests model an outbox commit followed by an exception or cancellation
and an explicit refusal, including preservation of an earlier submit capability behind the quarantine.
The full Gradle/Room/native tests were not run here. A standalone Kotlin 2.4.21/JVM fake-backed harness
extracted the production `prepareAndCommit` body and passed six scenarios: lost error, cancellation,
refusal, replay, acknowledged handoff and a waiting retry. Four broken arming/cleanup/admission/release
controls failed. The extracted harness stubs the atomic coordinator, native, lifecycle, transport and
storage; it does not execute the repository, Room, Android or OpenMLS. The separate static mutation
checks cover the repository branches, not their runtime concurrency.

### AUDIT-493: preserve a stored MLS envelope against same-writer stale saves

An ordinary queued outbox save may have captured its `Delivery` before a later local MLS transaction
inserted an envelope. Sharing a mutex alone does not impose queue order on that transaction: if the
stale save takes the mutex afterward, an unconditional upsert can erase the envelope. Both queued
saves and atomic outbox preparation now check the current row while holding the same `OutboxWriter`
mutex. If an existing decoded row contains an MLS envelope, they refuse a missing or different
incoming envelope, a different conversation, or any mismatch in group, epoch, message, AAD,
transport, client ID, digest or post-state marker. An unreadable or undecodable row is refused;
`saveDurably` reports false for this refusal, while an asynchronous save logs failure. Exact-envelope
updates and ordinary rows without an MLS envelope remain allowed.

At AUDIT-493 this was a **point-in-time read followed by a separate upsert**, not a database
compare-and-swap. AUDIT-494 below replaces the two guarded write paths with conditional SQL; the
following limitations describe the earlier implementation unless otherwise stated.
Only operations following these guarded paths under the same writer instance's mutex were serialized.
A direct call to the transaction-writer method outside its admitted callback bypasses this guard.
A second writer/process or
other direct DAO operation can insert, replace or delete between the read and upsert; a deliberately
interleaved fake-DAO witness demonstrates that race. Queue removals, direct conversation deletes,
row deletion followed by a later save, old clients, owner-generation races, future formats and vault
rollback are not fenced by this change. It preserves the compared envelope fields, not every field of
the outbox payload, and does not prove a candidate was committed or reconcile an uncertain provider.
Opening every existing row adds a vault read and may conservatively block normal updates while the
vault or stored row is unreadable. The prior instance-local sender quarantine and all durable recovery
limitations remain. Recovery/readd/reboot stay disabled; P04-007/014/058/059/060/061 remain open.

Four checked-in common-test cases cover queued stale saves, eight envelope/route mismatches, unreadable
rows and ordinary non-MLS updates. They were not run in the full Gradle/Room suite here. A Kotlin
2.4.21 extracted-source harness using production writer queue, atomic admission, write and comparison
methods with a fake DAO/protector/codec passed five scenarios, including the expected cross-writer
race witness; three deliberately broken queue/atomic/unreadable guards failed. These fake tests do not
prove actual Room, vault, Android, process-death or cross-process behavior.

### AUDIT-494: conditional outbox writes against the observed row

The prior same-writer check could lose to a different writer between read and upsert. The two guarded
`OutboxWriter` paths now carry the exact observed row into a conditional mutation. An absent row uses
Room `@Insert(IGNORE)`; an observed row uses a SQL `UPDATE` comparing client id, conversation,
creation time, sealed content, nullable failure and delivery columns. Queued saves require a successful
insert or exactly one updated row. The MLS atomic path carries that same snapshot into its existing
outer transaction and returns a typed refusal if the conditional write loses; the coordinator is
intended to abort that transaction rather than commit its earlier group-state write. Conflicts fail
closed rather than automatically retrying, which can reduce availability even for benign concurrent
updates.

These are conditional mutations, not durable operation ownership. They protect only writers using the
new methods and only while the observed database bytes differ. Delete/reinsert or mutation/reversion to
identical bytes is ABA and is not detected. Old binaries or direct `upsert`/delete operations can bypass
the protocol; an absent-row insert may still resurrect a deleted message. They do not bind owner
generation atomically, prevent storage rollback or restore, authenticate a claimed operation, make the
native flush atomic, or resolve lost callbacks and restart. Cancellation and database exceptions may
still leave uncertain outcomes. No recovery/readd/reboot feature is enabled; P04-007/014/058/059/060/061
remain open.

Checked-in fake-DAO regression tests stage independent-writer races for absent and existing rows,
and an atomic candidate whose inspected row changes. They have not been run as a full Gradle/Room test.
An extracted Kotlin 2.4.21 fake-backed harness using the production queue, snapshot, comparison and
conditional-write methods passed six scenarios; old unconditional insert and update controls failed.
Nine SQLite witnesses execute the extracted UPDATE against a simplified schema, including a two-connection
stale update, all predicates, null handling, a zero rowid insert, an ABA demonstration and a manually modeled rollback. The
insert witness uses `INSERT OR IGNORE` as an analogue, not Room-generated SQL. Five predicate mutations
were observed to permit writes that the real predicate blocks. None of these tests validates Room/KSP
code generation, actual Room rollback, native integration, device storage, or process-death recovery.

### AUDIT-495: retain unreadable outbox snapshots and count raw presence

`readAll` used to delete an undecodable legacy row by client id. Its `all()` snapshot can become
stale while it is opened: an independent writer could replace that row with a newer sealed envelope,
and the old snapshot's unconditional delete would remove the newer row. The reader now leaves
undecodable legacy rows in place, as it already did for unreadable sealed rows. It still skips them
in its returned list. Retention may leave corrupt or old plaintext-format rows on disk indefinitely;
there is no automated repair, user-visible diagnosis or retention bound here.

The encrypted-message edit gate formerly searched only decoded `readAll` results, so a present but
unreadable outbox row did not block editing. It now looks up the raw client id: a present row blocks
editing regardless of whether its payload opens, and a database lookup failure propagates through the
existing action error path rather than granting permission. This is a point-in-time presence check,
not a lock spanning the edit or a proof of receipt; a concurrent insert/delete can still race it.
Queued `remove`, conversation deletion and direct/older writers still bypass this safeguard.
`readAll` may still return stale decoded snapshots or skip rows and resume other work, so this does
not establish ordered recovery, durable operation ownership or protection across restart. Recovery,
readd and reboot remain disabled, and the related P04 requirements remain open.

Checked-in common tests cover unreadable legacy and sealed rows, a stale legacy snapshot replaced
by another writer, and the encrypted edit gate for unreadable rows. They have not been run in the
full project. An extracted Kotlin 2.4.21/JVM harness with the production `contains`, `readAll`, and
`read` methods and stub DAO/codec/protector exercised seven scenarios; restoring either the old
delete or decode-based presence caused the corresponding assertions to fail, including a separate
stale-snapshot delete witness. The harness is not Room, real vault, repository, native, device, or
process-death integration. Structural mutation checks are also not semantic or concurrency proof.

### AUDIT-496: guarded queued outbox removal

The queued `remove` previously carried only a client id and deleted whichever row existed when the
worker ran. Discard and confirmed-send paths now also capture their conversation and `Delivery`.
When a row is present, removal opens the observed payload, refuses unreadable or undecodable data,
requires the captured conversation to match, and compares any stored MLS envelope with the captured
one across the same eight fields used by guarded writes. An MLS-bearing removal also refuses a
non-MLS observed row. The SQL `DELETE` compares the client id and every observed column, including
null-safe failure comparison, and requires one affected row. An absent row is a no-op. This narrows
two windows: a stale non-MLS/different-MLS removal cannot erase an observed MLS envelope, and a row
that changes after validation but before the delete is not erased while its compared bytes differ.

This does **not** establish ownership of a message or a durable tombstone. Two non-MLS deliveries
are not compared in full; an identical MLS envelope or identical-byte ABA can still be removed by a
stale operation. A later queued/direct save can resurrect a deleted row; a different process, older
client, direct DAO delete, and conversation deletion bypass the guard. The owner generation is not
bound atomically to this SQL. Removal remains fire-and-forget: on a guard or SQL conflict the UI may
already have hidden the outgoing message and started scratch-file cleanup, while the retained row can
reappear or be retried on a future resume. There is no completion acknowledgment, user-visible
repair, guaranteed ordering, recovery protocol or process-death proof. Recovery/readd/reboot remain
disabled; P04-007/014/058/059/060/061 remain open.

Checked-in fake-backed common tests exercise matching and stale MLS removal, wrong conversation,
unreadable/opposite-kind rows and an observed-row race; the complete Gradle/Room suite was not run.
An extracted Kotlin 2.4.21/JVM harness with the production queue, remove and envelope-check methods
and fake DAO/codec/protector passed seven scenarios. Reverting to unconditional queued deletion and
replacing the conditional delete with an unconditional one after validation failed their respective
negative witnesses. SQLite tests execute the extracted DELETE against a simplified schema, including
two connections, all predicates, nulls, predicate mutations and a positive ABA witness. These are
not generated Room/KSP, real vault/repository/native, process-death or cross-process client tests.

### AUDIT-497: queued outbox ownership recheck after lock admission

The queue checked account and generation before waiting for `atomicWriteMutex`. A same-writer MLS
admission could hold the mutex while an already-checked save or removal waited; changing account or
advancing generation during that wait did not stop the old operation when the mutex became available.
The worker now checks both values again inside the mutex before dispatching any queued save,
confirmed save or removal. A rejected confirmed save completes `false`, not `true` merely because the
check returned normally; a successful current-owner save still returns `true`, and an exception still
returns `false` through the existing error path.

This narrows only the lock-wait window. It does not atomically bind the owner/generation to the
subsequent DAO operation: the owner can change again while the worker is reading, opening or sealing a
row, or executing SQL. The two owner flows are not an atomic snapshot; separate writers, direct DAO
operations, process death, rollback and missing durable ownership remain unaddressed. Unacknowledged
removal and the discard/cleanup limitations from AUDIT-496 also remain. Recovery/readd/reboot remain
disabled and P04-007/014/058/059/060/061 remain open.

Checked-in fake tests stage queued saves and removals behind the mutex, change either account or
generation before release, and assert refusal; a separate test intentionally demonstrates that a
change after the locked check is still not fenced. These common tests were not run as a full project
suite. An extracted Kotlin 2.4.21/JVM harness uses the production queue/admission and stub mutations,
with synchronization probes inserted only for scheduling: six owner/generation waiting scenarios,
current-owner success and exception handling passed. Removing the second check and mistakenly
acknowledging `Result.isSuccess` each failed a negative control. A separate fake witness confirms a
mutation can still occur after the recheck. This is not Room/KSP, real vault, repository, native,
process-death or cross-process integration evidence.
