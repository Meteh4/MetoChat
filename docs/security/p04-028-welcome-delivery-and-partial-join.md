# P04-028: Welcome delivery is tracked per leaf and resumes, but a partial join is not visible

**Box:** P04-028. **Written:** 2026-11-17. **Status:** `[ ]` **open on one of three clauses.**
**Owned by:** `tools/verify-p04-welcome-delivery-visibility.py`.

The box asks for three things in two sentences. Two are built and have been for some time; the
third is not, and it is the one a user would notice.

> **Track per-epoch Welcome delivery and join completion by leaf.** *Acceptance:* a partially joined
> member set is visible and can resume without duplicating committed Adds.

MEASURED: `MlsWelcomeAcknowledgement` identity fields = 6 (conversation, receipt, group, epoch, commit
hash, device); coordinator reads of `.joined` in production = 4; join-state surfaces outside the store
= 0; acknowledgement operations = 4 (enqueue, markJoined, pending, delete), each declared on the
interface and implemented once

## 1. What is built

**Per-leaf, per-epoch tracking.** `MlsWelcomeAcknowledgementStore` keys an entry by six values. Two
devices added in the same epoch are two entries; the same device re-added in a later epoch is a third.
Nothing about the key is group-wide, which is what the box's first word asks for.

`joined: Boolean` is the completion flag, and `markJoined` is the only writer.

**Resume without duplicating committed Adds.** `MlsDeviceLifecycleCoordinator` reads the store at four
production sites. The one that matters is `:805`:

```kotlin
val stagedForConversation = pending.filter {
    !it.joined && it.conversationId == conversationId
}
```

An unjoined staged receipt is walked through bounded pages of the commit log
(`loadGroupCommitEventPage`) until the **exact** receipt is found — matched on epoch, commit hash and
receipt id, not on the sequence cursor. The comment there is explicit: *"the sequence cursor is never
treated as MLS state."* A retry therefore re-acknowledges the original Welcome rather than
manufacturing a second Add.

Duplication is blocked from the other side too: `MlsAtomicCommit` carries a `MlsDedupeMarker` that is
made durable in the same transaction as the commit and cleared only on commit, so a crash between the
two does not leave a commit that can be replayed as new.

## 2. What is not built, and what "visible" would mean

The middle clause — **"a partially joined member set is visible"** — has no implementation. The
state exists and is correct; nothing reads it for a human.

- Nothing outside `MlsWelcomeAcknowledgementStore` and the coordinator's retry loop reads `joined`.
- `feature/` contains 37 mentions of "Welcome", and every one is either the Welcome *screen* or the
  groups list's empty state: `showWelcomeEmpty`, `isWelcomeEmpty`. Neither says which leaves joined.
- There is no member list that distinguishes "added, Welcome committed" from "added, Welcome not yet
  applied".

So a group can hold: A, B, and C — where C is in the committed member set, C's Welcome was committed
by the DS, and C has never applied it. To A, the group looks complete. If A sends, C cannot read it,
and nothing in the product says why. That is the same shape as `P04-022`'s fieldless refusal: the
information exists at exactly one layer and is discarded before anyone can act on it.

## 3. Why this box stays open

Closing it would record "visible" as done. It is not done, and its absence is a user-facing silence,
not an internal detail. The two implemented clauses are real and load-bearing — they are the reason a
Welcome sent to an offline device is resumed instead of lost — and they should be credited as such
rather than held hostage to the missing third.

The gap is small in code terms: a member list that reads `joined` for the current epoch and marks the
unjoined leaves. It is not attempted here because it is a UI decision (badge? muted row? warning on
send?) that belongs to the owner, not to a static gate.

## 4. How the gate can be wrong

Two ways, both now covered by tests:

- **A surface appears.** If someone adds `partiallyJoinedLeafIds` or `awaitingJoinCount` anywhere in
  `feature/`, `shared/`, or a platform app, the gate goes red and says to re-measure. The box may then
  become closable.
- **A root disappears.** An earlier version of this scan looked in `app/`, which does not exist in this
  repository, and would have counted zero surfaces in a directory that was never there. The gate now
  asserts each UI root exists before reporting a zero.

The most recent defect was in the gate itself: it matched whole words (`\bpartiallyJoined\b`), so the
compound names a real implementation would use — `partiallyJoinedLeafIds`, `partialJoinState` — slipped
through. It is the one class of bug that makes a "not built" gate dangerous, because the gate keeps
passing after the thing it guards has been built. The pattern is now stem-based.
