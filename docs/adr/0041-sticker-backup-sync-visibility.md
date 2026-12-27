<!--suppress SpellCheckingInspection -->
# ADR 0041: Sticker backup visibility — bounded staleness without a realtime channel

- **Status:** Accepted
- **Date:** 2026-10-22
- **Supersedes:** nothing. **Widens:** [ADR 0012](0012-sticker-library-backup.md) (addendum below).

## Context

ADR 0012 made the sticker library local-first: packs and files are written to Room and to the
device's sticker directory first, and a background synchronizer copies them to the signed-in
user's private Supabase tables and bucket. It also decided, on purpose, that the backup is
**eventually consistent, not realtime** (§3 and the Consequences section): a second device learns
about a change at its next trigger — startup, reconnection, or a local mutation on that device.

That is correct for durability but wrong for the person holding the second device. Two concrete
complaints follow from it:

1. A device left open (a tablet on a desk, a desktop window) can show a stale library for as long
   as it stays open, because none of the three triggers fires.
2. Nothing tells the user whether a change is already in the account. Signing out erases the
   device copy (ADR 0012 §5, account isolation), so changes made while offline and not yet
   uploaded are lost — silently, at the exact moment the user is least able to check.

The ask was "reconcile more often, or realtime". A Supabase Realtime subscription on
`sticker_packs` / `sticker_pack_items` would satisfy the second half, but it would contradict
ADR 0012 §3, add a permanent websocket for data that changes rarely, and still not solve the
sign-out case (the socket says nothing about rows that never reached the server). This ADR takes
the first half and makes the remaining staleness explicit and bounded.

## Decisions

### 1. No realtime channel for the library; four independent triggers instead

The backup stays pull-based and asynchronous. A reconcile is requested by:

| Trigger | Why |
| --- | --- |
| A local pack or sticker mutation | The existing ADR 0012 behaviour; uploads as soon as it happens. |
| `combine(owner.userId, network.isOnline)` becoming available | Startup, reconnection, account switch — the cases ADR 0012 already named. |
| The app returning to the foreground | Picking the device up is when a person expects it to be current. |
| A periodic pull every 5 minutes while the app is in the foreground | A device left open catches up without being touched. The loop skips a tick while a reconcile is already running. |

The timer is not a `while (isActive) { delay(…) }` loop that checks a flag: it is driven by
`isAppInForeground` through `collectLatest`, so leaving the foreground cancels the pending delay.
A backgrounded app must not wake every five minutes to discover it has nothing to do — the pull
exists for a device the user is looking at.

The pull interval is a constructor parameter (`pullInterval`), so tests and future tuning do not
need a rebuild of the class. Five minutes is a deliberate compromise: frequent enough that a
second device is rarely more than one coffee behind, rare enough that an idle chat screen does not
poll a server 288 times a day per account.

Requests are conflated through a `Channel(CONFLATED)`, so any number of triggers cost at most one
waiting run; the running reconcile holds a `Mutex` and re-checks the owner and the connection
before every write. A manual retry interrupts the retry pause instead of waiting it out.

### 1a. A pass belongs to the account that asked for it

Signing out publishes `owner = null` and then erases the database and the sticker directory. A pass
that was already inside a network call would otherwise come back and write a row after the erase,
undoing it for a few milliseconds (and, on an account switch, writing one account's row into the
other's library). Two mechanisms close that window:

1. **Cancellation.** Each pass runs as a child job of a `coroutineScope` that races it against
   `owner.userId.first { it != userId }`; the loser is cancelled, so a suspended network or Room
   call cannot resume. The consumer treats an abandoned pass as neither success nor failure: there
   is nothing left to retry, and reporting "delayed" for an account that signed out would be a lie.
2. **A last check before each write.** The writes that follow a remote call
   (`markPackBackedUp`, `markItemBackedUp`) re-check the owner and the connection immediately
   before touching Room, in case a resume and an owner change were dispatched together.

### 2. "Pending" is a durable per-row flag, not a timestamp heuristic

Room 17 adds `sticker_packs.backup_pending` and `sticker_pack_items.backup_pending`
(`INTEGER NOT NULL DEFAULT 1`). Every local mutation sets the flag; it is cleared only by
`markPackBackedUp` / `markItemBackedUp`, after the cloud accepted the row (metadata upsert and,
for stickers, the bytes). Rows that arrived from the backup are inserted with the flag already
clear, and a reconcile that finds an identical cloud row clears a leftover flag — so the 16 → 17
migration's default (`1`, "assume nothing is backed up") heals on the first successful pass
without uploading anything.

A "last successful sync" timestamp was rejected: it is wrong after a clock change, wrong after a
restore from an older backup, and cannot describe *how many* changes wait. The flag is honest
across a process death, a restart and a lost connection, which is exactly the sign-out case.

### 3. The status is derived, narrow, and shared by both surfaces

`StickerBackupStatus` (`core:model`) is `UpToDate`, `BackingUp(pendingChanges)` or
`Delayed(pendingChanges, Offline | Retrying)`, produced by a pure function
`stickerBackupStatusOf(pendingChanges, isOnline, lastAttemptFailed)`:

- no pending rows → `UpToDate`, even if a pull is running or the last pull failed;
- offline → `Delayed(Offline)`;
- online but the last attempt failed → `Delayed(Retrying)`, cleared only by a successful
  reconcile so the label does not flicker between attempts;
- otherwise → `BackingUp(n)`.

It is exposed through a new `StickerBackupRepository` port (`observeBackupStatus()`,
`requestBackup()`), not by widening `StickerLibraryRepository`. The synchronizer keeps the status
as one hot `StateFlow` (`stateIn(applicationScope, Eagerly, UpToDate)`), so the picker, the profile
notice and the sign-out guard share a single subscription instead of each re-running Room's two
count queries, and a screen that appears already has the current value. `Eagerly` rather than
`WhileSubscribed` is deliberate: the value must be right on the first frame, and the two count
queries are the cheapest reads in the database. Screens that only report the
status — the sign-out guard — must not depend on the whole library (interface segregation, §6 of
`PROJECT_RULES.md`). `OfflineFirstStickerLibraryRepository` asks for a backup after each mutation;
the synchronizer implements the port and is the only thing that knows a status exists.

### 4. The UI speaks only while the backup is behind

The picker draws one quiet card above the sticker grid, and only when the status is not
`UpToDate`: a small spinner and "Backing up N changes" while it is working, and "Backup delayed"
with the count, the reason and a **Retry** action while it is not. The card is a polite live
region and animates its size between states. Nothing is shown when everything is saved: a badge
that always says "synced" is noise, and a false alarm is worse than silence.

The profile reads the same status twice, for two different jobs. Above the log-out button it draws
the same notice the picker would — count, reason, and a **Sync now** action only in the state a tap
can improve — so a backlog is visible to someone who never opens a sticker picker. The sign-out
confirmation uses it as a guard: while `pendingChangeCount > 0` it replaces its body with the count
and the consequence ("… is lost when you log out"), wears the error tint, and renames its confirm
action to "Log out anyway". It stays a confirmation, not a block: the user may still leave, but not
by accident.

### 5. Failures are retried, and are the only thing that makes the status "delayed"

A reconcile catches `Exception` (never `CancellationException`), logs, sets
`lastAttemptFailed = true` and returns; the consumer backs off 2 s → 4 s → … → 30 s and retries
while the account is still current and online. A request that is actually queued clears that
verdict first: the card turns back into "backing up" on the tap, which is the answer R-FB-1 asks
for, instead of looking inert until the attempt is over. While offline the request is not queued,
so the honest answer stays "delayed". The retry pause is interruptible by a new request
(a manual retry, a reconnection), which restarts the loop at 2 s. A blank storage path — a
tombstone written elsewhere without an object — is a no-op rather than an error, so a row that
never had bytes cannot stall the whole library. The same principle applies to every check on data
written by another client: a path outside the account's folder, a MIME type this build does not
know, a size the bucket would refuse — each is logged and skipped for that row, not raised as a
failure of the pass. Only transport and database errors fail the reconcile, because only those can
succeed on a retry.

The object's deletion always precedes its tombstone's upload (`pushLocalItem` deletes the old
path, the canonical path and only then upserts the tombstone; the pack-deletion cascade does the
same). A cloud tombstone therefore means "this object is already gone", and later pulls need no
storage call for it. Without that invariant every deleted sticker would cost one DELETE per pull,
forever, because tombstones are kept in both stores by design (ADR 0012 §3).

## Alternatives considered

- **Supabase Realtime on the two tables.** Rejected: contradicts ADR 0012 §3 and R-OFF-11, adds a
  permanent connection for low-churn data, and would still need the pull path for rows uploaded
  after the subscription started (Realtime does not replay history on a cold start).
- **Poll every 30 s.** Rejected: 2 880 requests a day per idle device for a library that changes
  a few times a week; the writes it would find are already bounded by the mutation trigger.
- **Upload synchronously in the mutation.** Rejected: breaks the offline-first promise (a sticker
  import would block or fail on a plane) and duplicates the reconcile's conflict rules.
- **A global `lastSyncedAt` in `MetadataEntity`.** Rejected for the reasons in decision 2; it also
  cannot distinguish "nothing changed" from "the upload failed half way".
- **Blocking sign-out while pending.** Rejected: the user owns the device and the data; the
  warning is the honest instrument, a block turns a stale connection into a trap.

## Consequences

- Room schema 17 (`MIGRATION_16_17`); every existing row starts pending and clears on the first
  successful reconcile without re-uploading unchanged content (`restoreItem` skips an identical
  local copy, and `pushLocalItem` compares path, MIME type and size before uploading).
- `core:data` gains an eager singleton (ADR 0012's synchronizer) so the sign-out guard has a
  status before any chat is opened. Koin's `binds` exposes it as `StickerBackupRepository`.
- The library remains usable and complete offline; the backup is still asynchronous and private.
  Deletion tombstones still win, and signing out still erases the device copy.
- Staleness on a second device is bounded by the pull interval plus the foreground trigger, not
  eliminated. The UI says so with numbers instead of implying realtime.
- Cost: one metadata round trip per pack and per item page every five minutes while the app is
  open and foregrounded, and no traffic at all while it is backgrounded or offline.
- `createMetoDatabase()` now falls back to a destructive migration **on downgrade only**
  (`fallbackToDestructiveMigrationOnDowngrade`). An upgrade with a missing or failing migration
  fails loudly instead of dropping the outbox, which holds messages that exist nowhere else. The
  exported Room schemas are still not committed — no build with a JDK has run since version 17 —
  so `MetoDatabaseMigrationTest` guards the migration chain and the 16 → 17 SQL directly, and
  `core/database/schemas/README.md` records the one remaining step.

## Verification

`./gradlew :core:data:allTests :core:database:allTests :feature:chat:impl:allTests
:feature:profile:impl:allTests detekt` plus the manual matrix in
`docs/reviews/2026-10-22-sticker-backup-sync-review.md` §7 (file removed in the 2026-12-27 cleanup; see git history). The status policy is covered by
`StickerBackupStatusPolicyTest`; the triggers, the abandoned pass, the foreground-only timer and the
shared status by `StickerLibraryBackupSynchronizerTest`; the card's decisions by
`StickerBackupCardStateTest`; the migration chain by `MetoDatabaseMigrationTest`; and the picker,
the profile notice and the sign-out guard by `ChatViewModelTest` and the profile view-model tests.
