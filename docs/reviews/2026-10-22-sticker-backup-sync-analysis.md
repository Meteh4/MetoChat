<!--suppress SpellCheckingInspection -->
# Sticker library sync — flawlessness audit (round 2)

**Date:** 2026-10-22 · **Branch:** `arena/6bfae5ea-metochat` · **Companion:** [first review](2026-10-22-sticker-backup-sync-review.md),
[ADR 0041](../adr/0041-sticker-backup-sync-visibility.md), [ADR 0012 addendum](../adr/0012-sticker-library-backup.md).

**Method.** A full read of every file the feature touches, plus the hostile cases: process death,
account switch, offline, a clock that moves backwards, a row written by another version of the app,
a pull that races a sign-out, and a bucket object that no longer exists. Behaviour was traced by
hand through the coroutine graph and the Room state machine.

**Caveat, stated once and meant throughout.** This sandbox has **no JDK and no Gradle
distribution**, so `./gradlew allTests detekt assembleDebug` was **not** run. Every claim below is
static evidence (`file:line`) plus reasoning; nothing is a green-build or green-test claim. Where a
verification is only possible on a machine with a toolchain, the item says so and gives the exact
command.

---

## 1. Judgement

The feature does what was asked: a second device catches up on its own within five minutes of being
foregrounded, the picker says **backing up** or **backup delayed** with a number, and signing out
with unsynced changes is confirmed as a destructive action that names the loss. ADR 0012 is not
weakened — the local copy is still authoritative for reading, the backup is still asynchronous and
private, tombstones still win, and sign-out still erases the device copy.

"Flawless" for this feature is not "no bugs"; it is six invariants that a reviewer can attack one by
one. Everything in §5 exists because one of them was not fully held.

This audit was written before the resolution pass. Every finding it recorded as **open** has since
been answered in the branch — B-5, B-6, B-7, B-8 and B-11 with code and tests, B-4 and B-10 to the
limit of an environment with no JDK — so the headings in §3 and the checklist in §4 describe the
state *after* the fixes, and §7 lists what is still blocked and where.

| # | Invariant | Held? |
| :--- | :--- | :--- |
| **I-1** | **Honesty.** The status never says "safe" while a local change is unbacked, and never says "delayed" while nothing is waiting. Survives restart, clock change, lost connection. | Yes — durable `backup_pending`, cleared only after the cloud accepted the row; `UpToDate` requires zero pending. |
| **I-2** | **Never blocks the library.** Every user action on packs/stickers completes offline; the backup is a background detail. | Yes — mutations write Room + files and return; the trigger only enqueues. |
| **I-3** | **Bounded staleness.** A foregrounded device converges without being touched. | Yes — 5-minute pull + foreground trigger; bounded by one interval, not "until the next local edit". |
| **I-4** | **No lost work at sign-out without a warning.** | Yes — the confirmation counts the pending rows and says they are lost; "Log out anyway" is explicit. |
| **I-5** | **One bad row cannot stop the account.** Data this build did not write is skipped, not fatal. | Partly — fixed for path/MIME/size; a skipped row keeps the status "backing up" forever (P2-7). |
| **I-6** | **No realtime channel, no new ADR-0012 exception.** | Yes — ADR 0012 §3 stands; the addendum records the narrowing of "not realtime" to "bounded staleness". |

---

## 2. Requirement traceability

| Requirement (the user's own framing) | Where it lives | Evidence |
| :--- | :--- | :--- |
| Reconcile more often, or realtime | Four triggers, conflated queue, 2→30 s backoff | `StickerLibraryBackupSynchronizer.kt:106-152`, `:164-168` |
| Keep the existing local-mutation trigger | Every mutation calls `requestBackup()` | `OfflineFirstStickerLibraryRepository.kt:65,85,103,115,124,133` |
| UI: "backing up" / "backup delayed" | One quiet card above the picker grid, hidden when safe | `StickerBackupStatusRow.kt:56-90`, `StickerBackupCardState.kt`, `StickerPickerSheet.kt:247-262` |
| Retry from the UI | Action → use case → `requestBackup()`; visible on the tap | `ChatAction.RetryStickerBackup`, `ChatViewModel.kt:761`, `StickerLibraryBackupSynchronizer.kt:164-168` |
| Sign-out warning when something is unsynced | Destructive confirmation, counted | `ProfileViewModel.kt:183-190`, `ProfileSections.kt:240-280` |
| Do not break ADR 0012 | Local-first, private bucket, tombstones, erase on sign-out | §3 below |
| Following `PROJECT_RULES.md` | §0 English, §6 interfaces, §11.7 feedback, §12 stability, §13 flows, §14 tests | §4 below |
| Expert perspectives | UI · UX · Compose · Kotlin (+ realtime & database roles) | §8 |

### ADR 0012 conformance

| Clause | Status |
| :--- | :--- |
| §1 Local-first Room working copy | Unchanged; nothing in the read path waits for the network. |
| §2 Owner-scoped private backup | `ownedPathOrNull` still validates `userId/…` before any object request (`:501-503`). |
| §3 No realtime; tombstones win | No subscription added; `shouldPreferLocalStickerBackup` untouched. |
| §4 PNG/WebP/GIF ≤ 5 MiB | `StickerFormats` unchanged; unsupported rows are skipped, not uploaded. |
| §5 Offline is not a guarantee; sign-out erases | Erase unchanged (`LocalDataOwner.erase`), and now **announced** before it happens. |
| 16 → 17 migration | `MIGRATION_16_17` with `DEFAULT 1`; over-reports pending, never under-reports. |

---

## 3. Findings from this pass

### B-1 · The retry button looked inert (fixed)

`requestBackup()` only enqueued, so tapping **Retry** changed nothing on screen until the attempt
finished — and R-FB-1 (`PROJECT_RULES.md` §11.7) says every user action gets an answer the user can
perceive. The queued request now clears the failure verdict first
(`StickerLibraryBackupSynchronizer.kt:164-168`), so the card turns from "delayed" into
"backing up" on the tap. Offline, the request is not queued, so the honest answer stays "delayed".
Pinned by `aRetryTurnsTheCardBackToBackingUpBeforeTheAttemptEnds`.

### B-2 · The library repository depended on the concrete synchronizer (fixed)

`OfflineFirstStickerLibraryRepository` took `StickerLibraryBackupSynchronizer`; it only ever calls
`requestBackup()`. It now takes the `StickerBackupRepository` port
(`OfflineFirstStickerLibraryRepository.kt:37`), which is what the port exists for (§6 of the rules)
and what lets either side be replaced in a test.

### B-3 · `onStart { emit(0) }` in the profile state (fixed)

`PROJECT_RULES.md` §13 forbids `onStart { emit(empty) }` for screen state and asks for
`stateIn(…, WhileSubscribed(5_000), initial)`. The sticker count now uses
`.stateIn(viewModelScope, SharingStarted.Eagerly, 0)` (`ProfileViewModel.kt:182`). The reason the
baseline is needed — `combine` would otherwise hold the first frame until Room answered — is stated
in the KDoc.

### B-4 · The Room schemas are not in the repository, so the migration cannot be verified (partially closed)

`core/database/build.gradle.kts` exports schemas to `core/database/schemas` and says in a comment
that they are committed, but no JSON has ever been in it (`git log -- core/database/schemas` is
empty; the directory now holds only a README). Consequences: no `MigrationTestHelper` target and,
until this pass, no 16 → 17 test at all. The JSON cannot be produced here — it is a KSP output, and
this branch has no JDK — so the item is closed as far as it can be without a build:

- `core/database/src/commonTest/.../MetoDatabaseMigrationTest.kt` opens a **v16-shaped** SQLite file
  through `BundledSQLiteDriver`, inserts a pack and a sticker, runs `MIGRATION_16_17` and asserts the
  rows survive with `backup_pending = 1`. It needs no exported schema, so the missing JSON does not
  block it (like every test added here, it is written but not executed in this environment).
- The same file pins the migration **chain**: it starts at 1, has no gap, and ends at
  `MetoDatabase.VERSION`. A version bump without a migration — the failure that would have let the
  app recreate the outbox — now fails a test instead of a hand review.
- `core/database/schemas/README.md` records the remaining one-time step
  (`./gradlew :core:database:assemble`, commit the JSON) and the `MigrationTestHelper` test that the
  JSON unlocks.

**Still open, blocked on a machine with a JDK:** committing
`core/database/schemas/com.metoly.metochat.core.database.MetoDatabase/17.json` and adding the
`MigrationTestHelper` test that validates the migrated schema against it. Hand-writing the JSON is
not an option: its identity hash would disagree with Room's and every later validation would fail.

### B-5 · `fallbackToDestructiveMigration` can hide a broken migration (fixed)

`DatabaseFactory.kt` passed `fallbackToDestructiveMigration(dropAllTables = true)`. If a migration
is missing or fails, Room **drops every table** — including the outbox that "holds messages that
exist nowhere else" (the file's own KDoc). The feature did not make this worse, but version 17 is
the first schema change after the sticker backup became the only copy of some artwork.

`createMetoDatabase()` now calls `fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)`
(room3 3.0.2+): an upgrade with no migration path throws instead of deleting rows, a downgrade
still recreates the database (a newer schema may hold data this build has no column for), and the
KDoc says exactly that. Together with the chain test from B-4 this closes the "silent data loss"
path.

### B-6 · A pass can still write locally after the account was erased (fixed)

`LocalDataOwner` publishes `owner = null` and then erases Room and the sticker directory. A pass
that was already inside a network call re-checked `isCurrent()` at the top of each loop, but a
remote call sits between that check and the write: in that window a signed-out device could gain a
sticker row (and a file) that outlived the erase, and an account switch could write one account's
row into the other's library. The impact was bounded and self-healing (`storedOwner()` is cleared,
so the next sign-in erases again), but "bounded" is not the promise the ADR makes.

Both halves of the item are in:

1. **The pass is cancellable.** `synchronizeUnlessOwnerChanges` runs the pass as a child job of a
   `coroutineScope` racing `owner.userId.first { it != userId }`; the watcher cancels the loser, so
   a suspended network or Room call cannot resume. The consumer treats an abandoned pass as neither
   success nor failure — there is nothing left to retry, and reporting "delayed" for an account
   that just signed out would be a lie.
2. **The writes re-check.** `markPackBackedUp` in `reconcilePacks` and both `markItemBackedUp` calls
   in `pushLocalItem` now sit behind `if (!isCurrent(userId)) return` *after* their last suspension
   point, for the case where a resume and an owner change are dispatched in the same tick.

`aPassIsAbandonedWhenTheAccountItWasBackingUpSignsOut` pins it: the pass is parked inside
`fetchPacks`, the owner goes `null`, the gate opens — and the account receives no call, the row keeps
its pending flag, no failure is reported, and signing back in runs a pass that finishes.

### B-7 · The periodic timer keeps waking in the background (fixed)

The ticker used to run `delay(pullInterval)` forever and check `isAppInForeground` each time, so a
backgrounded process woke every five minutes to do nothing. It is now driven by the foreground
flow through `collectLatest`: leaving the foreground cancels the pending delay, returning starts a
fresh interval. `theTimerOnlyTicksWhileTheAppIsInTheForeground` walks the whole cycle — no wake in
the background, one pass on return, a tick after a minute in the foreground, silence again after
leaving.

### B-8 · The status flow is re-subscribed per screen (fixed)

`observeBackupStatus()` returned a cold `combine`, so the chat, the profile notice and the sign-out
guard each re-ran the two Room count queries — and none of them had a value before its own first
emission. The synchronizer now keeps one `StateFlow` (`stateIn(applicationScope, Eagerly, UpToDate)`)
and hands it to every caller.

`Eagerly` rather than the `WhileSubscribed(5_000)` this review suggested: the status must be correct
on a screen's first frame (otherwise the card can flash "up to date" for a backlog), the two count
queries are the cheapest reads in the database, and the synchronizer is an eager singleton anyway.
`theStatusIsAlreadyCurrentWhenAScreenStartsObserving` pins the sharing and the first-frame value.

### B-9 · A skipped, unrecoverable row keeps the status pending (accepted)

By design, a row this build cannot restore or upload (unknown format, truncated object, path outside
the account) is skipped and stays `backup_pending = 1`, so the card keeps saying "Backing up 1
change" until the sticker is removed. Silently marking it backed up would be a lie; a repair action
("remove this change") is a design of its own. Not reachable through normal use — only through a
version skew or a corrupted file. Recorded as P2-7 in the companion review.

### B-10 · The card has no widget-level test (partially closed)

There is still no Compose UI test source set anywhere in the repository (`grep -r "runComposeUiTest"`
finds nothing), and adding one — the CMP `ui-test` artifact plus a `compose.uiTest` source set in a
module that currently declares no Compose test dependency — is a repository-wide decision made
blind, without a JDK to compile it. What the card *decides* no longer lives in the layout:

- `stickerBackupCardStateOf(status)` returns `Hidden`, `Progress(pendingChanges)` or
  `Delayed(pendingChanges, reason, canRetry)`, and the composable only renders that.
- `StickerBackupCardStateTest` pins the four cases, including the one that costs the user something
  when wrong: **offline never offers the retry**, because the synchronizer ignores the request and
  the button would be a silent no-op.
- The copy, the polite live region and the retry's `contentDescription` remain review-only.

**Still open:** a `runComposeUiTest` source set and the widget test itself. It needs a build to
verify, and it changes the module's dependencies, so it belongs in its own change.

### B-11 · "Sync now" is only reachable from a chat (fixed, D4 answered)

The retry lived in the sticker picker, so a user who never opened the picker learned about the
backlog at the sign-out dialog — at the moment it was too late to act. The profile now draws the
same notice above the log-out button (`ProfileStickerBackupNotice.kt`): nothing while the library is
safe, the count while changes are on their way, and the reason plus **Sync now** only in the state a
tap can improve (never offline, for the same reason as the picker's card).

It reuses the status the profile already observed for the sign-out guard rather than adding a second
source: `ProfileUiState.stickerBackupStatus` is the status, `pendingStickerBackupChanges` is its
`pendingChangeCount`, and both come from one `StateFlow`. The new action
(`ProfileAction.SyncStickerBackupClicked`) calls `RequestStickerBackupUseCase` — the profile's
twenty-eighth constructor parameter, which R-13 already dislikes; the notice was not worth a second
view model, and the split is tracked separately. `sync now on the profile reaches the sticker backup
synchronizer` and `the profile notice shows the sticker backlog with the reason it is waiting` pin
the state and the action, and the sign-out guard's tests are unchanged.

### B-12 · Copy level details (validated, no change)

- The count is **rows** (a pack and each of its stickers), so the copy says "changes", never
  "stickers" alone; the sign-out plural says "sticker changes", which reads correctly for both.
- The status is announced through a **polite** live region, so VoiceOver/TalkBack hears a state
  change without interrupting the user's current task.
- `Retry` carries its own `contentDescription` ("Retry backing up the sticker library"), because
  "Retry" alone is ambiguous out of context.

---

## 4. The checklist — what must be true for this to be flawless

Legend: **✅ done in this branch** · **◻ open** · **(P0/P1/P2)** severity if left undone.

### A. Correctness and data safety

- ✅ **(P1)** A row's pending flag is set by every local mutation and cleared only after the cloud
  accepted it — `StickerLibraryDao.kt:64-90`, `StickerLibraryBackupSynchronizer.kt`.
- ✅ **(P1)** `DEFAULT 1` on both columns: the upgrade over-reports, never under-reports
  (`MetoDatabaseMigrations.kt:274-279`).
- ✅ **(P1)** A deleted sticker's object is deleted **before** its tombstone is uploaded; later pulls
  issue no storage call for a tombstone (`:336-339`, `:302-308`).
- ✅ **(P1)** A row outside the account, an unknown format, an invalid size or a missing object is
  skipped per row and logged; only transport/database errors fail the pass (`:349-370`, `:415-460`).
- ✅ **(P1)** A restore never re-downloads the same object forever: a non-canonical `storagePath` is
  normalised after the first successful restore (`:465-472`).
- ✅ **(P1)** A 16 → 17 migration test that keeps the rows and starts them pending, plus a chain
  test that fails on a version bump without a migration — `MetoDatabaseMigrationTest` (B-4).
- ✅ **(P1)** `fallbackToDestructiveMigrationOnDowngrade`: a missing upgrade migration throws instead
  of dropping the outbox (B-5).
- ✅ **(P2)** The sign-out write window is closed twice over: the pass is cancelled on an owner
  change, and the post-network writes re-check (`synchronizeUnlessOwnerChanges`, B-6).
- ◻ **(P1)** Commit Room's `17.json` and the `MigrationTestHelper` test that validates against it —
  blocked on a machine with a JDK (`core/database/schemas/README.md`, B-4).

### B. Behaviour the user can see

- ✅ **(P1)** No card while the library is safe; nothing to dismiss, nothing to read.
- ✅ **(P1)** "Backing up N changes…" while online with pending rows.
- ✅ **(P1)** "Backup delayed" + why (offline / retrying) + an action that exists only when it can
  work (`StickerBackupStatusRow.kt:169-181`, `StickerBackupCardState.kt:49-56`).
- ✅ **(P1)** The retry answers on the tap, not when the attempt ends (B-1).
- ✅ **(P1)** The sign-out dialog becomes destructive, counts the loss, and renames its confirm action
  (`ProfileSections.kt:240-280`).
- ✅ **(P1)** The library stays usable offline; nothing in the picker waits on the network.
- ✅ **(P1)** The backlog is on the profile too, with the same three states and a **Sync now** that
  only appears when a tap can work (B-11).

### C. Concurrency and lifecycle

- ✅ **(P1)** One conflated queue, one mutex: N triggers cost at most one waiting pass
  (`:75-76`, `:106-152`).
- ✅ **(P1)** The retry pause is interruptible by a new request instead of being waited out
  (`:142-144`).
- ✅ **(P1)** `CancellationException` is rethrown, never logged as a failure (`:209-210`), and an
  abandoned pass is not reported as a failure either (`:180-194`).
- ✅ **(P1)** The owner is re-checked before every write; a switched account cannot leak rows
  (`isCurrent`).
- ✅ **(P2)** The pass itself is cancelled on an owner change, and the writes after a remote call
  re-check (B-6 proper).
- ✅ **(P3)** The timer is driven by the foreground flow: nothing wakes while the app is backgrounded
  (B-7).
- ✅ **(P2)** One hot `StateFlow` for the status, current before a screen subscribes (B-8).

### D. Rules conformance

- ✅ **(P0)** No new realtime channel; ADR 0012 §3 intact; ADR 0041 written and 0012 amended.
- ✅ **(P1)** English everywhere: identifiers, KDoc, strings, ADR, review (§0).
- ✅ **(P1)** A narrow port (`StickerBackupRepository`) instead of widening the library repository
  (§6); the library depends on the port, not the implementation (B-2).
- ✅ **(P1)** Screen state is a `StateFlow` with an initial value, no `onStart { emit(empty) }` (§13,
  B-3).
- ✅ **(P1)** `@Immutable` `ChatUiState` and `core.model.**` in `compose-stability.conf`: the new
  status field does not make the chat unstable (§12, R-PERF-2/3).
- ✅ **(P1)** No `!!`, no `println`, no `GlobalScope`, no personal data in logs (§13, §15).
- ✅ **(P1)** Feedback for every action (§11.7, B-1).
- ◻ **(P2)** `./gradlew allTests detekt assembleDebug` on a machine with a JDK (§15, §18) — still
  the one thing this branch cannot do for itself.

### E. Tests

- ✅ **(P1)** Status table: 6 tests in `StickerBackupStatusPolicyTest`.
- ✅ **(P1)** Synchronizer behaviour: 14 tests in `StickerLibraryBackupSynchronizerTest` — tombstone
  ordering, restore-without-upload, foreign path, failure + backoff, offline silence, the periodic
  pull, owner/reconnection triggers (exactly-once), the retry-on-tap state, pack-deletion cascade,
  tombstone-without-storage-call, unsupported format, the abandoned pass, the foreground-only timer,
  the shared status.
- ✅ **(P1)** Migration: 3 tests in `MetoDatabaseMigrationTest` — the 16 → 17 SQL against a real
  SQLite file, the gap-free chain up to `MetoDatabase.VERSION`, and the step's own bounds.
- ✅ **(P1)** Chat: status reaches `ChatUiState`; `RetryStickerBackup` reaches the use case; the
  card's four decisions (including "no retry while offline") in `StickerBackupCardStateTest`.
- ✅ **(P1)** Profile: the status and the count reach `ProfileUiState`; **Sync now** reaches the
  synchronizer; the dialog still signs out; zero pending keeps the normal copy.
- ◻ **(P1)** Migration `MigrationTestHelper` test against a committed `17.json` (B-4, blocked).
- ◻ **(P2)** Compose UI test for the card (B-10): the decision logic is tested, the rendering is not.

---

## 5. Test inventory added by the feature

| File | Tests | What they pin |
| :--- | :--- | :--- |
| `core/data/.../sticker/StickerBackupStatusPolicyTest.kt` | 6 | The whole status table, including "offline beats failure" and `pendingChangeCount`. |
| `core/data/.../sticker/StickerLibraryBackupSynchronizerTest.kt` | 14 | Call order, idempotent restores, per-row resilience, retry/backoff, triggers, second-device pull, the abandoned pass, the foreground-only timer, the shared status. |
| `core/database/.../MetoDatabaseMigrationTest.kt` | 3 | The 16 → 17 SQL preserves rows and starts them pending; the chain has no gap and ends at the database version. |
| `feature/chat/.../ChatViewModelTest.kt` | +1 | Status in state; retry action reaches the repository. |
| `feature/chat/.../StickerBackupCardStateTest.kt` | 4 | The card's decisions, including "no retry while offline". |
| `feature/profile/.../ProfileAccountDeletionViewModelTest.kt` | +4 | Pending count in state; sign-out still works; zero keeps the copy; the notice's status; **Sync now** reaches the synchronizer. |

The fakes (`StickerBackupFakes.kt`) are in-memory implementations of the DAO, the file store, the
remote data source, the owner, the network monitor and the live updates, so the synchronizer is
exercised as a whole rather than mocked into agreement.

---

## 6. Residual risk, stated plainly

1. **Nothing ran.** No JDK here, so the branch is un-compiled and un-tested. The most likely
   first-run failures are trivial (an import, a type) rather than behavioural, but they are
   unverified — treat the first CI run as part of the review. The tests added for B-4, B-6, B-7, B-8
   and B-11 have never executed; `MetoDatabaseMigrationTest`, which opens a real bundled SQLite file
   from `commonTest`, is the most likely to need a small fix on first run.
2. **Staleness, not realtime.** A second device converges within one interval plus the round trip;
   a user who expects an instant mirror will not get it. This is deliberate (ADR 0012 §3) and the
   UI never promises otherwise.
3. **Koin's eager singleton** builds the synchronizer at process start. It reuses the database
   instance `LocalDataOwner` already forces, so no new cold-start cost is expected — but that is
   reasoning, not a measurement. The §12 target (< 1.5 s) should be re-checked on a mid-range
   Android device once the build is possible.
4. **`ProfileViewModel` is now 28 use cases.** R-13's split is overdue; B-11 adds one more symptom
   rather than the cure. A second view model for the notice was considered and rejected (it would
   have needed its own state plumbing for one row), and the review says so where the next reader
   will look.
5. **The Room schemas are still not in the repository.** `MetoDatabaseMigrationTest` covers the SQL
   and the chain, but nothing yet compares a migrated database against Room's own schema. A column
   added to an entity without a matching `ALTER TABLE` would still be caught only by Room at
   runtime, not by a test, until `17.json` is committed.
6. **No Compose UI test exists anywhere.** The card's decisions are tested; its strings, its live
   region and its `contentDescription` are review-only. This is a repository-level gap, recorded as
   P2-4 in the companion review, not a sticker-specific shortcut.

---

## 7. Verdict

Ship-blocking findings: **none known**, before or after this pass. Of the four items that stood
between the feature and *flawless*, three are closed with code and tests — the destructive fallback
(B-5), the sign-out write window (B-6, both halves), and the missing widget-level coverage (B-10, as
far as it can go without a Compose test harness) — and B-4 is closed to the limit of an environment
without a JDK: the migration SQL, its default and the chain are now tested, and the exported schema
is a documented one-command step on the first real build.

What is left is honest and small:

| Open item | Why it is still open | Where it is recorded |
| :--- | :--- | :--- |
| `17.json` + `MigrationTestHelper` test (B-4) | Needs KSP output from a build with a JDK. | `core/database/schemas/README.md` |
| `runComposeUiTest` source set (B-10 / P2-4) | Repository-level dependency decision, unverifiable here. | Companion review, P2-4 |
| One full `allTests detekt assembleDebug` run | No JDK in this environment. | §4 D, §6.1 |

The rest of the checklist is either done or an accepted, written-down trade-off (P2-2, P2-3, P2-5,
P2-7).
