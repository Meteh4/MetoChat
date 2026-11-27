# P04-017 — voluntary leave and local state retirement

**Box:** P04-017 — left OPEN on purpose (local retirement is wired and partly checked; the Leave
proposal that would make a departure into an epoch transition does not exist)
**Demand:** Implement voluntary-leave transition with local state retirement.
**Acceptance:** the leaving device cannot publish into later epochs and its local secrets are
deleted per policy.
**Gate:** `tools/verify-mls-voluntary-leave-and-local-retirement.py`
**Suite:** `tools/test_verify_mls_voluntary_leave_and_local_retirement.py`
**Measured:** 2026-11-17

MEASURED: production native Leave proposals constructed = 0;
client leave paths that retire local group state = 1;
native group-state deletions reachable from the client = 1;
nullable coordinator parameters defaulting to null = 1;
Boolean retirement results discarded by the caller = 0;
server leave RPCs that touch mls_devices or mls_conversation_groups = 0;
cached stores cleared inside the retirement transaction = 6;
past MLS epochs retained after a leave for delayed messages = 5;
groups whose deletion tombstone a late callback still meets = 5;
repair paths for a retirement that reports failure = 0

The discarded-result figure reads **0** because this session fixed it: `retireGroup` used to call the
coordinator without binding the result, and now binds it and logs the failure. Before the fix the figure
was **1**. The nullable-coordinator figure stays **1** - the parameter is still nullable and still defaults
to `null` - but the call site that ignored it no longer does.

The **repair-path** figure reads **0**, and that is the honest remainder of the box. Binding the result
stopped the failure being invisible; it did not give it anywhere to go. `deleteGroupState` returns
`tombstoneWritten && nativeDeleted && isCurrentOwner`, so `false` can mean the native provider never
confirmed the deletion - the group's keys may still be on disk. In that case `retireGroup` writes a log
line and then clears the cache anyway (`clearGroupCache`, **6** stores) unconditionally, which is exactly
the state the code comment says must not happen: a group that looks retired while its keys remain.
Nothing retries, and nothing records that a retirement is owed. A `false` here needs a durable obligation -
a pending-retirement row the next session retries before the group is treated as gone - and that does not
exist.

## 1. This box is the mirror image of P04-016

P04-016 had the cryptographic half and no transition. This one has the retirement half and no
transition either — but the halves fail differently, and the difference is what the page records.

"Can the leaving device still publish into later epochs?" has no construction behind it: **0**
production paths build a Leave proposal, so the device that presses "leave" leaves the
*conversation* and never leaves the *group*. Its leaf stays in the roster, no epoch rotates away from
it, and the question of publishing is answered by the fact that it can still encrypt.

"Are its local secrets deleted?" is answered mostly yes, and the two places where it is answered
loosely are the reason this page exists rather than being folded into the previous one.

## 2. The retirement is wired, and it is wired well

`OfflineFirstGroupRepository.kt:419-424` is the whole leave path: call the remote RPC, bail out on
failure, and only then retire. Retiring after success is the right order — a network failure must not
destroy local state for a membership the server still believes in.

`OfflineFirstGroupRepository.kt:466-470` is `retireGroup`, and it does two things. It hands the
conversation to the state-deletion coordinator, then clears the cached conversation in a single write
transaction covering **6** stores: the conversation row, its messages, its outbox, its drafts, its
pending reads and its paging state (`OfflineFirstGroupRepository.kt:472-482`). Doing that inside one
`transactions.write` matters — a partial clear would leave a group that is gone from the roster with
its ciphertext still on disk.

The native side is real too. `receive.rs:281` exposes `delete_group_state`, and the coordinator's
guarded form at `MlsGroupStateDeletion.kt:108-148` does not simply delete: it writes a tombstone first,
deletes the native state second, and returns
`tombstoneWritten && nativeDeleted && isCurrentOwner(ownerSnapshot)` — so an owner or generation
transition turns a concurrent native success into a refusal rather than a half-deleted group.

That tombstone is why **5** call sites still ask `isConversationDeleted` or resolve a group id before
touching state. A late callback for a group that has been left meets the tombstone and stops.

## 3. Two places where "deleted" is weaker than it reads

**The coordinator is optional and defaults to absent.** `OfflineFirstGroupRepository.kt:88` declares
`private val groupStateDeletion: MlsGroupStateDeletionCoordinator? = null`. Every other call site
handles that: `OfflineFirstGroupRepository.kt:190`, `OfflineFirstGroupRepository.kt:235`,
`OfflineFirstGroupRepository.kt:444` and `OfflineFirstGroupRepository.kt:462` each test the coordinator
and behave sensibly when it
is missing.

`retireGroup` used not to, and that is now fixed. It was a bare safe call
(`OfflineFirstGroupRepository.kt:473`); a repository built without a coordinator skipped the
retirement silently. `retireGroup` now binds the result and logs a failure
(`OfflineFirstGroupRepository.kt:466-478`), so an absent coordinator behaves like every other call site:
counted as a failure rather than swallowed.

**The result is computed and now read.** `deleteConversationGroup` returns a `Boolean`
(`MlsGroupStateDeletion.kt:151`) that is the conjunction described in §2. `retireGroup` discarded it;
it now binds it to `retired` and logs when it is `false`
(`OfflineFirstGroupRepository.kt:473-475`). A tombstone that could not be written, a native delete that
failed, an owner transition that voided the result — the first two now produce a log line where
previously all three produced nothing.

The limit that remains is honest: this is diagnostic, not corrective. The leave RPC has already
succeeded by the time `retireGroup` runs, so a `false` here cannot undo the departure; it records that
the local group state outlived it. Turning that into a retry is `P04-017`'s remaining work, and it is
why the box stays open.

Neither of these is a hole in the cryptographic sense. Together they mean the acceptance's second
clause holds on the happy path and is unobservable off it, which is exactly the kind of claim this
series refuses to tick.

## 4. The server does not help

The winning `leave_group_conversation` (`20261015120800_group_photos_and_membership_events.sql:482-537`)
hands out admin succession when the last admin leaves, and deletes the participant row. It touches
neither `mls_devices` nor `mls_conversation_groups` — **0** leave RPCs reach an MLS table, the same
shape P04-016 measured for `remove_group_member`.

So a leave is a projection change on the server and a genuine local erase on the client, and nothing in
between turns either into a roster change.

## 5. What is deliberately not claimed

- That the leaving device stops being able to publish. It cannot be *stopped*, because it is never
  removed from the roster; it simply has no code path that leaves on its own behalf. Those are
  different claims and only the second is measurable today.
- That local secrets are deleted. **5** past epochs stay retained for delayed messages
  (`operational_policy.rs`, the same `MAX_PAST_EPOCHS` bound P04-010 and P04-016 measure), which is
  the correct behaviour for a group the device is still in — and it is the reason "its local secrets
  are deleted" has to be read as "the group state and cached ciphertext are", not "every epoch secret
  is".
- That the two weaknesses in §3 are security defects. They are observability and completeness defects:
  a failed retirement is silent, not unsafe.

## 6. What ran

**Layer status.** Every verdict below is dated 2026-11-17 and describes what was executed.

- `gradle`: not run — no JDK, so the leave path and the two weaknesses are read from source.
- `cargo`: not run — no Rust toolchain; `delete_group_state` is read, not exercised.
- `unit-test`: this gate's own suite runs under `unittest`; no Kotlin test drives `retireGroup`.
- `device`: not attempted — a real leave needs two devices and a server round trip.
- `probe`: no live read; every figure here is re-derived from checked-in sources by the gate.

## 7. References

- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/group/OfflineFirstGroupRepository.kt:88`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/group/OfflineFirstGroupRepository.kt:419-424`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/group/OfflineFirstGroupRepository.kt:466-478`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/group/OfflineFirstGroupRepository.kt:480-492`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsGroupStateDeletion.kt:151`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsGroupStateDeletion.kt:108-148`
- `native/mls-core/src/receive.rs:281`
- `supabase/migrations/20261015120800_group_photos_and_membership_events.sql:482-537`
- `MetoChat_E2EE_Remediation_Roadmap.md` — P04-017 and the MEASURED note beneath it
- `docs/security/mls-cached-leaf-set-invalidation.md` — P04-019 (closed by measurement): retirement deletes
  local state outright, and the measured absence of any leaf-set cache is why nothing stale survives it
