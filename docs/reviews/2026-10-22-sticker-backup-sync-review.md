<!--suppress SpellCheckingInspection -->
# Sticker library sync visibility — senior review

**Date:** 2026-10-22 · **Branch:** `arena/6bfae5ea-metochat` · **Scope:** ADR 0012 addendum,
ADR 0041, `core:model` (`StickerBackupStatus`), `core:domain` (`StickerBackupRepository`,
`ObserveStickerBackupStatusUseCase`, `RequestStickerBackupUseCase`), `core:data`
(`StickerLibraryBackupSynchronizer`, `StickerBackupStatusPolicy`,
`OfflineFirstStickerLibraryRepository`), `core:database` (Room 17, `StickerLibraryDao`,
`MIGRATION_16_17`), `core:designsystem` (`MetoAlertDialog`, `MetoIcons`), `feature:chat:impl`
(`ChatContract`, `ChatViewModel`, `ChatStickerUseCases`, `ChatStickerSheets`, `StickerPickerSheet`,
`StickerBackupStatusRow`, `strings.xml`), `feature:profile:impl` (`ProfileContract`,
`ProfileViewModel`, `ProfileSections`, `ProfileScreen`, `ProfileFeatureModule`, `strings.xml`),
unit tests.

**Method:** full static read of every touched file plus the ADRs and `PROJECT_RULES.md`; the
behaviour of the trigger graph, the conflict rules and the Room migration was traced by hand
(including failure paths). **This sandbox has no JDK or Gradle distribution, so
`./gradlew allTests detekt assembleDebug` could not be run.** Every claim below is anchored to a
`file:line`; nothing here should be read as a green build or a green test run.

**Perspectives applied:** Senior UI designer · Senior UX designer · Senior Compose Multiplatform
developer · Senior Kotlin developer · `engineering-realtime-collaboration-engineer` ·
`engineering-database-reliability-engineer`.

---

## 1. Executive summary

The feature answers the two complaints in ADR 0041 without touching the offline-first contract of
ADR 0012: the library is still written locally first, is still fully usable offline, is still
backed up asynchronously to the owner's private space, and deletions still win. What changed is
that the backup is now *pull-driven from four sides* (mutation, reconnection, foreground,
five-minute timer) and *observable* (a durable `backup_pending` flag on every row, a derived
`StickerBackupStatus`, one quiet card in the picker and an escalated sign-out confirmation).

No P0 issue remains in the delivered tree. Six defects were found while the feature was being
built and **all six are fixed in the branch** — three of them (§3) would have blocked the build or
stopped the backup for the whole account if left in. Of the five P2 items, four are accepted and one
(P2-4) is partially resolved: the card's decisions are now tested, its rendering still waits for a
repository-wide Compose UI-test harness. The follow-up audit
(`2026-10-22-sticker-backup-sync-analysis.md`) closed the rest of what this review left open.

The most consequential judgement is the one *not* taken: a Supabase Realtime subscription on
`sticker_packs` / `sticker_pack_items`. It would have contradicted ADR 0012 §3 and R-OFF-11, kept a
websocket alive for data that changes a few times a week, and — decisively — would not have made
the sign-out warning possible, because the rows that never reached the server are exactly the ones
a socket cannot report. Bounded staleness (5 minutes + foreground) plus a durable pending flag
covers both complaints at a fraction of the cost.

### Findings register

| ID | Severity | Layer | Finding | Status |
| :--- | :--- | :--- | :--- | :--- |
| **P1-1** | High | `core:data` | `pushLocalItem` dereferenced the nullable `cloud` row in its restore path — a compile error, and a crash waiting for the first evicted file | **Fixed** |
| **P1-2** | High | `core:data` | `deleteRemoteObject` threw on a blank `storagePath` (a tombstone written by another client), failing every reconcile in an endless retry loop | **Fixed** |
| **P1-3** | High | `core:data` | `restoreItem` never normalised a non-canonical `storagePath`, so the same object was downloaded again on every reconcile, forever | **Fixed** |
| **P2-1** | Polish | `feature:chat:impl` | The **Retry** action was offered in the offline state, where `requestBackup()` is a deliberate no-op — a button that does nothing | **Fixed** |
| **P2-2** | Decision (D1) | `feature:chat:impl` | A failed status read is reported as `UpToDate`; honest direction, but it hides a real backlog | Accepted, documented |
| **P2-3** | Polish (D2) | copy | The sign-out warning counts **rows** (a pack and each of its stickers), not "stickers" | Accepted, wording says "changes" |
| **P2-4** | Test | all | No Compose UI test harness exists in the repo, so the card's visual states are covered by preview-less widgets and view-model tests only | Partially resolved — card decisions tested, rendering still needs a harness |
| **P2-5** | Decision (D3) | `core:data` | Five-minute cadence and 2 s → 30 s backoff are constants; tuning requires an edit | Accepted (`pullInterval` is injectable) |
| **P1-4** | High | `core:data` | `ownedPath`/`require` guards on data written by *other clients* (path, MIME type, size): one malformed row failed the reconcile and blocked every other sticker, forever | **Fixed** |
| **P2-6** | Performance | `core:data` | Every pull re-issued a storage DELETE for every tombstone the account ever wrote — growth proportional to deleted stickers × 288 pulls/day | **Fixed** |

---

## 2. What the implementation does, in one page

**Durability.** Every local mutation (`renamePack`, `markPackDeleted`, `markPackItemsDeleted`,
`markItemDeleted`, and the inserts of the importer/editor) sets `backup_pending = 1`
(`StickerLibraryDao.kt:65-85`). The flag is cleared only by `markPackBackedUp` /
`markItemBackedUp` after the cloud accepted the row (`StickerLibraryDao.kt:48-54`). Cloud rows are
written with the flag clear (`StickerLibraryBackupSynchronizer.kt:449-459,481-491`). Room 17 adds
the column with `DEFAULT 1`, so the 16 → 17 upgrade assumes "nothing is backed up" and the first
reconcile clears every unchanged row without uploading it (`MetoDatabaseMigrations.kt:274-279`,
`StickerLibraryBackupSynchronizer.kt:360-371`).

**Staleness.** Four triggers (`StickerLibraryBackupSynchronizer.kt:76-111`): mutation
(`OfflineFirstStickerLibraryRepository.kt:65,85,103,115,124,133`), `owner × connectivity`
(`:78-85`), foreground (`:94-98`), and a timer while foregrounded (`:87-92`). All of them funnel
into one conflated channel; the consumer retries with a 2 s → 30 s backoff whose pause a new
request interrupts (`:99-110`).

**Honesty.** `stickerBackupStatusOf` (`StickerBackupStatusPolicy.kt:17-29`) turns
`(pending, online, lastAttemptFailed)` into `UpToDate | BackingUp | Delayed(Offline|Retrying)`.
With zero pending rows a running pull is not announced, so the picker does not flash every five
minutes. A failure is cleared only by a successful reconcile, so "delayed" does not flicker
between retries.

**Presentation.** `ChatViewModel` combines packs, recents and status into one `StickerLibraryState`
(`ChatViewModel.kt:329-355`) and exposes it on `ChatUiState` (`ChatContract.kt:233`). The picker
draws the card between the header and the shelf, only while not up to date
(`StickerPickerSheet.kt:247-262`), and the profile escalates its sign-out confirmation from
`pendingChangeCount` (`ProfileViewModel.kt:176-197`, `ProfileSections.kt:240-280`).

---

## 3. P1 findings — found and fixed during this review

### P1-1 · Restore path dereferenced a nullable backup row

**Evidence (before the fix):** `StickerLibraryBackupSynchronizer.kt:264-272` (pre-fix) built
`backupPath` from `cloud?.takeUnless(...) ?: error(...)` and then compared
`restoredBytes.size.toLong() == cloud.sizeBytes`. The elvis guarantees the *path* is non-null; it
does not smart-cast `cloud`, so the comparison is a nullable-receiver error and the whole module
does not compile.

**Analysis.** This is the branch that runs when a sticker file was evicted by the platform or when
the row arrived from another device and the local copy is missing — i.e. the exact path the
second-device feature relies on. A compile error here would have hidden the whole feature; had it
been "fixed" with `!!` it would have crashed on a cloud-deleted row.

**Fix.** The non-null row is bound once (`val backup = cloud?.takeUnless(...) ?: error(...)`, `:266-274`) and both the path and the size come from `backup`.

### P1-2 · A blank storage path failed the entire reconcile, forever

**Evidence (before the fix):** `deleteRemoteObject` called `ownedPath(userId, path)`
unconditionally; `ownedPath` requires `path.startsWith("$userId/")`, exactly two `/`, and no `..`
(`:392-397`). Tombstone rows can carry `storage_path = ""` (a row deleted before it ever had bytes,
or written by a client that only had metadata).

**Analysis.** The exception propagates to `synchronizeOnce`'s catch, which sets
`lastAttemptFailed` and retries 2 s later — with the same row, forever. From the user's side the
library is permanently "delayed", no other pack is ever uploaded, and the sign-out warning never
clears. A single malformed row would brick the backup for the account.

**Fix.** A blank path is a no-op (`:371-379`), with the reason in the KDoc: there is nothing to
delete, and asking for one is not an error.

### P1-3 · Non-canonical paths caused an infinite download loop

**Evidence (before the fix):** `restoreItem`'s `localMatches` requires
`cloud.storagePath == targetPath` (`:341`). The fall-through downloads the object, writes the local
file, and inserts `cloud.toEntity(uri)` — but never rewrites the cloud row, so the next reconcile
computes the same mismatch and downloads the same bytes again.

**Analysis.** Any legacy or hand-written path — a table restored from a dump, a client of another
age, the 2026-10 GIF migration — turns into a permanent bandwidth leak proportional to library
size × reconcile frequency (288 pulls a day while the app is open).

**Fix.** After a successful restore, if the path is not canonical the bytes are uploaded to the
canonical path, the row is upserted with it, and the old object is deleted (`:362-368`). The
operation is idempotent and runs once.

### P1-4 · A single malformed row could stall the account's whole backup

**Evidence (before the fix):** `ownedPath` was a `require` (`:392-397` pre-fix), and `restoreItem` began
with two `require`s on the cloud row's MIME type and size (`:331-332`); `pushLocalItem` and
`restoreItem` also `require`d the downloaded object's length. Any failure propagates to
`synchronizeOnce`'s catch, which sets `lastAttemptFailed` and retries the *whole* reconcile two
seconds later.

**Analysis.** These checks guard data this build did not write: a row upserted by a newer version
with a format or a size this build does not know, a truncated object, a path from a different
client. Treating them as fatal means one such row stops every other sticker from being uploaded and
keeps the library "delayed" indefinitely — a self-inflicted denial of service that a single
version skew is enough to trigger.

**Fix.** `ownedPathOrNull` is a predicate now (`:429-431`), and every per-row guard logs and skips
the row instead of failing the pass (`:279-300, 348-385`). Genuine transport and database failures
still fail the reconcile, because those can succeed on retry. The trade — an unrecoverable row
keeps the status at "Backing up N" until the user removes that sticker — is recorded as P2-7.

---

## 4. P2 findings

### P2-1 · A Retry button that could not do anything (fixed)

`requestBackup()` no-ops while offline by design (`:127-129`), yet the delayed card offered
**Retry** in both delay reasons. The button is now drawn only for
`StickerBackupDelayReason.Retrying` (`StickerBackupStatusRow.kt:169-181`, decided in `StickerBackupCardState.kt`); the offline copy already
says the backup resumes by itself, so the card asks for nothing it cannot deliver.

### P2-2 · A failed status read reports "up to date" (accepted)

`ChatViewModel.kt:329-337` catches an exception from `observeBackupStatus()` and emits
`UpToDate`, and `ProfileViewModel.kt:176-181` maps a failure to `0`. Failing *open* here is the
right trade for a passive badge (a false warning trains people to ignore warnings), but the guard
then under-reports at sign-out. A database failure is not an expected state — if it becomes one,
this should become `Delayed(pendingChanges = 0, Retrying)` with copy that does not claim a count.
Recorded as D1.

### P2-3 · The count is rows, not "stickers" (accepted, D2)

Deleting a pack with eight stickers marks nine rows. The dialog says "9 sticker changes", not "9
stickers", and the picker says "9 changes" — accurate for every combination (renames, deletions,
imports). Counts are not merged or weighted on purpose: each row is a distinct upload and a
distinct thing that would be lost.

### P2-4 · No Compose UI tests (partially resolved)

`grep -r "createComposeRule|runComposeUiTest"` returns nothing in this repository, so the card's
visual states (spinner, delayed with and without the action, live region) cannot be asserted the
usual way. Adding a Compose test source set — the CMP `ui-test` artifact plus a `compose.uiTest`
source set in a module that declares none today — is a repository-wide decision, and it cannot be
compiled or run in this environment.

What did change: the card no longer decides anything inside its layout.
`stickerBackupCardStateOf(status)` maps the status to `Hidden`, `Progress` or
`Delayed(…, canRetry)`, and `StickerBackupCardStateTest` covers all four cases — including the rule
that matters most, that **offline never offers the retry** because the synchronizer would ignore the
tap. The copy, the polite live region and the retry's `contentDescription` are still review-only and
still need `runComposeUiTest`; the item is tracked as B-10 in the companion analysis.

### P2-5 · Cadence is a constant (accepted, D3)

`PULL_INTERVAL = 5.minutes` and the backoff bounds are private constants. `pullInterval` is a
constructor parameter, so tests and a future settings screen can override it without touching the
loop; there is deliberately no user-facing "sync now" beyond the retry action, because a chat app
should not grow a sync dashboard.

### P2-6 · Tombstones caused one storage DELETE per pull, forever (fixed)

The old `reconcileItems` deleted the object of every cloud tombstone on every pass, and
`applyRemoteItem` did the same for local ones. Tombstones are kept forever (ADR 0012), so a user
who churns stickers would accumulate one HTTP DELETE per tombstone per five-minute pull.

**Fix, by making the invariant explicit.** A tombstone only reaches the cloud *after* the object it
names was deleted: `pushLocalItem` deletes `cloud.storagePath` and the canonical path, then writes
the tombstone; the parent-deleted cascade deletes, then writes. A cloud tombstone therefore means
"no object". The first-sighting branch returns early for tombstones, and `applyRemoteItem` only
touches the device copy, and only when the tombstone is new to this device
(`StickerLibraryBackupSynchronizer.kt:234-243, 316-333`). The constant cost per pull for a
tombstone is now zero.

### P2-7 · A skipped, unrecoverable row keeps the status pending (accepted)

By design a skipped row (P1-4) stays `backup_pending = 1`, so the card keeps saying "Backing up
1 change" with no way to clear it except deleting the sticker. The alternative — silently marking
it backed up — would lie about data the account does not have. A repair action ("remove this
change") is the correct future fix and needs a design of its own; it is not reachable through
normal app use, only through a version skew or a corrupted local file.

---

## 5. What was already right and must be kept

- **Local-first writes.** Nothing in this feature made a UI action wait for the network. The
  picker, the editor and the importer still write to Room and the device directory and return.
- **Tombstone precedence.** `shouldPreferLocalStickerBackup` (ADR 0012 §3) was not touched. The
  new pending flag is bookkeeping, never a conflict rule; every merge decision still reads
  `updatedAtMillis` + `isDeleted`.
- **Owner scoping.** `ownedPathOrNull` still validates the user prefix and the path shape, and
  every downloaded object passes through it; a path outside the account is never requested. `isCurrent()` is re-checked before writes, so an account
  switch mid-reconcile cannot write one user's rows into another's.
- **Sign-out erases the device copy.** Unchanged. The warning exists precisely because that rule
  is not going to change.
- **One conflated queue.** Additional triggers cost at most one waiting run, not one run each.
- **Tombstones imply deleted objects.** The storage object is removed before the tombstone is
  written, which is what lets the reconcile ignore tombstones on later pulls instead of deleting a
  missing object forever.

---

## 6. Decisions for the owner

| ID | Question | Recommendation |
| :--- | :--- | :--- |
| **D1** | Should a failed status read be silent (current) or claim a delay? | Keep silent; revisit only if the database can fail in normal operation. |
| **D2** | Should the warning count rows or distinct stickers? | Keep rows, keep the noun "changes". |
| **D3** | Is five minutes the right cadence, and should it be user-visible? | Keep five minutes; no user setting until someone asks for one. |

---

## 7. Verification

### Compile and tests (not runnable in this sandbox)

```bash
./gradlew :core:data:allTests :core:domain:allTests \
          :feature:chat:impl:allTests :feature:profile:impl:allTests detekt assembleDebug
```

New coverage added by this branch:

| Test | File | Asserts |
| :--- | :--- | :--- |
| `StickerBackupStatusPolicyTest` (6) | `core/data/src/commonTest/.../sticker/StickerBackupStatusPolicyTest.kt` | the whole status table, including offline-beats-failure and `pendingChangeCount` |
| `aDelayedBackupIsShownAndItsRetryReachesTheSynchronizer` | `feature/chat/impl/.../ui/ChatViewModelTest.kt` | status reaches `ChatUiState`; `RetryStickerBackup` calls the use case |
| `the sign-out confirmation carries the number of sticker changes…` | `feature/profile/impl/.../ProfileAccountDeletionViewModelTest.kt` | pending count reaches `ProfileUiState`; confirming still signs out |
| `an up-to-date sticker library leaves the sign-out confirmation unchanged` | same | zero pending keeps the normal copy |

### Manual acceptance matrix

| # | Scenario | Expected |
| :--- | :--- | :--- |
| 1 | Airplane mode, create a pack | Picker shows **Backup delayed**, "1 change is only on this device until you are online", no Retry button |
| 2 | Reconnect | Card switches to **Backing up 1 change…**, then disappears |
| 3 | Kill the app mid-upload, reopen | Card still reports the change (flag survived), then clears |
| 4 | Second device, app open, create a pack on device A | Device B shows the pack within 5 minutes without being touched |
| 5 | Second device, background → foreground | Device B pulls immediately on resume |
| 6 | Sign out with pending changes | Dialog is destructive: "… N sticker changes have not been backed up yet … is lost when you log out", confirm reads **Log out anyway** |
| 7 | Sign out with nothing pending | The original dialog and copy, unchanged |
| 8 | VoiceOver / TalkBack on the picker | The card announces itself once per state change (polite live region) and the Retry button reads "Retry backing up the sticker library" |
| 9 | 16 → 17 upgrade with an existing library | No duplicate uploads; pending clears on the first reconcile |
| 10 | Clock moved backwards | Nothing re-uploads: precedence is row timestamps, and the pending flag is not time-based |

---

## 8. Expert verdicts

**Senior UI designer.** The card borrows the picker's own surface language (`surfaceContainerHigh`,
`shapes.large`) instead of a Material banner, sits on the same 16 dp gutter as the header, and
carries one 12 dp spinner / one 16 dp icon — the visual weight of a footnote, which is what a
background job deserves. Three states, one of which is *nothing*: that restraint is the design.
Risk: on a very narrow screen the count line wraps to three lines (`maxLines = 3` with ellipsis);
acceptable, and the copy is short by construction.

**Senior UX designer.** The feature never blocks: the library is usable offline, the retry is
optional, and the sign-out dialog informs instead of trapping. The wording answers *what will
happen* ("only on this device until you are online"; "lost when you log out") rather than
describing the machinery, and the destructive rename of the confirm button makes the cost explicit
at the moment of decision. The five-minute pull is invisible when there is nothing to say — no
"synced" badge, no toast, no spinner in the shelf. That is the correct default for a background
promise.

**Senior Compose Multiplatform developer.** The picker change is additive and state-driven: one
new parameter threaded through `ChatStickerSheets` → `StickerPickerSheet` → the row, with no
side effects in composition and no `LaunchedEffect`. `animateContentSize` keeps the shelf from
jumping between states; the row is a polite live region, so a screen reader hears the transition
instead of discovering it. All colours come from `MaterialTheme.colorScheme`; nothing is
hard-coded and nothing bypasses `MetoSpacing`. The dialog reuses `MetoAlertDialog`'s `tint` and
`MetoDialogAction.isDestructive` instead of a bespoke destructive dialog. The one gap is test
coverage of the widget itself (P2-4): its decision logic is now extracted into
`stickerBackupCardStateOf` and covered by `StickerBackupCardStateTest`, while the rendering still
needs a repo-wide `runComposeUiTest` harness rather than a local shortcut.

**Senior Kotlin developer.** The port (`StickerBackupRepository`, two methods) keeps
`StickerLibraryRepository` at eleven members and lets the profile depend on the status alone —
correct interface segregation under §6 of the rules. `StickerBackupStatus` is a sealed interface
with `pendingChangeCount` as a single derived property, so no caller re-implements the mapping.
Coroutines: one conflated channel, one mutex, `isCurrent()` re-checked before every write,
`CancellationException` rethrown, backoff interruptible by `withTimeoutOrNull`. The three P1
defects were all in edge branches of one long function — a sign that `pushLocalItem` /
`restoreItem` deserve a small extracted "backup object" helper next time this file changes.

**`engineering-realtime-collaboration-engineer`.** Refusing a Realtime channel is the right call
for this data class: the library is low-churn, user-scoped, and already has a durable pull path
that must exist anyway for cold starts (Realtime does not replay history). The 5-minute cadence is
a staleness *bound*, not a sync mechanism, and the foreground trigger makes the common case feel
instant. If realtime is ever wanted, it should arrive as an invalidation hint ("rows changed, pull
now"), never as the data path.

**`engineering-database-reliability-engineer`.** The migration is safe in the failure direction:
`DEFAULT 1` over-reports pending rather than under-reporting, and the reconcile clears an identical
row without an upload, so an upgrade re-reads metadata but does not duplicate a byte. The flag is
monotone in the dangerous direction (a failed write leaves it set) and is only cleared after the
cloud accepted the row. Blank-path tolerance and canonical-path normalisation remove the two ways
a single bad row could starve every other row. Recommendation for the next migration: a
`backup_pending = 0`-scoped partial index if libraries ever grow past a few thousand stickers;
`COUNT(*)` on a boolean column is fine at today's sizes.

---

## 9. Files touched

`core/model/.../sticker/StickerBackupStatus.kt` (new) · `core/domain/.../sticker/StickerBackupRepository.kt`,
`ObserveStickerBackupStatusUseCase.kt`, `RequestStickerBackupUseCase.kt` (new) ·
`core/domain/.../di/DomainModule.kt` · `core/data/.../sticker/StickerLibraryBackupSynchronizer.kt`
(rewritten), `StickerBackupStatusPolicy.kt` (new), `OfflineFirstStickerLibraryRepository.kt` ·
`core/data/.../di/DataModule.kt` · `core/database/.../dao/StickerLibraryDao.kt`,
`entity/StickerPackEntity.kt`, `entity/StickerPackItemEntity.kt`, `MetoDatabase.kt`,
`MetoDatabaseMigrations.kt` · `feature/chat/impl/.../ui/ChatContract.kt`, `ChatViewModel.kt`,
`ChatStickerUseCases.kt`, `sticker/ChatStickerSheets.kt`, `sticker/picker/StickerPickerSheet.kt`,
`sticker/picker/StickerBackupStatusRow.kt` (new), `composeResources/values/strings.xml` ·
`feature/profile/impl/.../ui/ProfileContract.kt`, `ProfileViewModel.kt`, `ProfileSections.kt`,
`ProfileScreen.kt`, `di/ProfileFeatureModule.kt`, `composeResources/values/strings.xml` ·
tests: `StickerBackupStatusPolicyTest.kt` (new), `ChatViewModelTest.kt`,
`FakeStickerBackupRepository.kt` (new, `feature:chat`), the four `Profile*ViewModelTest.kt`,
`FakeStickerBackupRepository.kt` (new, `feature:profile`) · docs: ADR 0041 (new), ADR 0012
addendum, this review.
