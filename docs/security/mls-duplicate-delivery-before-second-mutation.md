# What a duplicate meets before it can mutate state twice — and the one class that meets nothing

**Box:** P04-009 — **closed by measurement on 2026-11-17 for its acceptance text, with the proposal half written down
as unreached rather than enforced.** Deduplicate commits, proposals, and application messages before a second state
mutation. **Acceptance:** duplicate delivery does not double-merge a commit or skip an epoch. Both halves of that
sentence hold, and they hold in two different places: the commit half is decided by the group's own epoch and
confirmation tag inside `native/mls-core` and by the epoch cursor in the deployed functions, and the application half
is decided by a durable marker, keyed on a three-column identity, that is consulted *before* the Room transaction that
would write the event a second time (§2, §3). The title's middle class is not deduplicated; it is never ingested (§4),
and this page refuses to call that a deduplication. **Owned by:** `core/data` (`MlsAtomicCommit.kt`,
`MlsCommitJournal.kt`, `MlsReceiveRecoveryStartup.kt`, `RoomMlsAtomicCommitStore.kt`,
`MlsDeviceLifecycleCoordinator.kt`, `MlsLeafProcessingStore.kt`) over `core/database` (`MlsDedupeMarkerEntity.kt`,
`MlsIncomingEventEntity.kt`, `MlsCommitJournalEntity.kt` and their DAOs), `native/mls-core/src/lifecycle.rs` and
`storage.rs`, and the deployed `public.commit_mls_message` / `public.accept_mls_group_commit` /
`public.send_mls_message`. **Guarded by:** `tools/verify-mls-duplicate-delivery-idempotency.py`, which re-derives
every number below from the files it cites — including the zeroes.

MEASURED: production dedupe lookups that run before an incoming state transaction opens=2; durable
  writes the first application receive commits=3; application writes performed by a replay
  branch=0; journal rows a replay branch still deletes=1; primary-key columns of each durable
  marker table on the client=3; native replay branches for an already-merged commit=2;
  provider flushes performed by those replay branches=0; columns the deployed commit ledger
  compares before it replays a receipt=6; columns the deployed message ledger compares before
  it replays a row=5; production sites anywhere that ingest an incoming MLS proposal=0

---

## 1. Three classes, three mechanisms, one of them absent

The box names three object classes. The tree does not run one deduplication over all three; it answers each class with
a different mechanism, at a different layer, keyed on a different identity. The differences are the page.

| class | where a duplicate is stopped | what the stop is keyed on | what the stop costs the duplicate |
| --- | --- | --- | --- |
| application message | `MlsAtomicCommit.commitAcceptedReceive` / `commitProviderBackedReceive`, over `store.lookupDedupe` | Room PK `(owner_id, group_id, canonical_id)` plus a 32-byte content digest | typed `Replayed`, no plaintext, no event/marker write; the journal row is deleted |
| commit (membership) | `lifecycle.rs` epoch preflight → `already_applied_group_commit`, and the DS epoch cursor | the group's own `confirmation_tag` locally; `max(epoch) + 1` and `UNIQUE (conversation_id, group_id, epoch)` at the DS | the already-installed receipt returns with **0** provider writes, or `EM019` when a field differs |
| proposal | nothing, because no path ingests one (§4) | — | — |
Two things follow from reading the table rather than the title. First, the identity a duplicate is matched on is a
*claimed* id — the client-generated message id — not the ciphertext: `mls_message_digest` is bound and immutable
(P04-008 §6) and sits in no index, so the same bytes re-submitted under a fresh client id are not a duplicate to any
key here (§5). Second, only the commit row is deduplicated against the state the acceptance clause cares about, the
epoch; the application row is deduplicated against the effects this leaf would otherwise write twice.

## 2. The application-message chain, hop by hop, with what each hop does to a duplicate

Every row below is a measured position, not a narrative step: what the "on a duplicate" column says is what the code
at the cited line does.

| # | hop | site | on a duplicate |
| --- | --- | --- | --- |
| 1 | local row supplied to the route | `OfflineFirstMessageRepository.kt:1304-1312` | `messages.get(row.id)` reads the already-released copy first, so a replay cannot overwrite it with the server's sealed copy |
| 2 | single entry into native processing | `MlsIncomingMessageProcessor.kt:165-172` | `canonicalId = row.id` and `eventKind = row.kind` are the dedupe identity; the tree holds **1** production caller of `processNativeApplication` |
| 3 | maintenance registration | `MlsReceiveRecoveryStartup.kt:340-347` | refuses `GroupState / Unavailable` if the group cannot be claimed |
| 4 | recovery authorization | `MlsReceiveRecoveryStartup.kt:349-355` | refuses `Journal / Unavailable` with no `crashRecovery`; no native call is made |
| 5 | native prepare (staged only) | `MlsReceiveRecoveryStartup.kt:360-372` | OpenMLS verifies and the candidate stays staged behind `nativeAdapter.prepare`; its pre-fence may already be durable |
| 6 | epoch and AAD gates | `MlsReceiveRecoveryStartup.kt:377-402` | zero the plaintext, request `discard`, refuse `CanonicalMessage / ConstraintViolation`; an uncertain discard quarantines this admission instance |
| 7 | request assembly | `MlsReceiveRecoveryStartup.kt:405-423` | builds the canonical event record and the marker `(canonicalId, groupId, contentDigest)` |
| 8 | journal insert | `MlsReceiveRecoveryStartup.kt:428-440` | only `MlsJournalMutation.Applied` proceeds; `AlreadyExists` and `Conflict` both fall to the `else` arm and refuse — this is the in-flight window |
| 9 | provider flush | `MlsReceiveRecoveryStartup.kt:441-449` | `nativeAdapter.commit` runs ahead of the gate: the marker cannot stop a second native flush, only a second application mutation |
| 10 | provider-applied phase | `MlsReceiveRecoveryStartup.kt:450-463` | advances the journal to `provider_applied` with the post-state digest |
| 11 | dedupe lookup | `MlsAtomicCommit.kt:459` (and `MlsAtomicCommit.kt:303` on the legacy direct path) | the `lookupDedupe` decision: `Missing` → write; `Existing` → `Replayed`; `Refused` → `DedupeMarker / <reason>` |
| 12 | the write, or its omission | `MlsAtomicCommit.kt:497-508` vs `:461-464` | first delivery: event + marker + journal deletion in one `transactions.write`; replay: `deleteJournalOrAbort` only |
| 13 | release gate | `MlsReceiveRecoveryStartup.kt:464-488` | plaintext is released on `Applied` only; `Replayed` and `Refused` both call `plaintext.fill(0)` and return without a release path |
| 14 | route disposition | `MlsIncomingMessageProcessor.kt:225` | `is MlsIncomingReceiveResult.Replayed -> keepSealed(base, existing)` — no insert, no content rewrite |
| 15 | leaf-side counting | `MlsIncomingMessageProcessor.kt:161-162` and `MlsIncomingMessageProcessor.kt:287-288` | `observation` stays unset on a replay, so `record(null)` returns at once: a replay is not counted twice |
Hop 8 and hop 11 are two different mechanisms covering two different windows, and it matters that they are not the
same one. While the first delivery is in flight its journal row exists, keyed
`(owner_id, local_device_id, group_id, canonical_id)`, and `RoomMlsCommitJournalStore.prepare` maps a conflicting
insert to `AlreadyExists` when `samePayload` holds and `Conflict` when it does not
(`RoomMlsCommitJournalStore.kt:24-39`); `prepareReceive` refuses anything that is not `Applied`
(`MlsCommitJournal.kt:262`). Once the first delivery has finished its journal row is gone — the Applied arm deletes it
— so the only thing left that can recognise the duplicate is the marker table, which is why the marker is written in
the same transaction as the event (`MlsAtomicCommit.kt:500-505`).

`RoomMlsAtomicCommitStore.lookupDedupe` is the decision itself (`RoomMlsAtomicCommitStore.kt:106-139`), and it has
four outcomes rather than two: no marker → `Missing`; marker with a *different* digest →
`Refused(ConstraintViolation)`; marker with a matching digest but no event row → `Refused(Unavailable)` rather than a
claimed replay; marker and event with a matching digest but mismatched canonical fields →
`Refused(ConstraintViolation)`; both present and exactly matching → `Existing(record)`. The event check
compares canonical ID, conversation, kind, epoch, binary group ID, ciphertext, and AAD
(`RoomMlsAtomicCommitStore.kt:147-164`); it does not authenticate a tampered database or serialize
concurrent writers. The two writers, `writeDedupeMarker` and `writeCanonicalMessage`,
treat Room's `-1` from an `OnConflictStrategy.IGNORE` insert as `AlreadyExists` (`RoomMlsAtomicCommitStore.kt:65` and
`RoomMlsAtomicCommitStore.kt:92`), so the primary key is a live refusal path with a name, not a silent no-op. The
store interface also carries a default `lookupDedupe` returning `Missing` (`MlsAtomicCommit.kt:262-263`) — **1**
default a hand-written store could inherit; `RoomMlsAtomicCommitStore` overrides it, and the deployed coordinator is
built with that store (`DataModule.kt:411`).

The two receive entry points differ by one write, and the page keeps them apart. The provider-backed path
(`MlsAtomicCommit.kt:497-508`) commits **3** durable effects — event, marker, journal deletion — because "the native
provider has already persisted the complete mutation"; the legacy direct path (`MlsAtomicCommit.kt:560-578`)
additionally writes the group state, for **4**. A replay branch in either path writes **0** application rows; in the
provider-backed one its only durable effect is deleting the journal row it no longer needs.

## 3. The commit half, which is what the acceptance clause actually says

`duplicate delivery does not double-merge a commit` is a claim about group state, and the tree answers it before it
answers anything about rows.

- The client does not ask for a commit it already has. `synchronizeAcceptedEventsLocked` reads the local epoch from
  the provider (`native.currentGroupEpoch`, `MlsDeviceLifecycleCoordinator.kt:602`) and pages the DS with
  `loadGroupCommitEventPage(conversationId, afterEpoch, afterSequence)` (`MlsDeviceLifecycleCoordinator.kt:926-935`). The deployed page
  is `where e.epoch > greatest(coalesce(p_after_epoch, 0), 0) order by e.epoch asc`
  (`20261114143610_mls_group_lifecycle.sql:317-322`), so an already-merged epoch is not re-delivered by the query at
  all, and the comment at `MlsDeviceLifecycleCoordinator.kt:919-924` records why a bounded page replaced a
  full-history read (P03-049).
- A page that comes back with nothing above the cursor is *refused*, not skipped, and so is a page whose committed
  sequence stopped advancing: both log `GroupCommitCatchUpStalled` and return `false`
  (`MlsDeviceLifecycleCoordinator.kt:943-951` for the empty page, `:1955` for a stalled cursor). The empty-page
  branch is guarded by `hasUnresolvedRejectedCandidate`, so a rejection that no later candidate replaces also fails
  closed (`:896-903`) rather than looking like a completed replay. A duplicate cannot quietly become a successful
  no-op at this hop.
- The path that could re-enter native with the same event after a crash is closed by the acknowledgement ledger, not
  by the epoch: `pending.entries.firstOrNull { … it.sameReceipt(expectedAcknowledgement) }` returns
  `acknowledgeWelcome(matching)` under the comment "*Native state is already durable; retry only the exact DS
  acknowledgement*" — the 2026-11-17 form of the same rule, which no longer re-joins natively
  (`MlsDeviceLifecycleCoordinator.kt:734`). After native is called, only a `Joined` result whose epoch and sender
  binding check out is promoted: `MlsWelcomeAcknowledgementMutation.Applied`/`AlreadyExists` record the leaf join and
  retry the DS receipt, while `Conflict`/`InvalidInput`/`Unavailable` refuse the event
  (`MlsDeviceLifecycleCoordinator.kt:890`); that store is the metadata table, not an MLS one
  (`MlsWelcomeAcknowledgementStore.kt:78-85`).
- Inside native, an event at the epoch the group already sits on never reaches verification: `lifecycle.rs:987`
  routes `group.epoch() == accepted_epoch` to `already_applied_group_commit` and `group.epoch() + 1 != accepted_epoch`
  to `WrongGroup`. That is the whole "skip an epoch" answer for commits — an event two epochs behind is refused, an
  event at the current epoch is replayed.
- `already_applied_group_commit` (`lifecycle.rs:1269`) then refuses to *claim* a replay it cannot authenticate. It
  bounds the member count, serialises the accepted message's confirmation tag and the group's, and returns
  `WrongGroup` unless `accepted_tag == group_tag`; it re-reads the sender leaf by index, requires
  `CredentialType::Basic`, and requires `binding_matches_sender`. It holds no `StagedMlsStorageBackend`, so the branch
  flushes **0** times: the replay is a read whose tail expression is `encoded` (`lifecycle.rs:101`), returning the
  receipt of the state that already exists.
- The merge that is *not* a replay is fenced the other way. `apply_existing_group_commit` requires `epoch + 1` twice
  before verification (`lifecycle.rs:1000` and `lifecycle.rs:826`), re-checks group, epoch and sender index after it
  (`lifecycle.rs:1407`), compares `staged_commit.epoch()` and the group id (`lifecycle.rs:1434`), merges
  (`lifecycle.rs:881-882`), re-checks the member ceiling (`lifecycle.rs:1276`), and refuses with `WrongGroup` if the
  merged group's own `confirmation_tag` differs from the accepted message's (`lifecycle.rs:1471`). Only then does
  `staged_storage.flush()` run (`lifecycle.rs:325`), so a duplicate cannot merge twice even if it is delivered twice:
  the second copy is refused at the tag with nothing flushed to lose.
- The deployed ledger is the backstop when two installations race. `accept_mls_group_commit` locks
  `... where conversation_id = p_conversation_id and e.group_id = p_group_id and e.epoch = p_epoch for update`,
  compares **6** columns (`commit_hash`, `commit`, `welcome`, `sender_user_id`, `sender_device_id`, `key_packages`),
  raises `EM019 mls_commit_conflict` on any difference, and otherwise replays the stored receipt without inserting.
  Then `p_epoch <> coalesce((select max(e.epoch) + 1...), 1)` raises `EM020 mls_epoch_conflict`: the epoch-skip half
  of the acceptance, enforced as an arithmetic gate plus two unique indexes.

The leaf keeps its own half of the record, and a duplicate cannot rewrite it either: `fold` adopts only the *first*
`Joined` epoch for a conversation (`if (current.joinedEpoch == null) … else current`) and moves `lastProcessedEpoch`
with `maxOf(current.lastProcessedEpoch ?: 0L, event.epoch)` (`MlsLeafProcessingStore.kt:344-354`), so a stale replay
cannot rewind the newest authenticated epoch and a second join cannot move the bound `reachFor` reads. A fold that
changes nothing returns `MlsLeafProcessingMutation.Redundant` without a write (`MlsLeafProcessingStore.kt:218`).

## 4. Proposals: the class the title deduplicates and the tree never receives

The honest measurement of the middle class is a set of counts, none of them flattering to the title.

- `receive.rs` mentions proposals **0** times. Its `into_content()` match has **1** arm,
  `ProcessedMessageContent::ApplicationMessage`, and every other variant, `Proposal` included, returns
  `MlsNativeReceiveError::UnsupportedContent` (`receive.rs:555-558`).
- The shared data source set `core/data/src/commonMain` contains **0** files mentioning a proposal. The only
  data-layer mention anywhere of the queue is `AndroidMlsProviderStateReaderFactory.kt:42-43`, which maps the two
  storage labels to the names the recovery reader reports them under.
- The port exists: `MlsConversationAdapter.propose` (`MlsConversationAdapter.kt:31`), documented as "*Stages one
  membership/self-update proposal; it does not commit or advance the epoch*". Its only call site in the tree is the
  decorator's own delegation (`SerializedMlsConversationAdapter.kt:29-31`), and the tree holds **1** implementation of
  the port — that decorator. Nothing constructs an `MlsProposeRequest` outside a test.
- The deployed schema has **0** relations whose name contains `proposal`, and **0** migrations mention one.

So "deduplicate proposals before a second state mutation" is currently satisfied by absence. That is a different
property from the one the title asserts, and this page keeps them apart: nothing prevents a duplicate proposal from
mutating state twice, because no proposal reaches state at all.

What the tree does have is the shape a future wiring would inherit. The provider's queue lives in `storage.rs`:
`queue_proposal` writes the payload under the key `(group_id, proposal_ref)` — so re-queueing the same proposal
overwrites the same value — and then `append`s the ref to the `ProposalQueueRefs` list for the group
(`storage.rs:434-439`). The append has no membership test, `queued_proposals` maps over the list without
de-duplicating (`storage.rs:550`), and the only cleanup is `clear_proposal_queue`, which deletes every ref
(`storage.rs:912-926`). A ref queued twice therefore reads twice, and `MissingRequiredValue` (`storage.rs:244`) is
what a half-cleared queue already returns. If proposals ever become an ingested class, "before a second state
mutation" will need a key; today the queue has an identity for the payload and none for the list.

## 5. What is measured absent

- **0** deduplication ahead of the provider flush on the application path. Hop 9
  (`MlsReceiveRecoveryStartup.kt:441-449`) runs before hop 11's lookup; what closes the in-flight window is the
  journal key, and what closes the after-the-fact window is the marker. A duplicate application ciphertext is
  therefore refused at the application mutation, not at the native one.
- **0** content-keyed replay keys. The client identity is `(owner_id, group_id, canonical_id)`; the ledger keys are
  `mls_messages_conversation_client_key` and `mls_messages_conversation_group_epoch_client_key`; the projection's is
  `messages_sender_client_key`. Every one of them is keyed on a client-generated id, while `mls_message_digest` sits
  in no index at all (P04-008 §6, same read).
- **0** per-epoch dedup table on the client. The MLS Room tables number **4** — `mls_commit_journal`,
  `mls_dedupe_markers`, `mls_incoming_events`, `mls_storage_records` — and neither the leaf ledger nor the
  welcome-acknowledgement ledger is one of them: both are JSON in the metadata table
  (`MlsLeafProcessingStore.kt:198`, `MlsWelcomeAcknowledgementStore.kt:73-76`). Epoch identity for a replay is
  decided by comparing digests and tags, never by an epoch row.
- **1** `lookupDedupe` default that answers `Missing` (`MlsAtomicCommit.kt:262-263`). A store that does not override
  it cannot detect a replay at all, and nothing in the types objects.
- **0** typed arms for `EM027` in the remote-rejection table (`MlsRemoteRejection.kt`). That table carries **12**
  `(function, code)` pairs naming one of the two ledger RPCs — **10** for `accept_mls_group_commit`, **2** for
  `commit_mls_message` — and `EM019` and `EM020` each have one. The message-ledger conflict is mapped instead in
  `MlsOutgoingMessageSender.mapMlsRemoteFailure` at `MlsOutgoingMessageSender.kt:1232`, where an `EM027` or any
  `EM` code becomes `MessagePreparationException(MessageError.ConfirmationUnknown)` and stops retrying: same verdict,
  different owner, and this page does not pretend the table covers it.

## 6. The replay keys, read from the deployed schema

`select`-only read of project `wflcfgmqwymgqnuuxwqc` on 2026-11-17, through `pg_constraint`, `pg_indexes`, `pg_class`
and `pg_proc.prosrc`. Nothing below is quoted from a migration file; where the two agree, that is stated as agreement.

- **11** relations in `public` match `mls%` or `%proposal%`: **10** tables and **1** view (`mls_active_devices`). The
  proposal count inside them is **0**.
- **20** unique indexes on those `mls%` relations. Five of them are replay keys, verbatim from `pg_get_constraintdef`:
  `messages_sender_client_key UNIQUE (sender_id, client_id)`;
  `mls_messages_conversation_client_key UNIQUE (conversation_id, client_id)`;
  `mls_messages_conversation_group_epoch_client_key UNIQUE (conversation_id, group_id, epoch, client_id)`;
  `mls_group_commit_events_group_matches_conversation UNIQUE (conversation_id, group_id, epoch)`;
  `mls_group_commit_events_hash_unique UNIQUE (conversation_id, group_id, commit_hash)`. The fourth is the epoch-skip
  constraint; the fifth means the *same commit bytes* cannot be accepted a second time at a different epoch, which is
  the double-merge constraint no client-side check can express. The same five keys are what the repository installs
  (`20261114143610_mls_group_lifecycle.sql:41-42`, `20270118124900_mls_canonical_messages.sql:43-50`, and
  `20261008200000_messaging.sql:32` for the projection), and `send_mls_message`'s own conflict target sits at
  `20270118124800_mls_message_attempt_binding.sql:410`. The two ledger comparison blocks the page counts are what
  `20261114144144_mls_group_lifecycle_runtime_hardening.sql:98-104` and
  `20270118125200_mls_message_conflict.sql:307-317` install. File and deployment agree; the agreement is measured here
  rather than assumed.
- Deployed `commit_mls_message` selects the candidate row
  `where m.conversation_id = p_conversation_id and m.client_id = p_client_id for update`, compares **5** columns with
  `is distinct from` (`sender_id`, `group_id`, `epoch`, `mls_transport`, `mls_message_digest`), raises `EM027` on any
  difference and `return saved` otherwise. That 5-column comparison appears **2** times in the body: once before the
  epoch gate and once after `on conflict on constraint mls_messages_conversation_client_key do nothing` returned no
  row, because "*A concurrent insert can win the canonical client-ID constraint between the initial lookup and this
  insert*".
- Deployed `accept_mls_group_commit` compares **6** columns before replaying a receipt (§3's list), and its epoch gate
  is the `max + 1` arithmetic. The client-side `mls_messages` ledger row it inserts is protected by the trigger
  `require_mls_canonical_ledger_row()`, which runs `before insert` on `public.messages` and refuses `EE031` for a
  projection with no canonical row.
- A retry is exempted there on purpose: the trigger accepts an already-present projection row for the same
  `(conversation_id, sender_id, client_id)`, so pruning the canonical row cannot turn a harmless idempotent re-send
  into a permanent refusal. The projection writer itself inserts
  `on conflict on constraint messages_sender_client_key do nothing`.
- `mls_group_commit_acknowledgements_pkey UNIQUE (receipt_id, user_id, device_id)` is the acknowledgement dedup — one
  row per (receipt, member device) — and
  `mls_key_packages_identity_unique UNIQUE (user_id, device_id, key_version, key_package)` is the adjacent one the
  coordinator's own comment names as the reason a repeated key-package publication "would appear to succeed while
  stock never grew". It is not this box's class; it is listed because it is the same shape of answer.

## 7. Layer verdicts and what is deliberately not claimed

**Layer status.** `gradle`: no run of this box's own. The nearest owner-side evidence is dated 2026-11-17 and is a
*compile* result, not a test result — `:androidApp:assembleDebug` and `:androidApp:assembleDebugAndroidTest` →
`BUILD SUCCESSFUL in 23s` (468 tasks: 33 executed, 4 from cache, 431 up-to-date) on the tree that shipped P04-008; the
`scripts/selftest` run that would carry `MlsAtomicCommitTest` and the other JVM suites has not been re-supplied, so
the last recorded figure remains the AUDIT-398 quote (`TOTAL 584 tests, 0 failed, 0 errors, 0 skipped (76 classes)`,
2026-11-17) in `docs/qa/e2ee-owner-handoff.md`. `cargo`: not re-run here; the crate's `#[test]` census is what this
gate re-counts behind the last recorded `validate.sh` figure (36 passed, 2026-11-17, dated and
now lagging); the current Rust source census is **66** `#[test]` functions. `unit-test`: ran on 2026-11-17 —
`python3 -m unittest discover -s tools -p 'test_*.py'` → `Ran 1061 tests`, OK, which counts this gate's own 61 cases
inside the run that shows them passing. `device`: **not run, and blocked for the reason the owner recorded the same
day** — the connected attempt stopped at `adb: no devices/emulators found` and Gradle's
`com.android.builder.testing.api.DeviceException: No connected devices!`, so no instrumentation case executed; the
P04-007 and P04-008 device threads are parked with it. `probe`: not run; the probe that exists
(`MlsReceiveProcessDeathTest`, **2** cases) measures staged journal recovery across a second recovery, not duplicate
delivery, and this page does not describe it as if it did.

**What is deliberately not claimed.** No claim that proposals are deduplicated — §4 counts the ingestion sites at
**0** and says plainly that absence is what closes the class. No claim that the marker gate protects the provider
flush: §2 hop 9 puts the flush ahead of it, and the two windows are covered by two different mechanisms. No claim that
a duplicate *ciphertext* is recognised: the keys are client-id keys (§5), so the same bytes re-submitted under another
client id are, by construction, a different message. No claim that `EM027` arrives as a typed rejection from the table
§5 counts. No claim that the marker table can tell a replay from a first delivery across accounts or groups: the
lookup is `(owner, group, canonical_id)`-scoped, and the canonical id's global uniqueness is the DS's constraint, not
the Room key's. No claim that any build or device layer passed as of this writing: `gradle` above is a dated compile
quote with its test half explicitly missing, `cargo` and `device` are dated or absent, and no gate here re-runs
either. No claim that the schema facts in §6 are current beyond their date; they are a `select`-only read of
2026-11-17 and no gate re-runs it.

### Canonical replay identity (AUDIT-486)

A matching marker digest alone did not compare the stored event's conversation, kind, epoch,
ciphertext, or authenticated data with the candidate. `lookupDedupe` now refuses a mismatch rather
than returning an unrelated event as `Existing`. Exact matches still replay, a missing marker remains
missing, and a missing event remains unavailable. In the provider-backed coordinator, a refusal takes
the existing refusal branch rather than its replay branch that deletes the journal. This comparison
does not recompute/authenticate the stored digest, protect database integrity, eliminate cross-instance
races, or prevent native work already performed before this lookup.

Two checked-in test bodies ran against the actual Room store and DAO/entity declarations in a
standalone Kotlin/JVM harness with fake DAO rows and fake Room annotations. Seven independently
changed event fields and a changed stored AAD were tested; each old-source negative control returned
`Existing` instead of refusal. Two malformed request variants bypassed the coordinator's normal
input validation to exercise the store defensively. Real Room/KSP, native integration, concurrent
writers and full Gradle/platform tests were not run. This does not close P04-014/058/059/060/061 or
make the disabled recovery protocol safe.
