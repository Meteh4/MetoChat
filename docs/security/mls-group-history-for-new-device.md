# P04-036 — a newly linked device gets three kinds of epoch, and the UI has a name for one of them

**Box:** `P04-036 [IMPL]` — *Define group-history behavior for a newly linked device.*
**Acceptance:** *the client distinguishes future epochs, explicitly transferred history, and unavailable old epochs.*

Measured 2026-11-17 against the shipped tree, no build. Every figure below is pinned by
`tools/verify-mls-group-history-for-new-device.py`.

## The short answer

The client distinguishes **two** of the three. It has a name for the epoch that predates the
device, and it has no name at all for an epoch that arrives after it — the two get the *same*
`MessageError`, because one enum is collapsed at the point of use. The third kind, "explicitly
transferred history", does not exist in any form: not a type, not a string, not a call site.

So the acceptance is not met, and the reason is precise enough to fix.

## What the client can say

`GroupEpochAccess` (`core/model/.../message/GroupEpochAccess.kt`) has **4** members and is the
right shape for the job:

| member | meaning |
|---|---|
| `Openable` | this leaf's group state covers the epoch, so an open is possible |
| `BeforeThisDevice` | the epoch predates this leaf's join |
| `OutsideRetainedEpochs` | the epoch is older than the retained window, message keys gone |
| `Unknown` | no local record; claim nothing either way |

`MlsLeafEpochReach` (`core/data/.../e2ee/MlsLeafProcessingStore.kt`) has the same **4** shape and
maps 1:1 onto it at `OfflineFirstMessageRepository.kt:710-716`.

The enum is correct. The consumption is where it falls apart.

## One member is read, three are not

`DecryptMessageUseCase.kt` makes exactly **1** comparison against that enum:

```kotlin
if (access == GroupEpochAccess.BeforeThisDevice) {
    return AppResult.Failure(MessageError.HistoryBeforeThisDevice)
}
val opened = runCatching { repository.openGroupMessage(stored) }.getOrNull()
    ?: return AppResult.Failure(MessageError.DecryptionFailed)
```

`OutsideRetainedEpochs` falls into that second line. So the message that was *never addressed to
this device* and the message whose *keys were deliberately destroyed by retention policy* produce
**different** outcomes — good — but the second and the fourth are:

```
OutsideRetainedEpochs -> DecryptionFailed
Unknown               -> DecryptionFailed
Openable + open fails -> DecryptionFailed
```

**3** distinct states share **1** user-visible string:

> *This device could not open the message. It may be for another device, a lost private key, or
> damaged data.*

Read that wording next to the state it is used for. A message older than the retention window was
not damaged and is not "for another device" in the sense the string implies — its keys were
**deleted on purpose, by this app, under a documented policy** (ADR 0085, `P04-033`). The string
itself names the retention cause as "a lost private key", which is the one thing it is not.

The page for `P04-038` would be the place a dedicated unavailable-history state belongs. This box
is only about the *distinction*, and the distinction is not made.

## The three kinds, measured

| acceptance term | type exists | produced | reaching a surface |
|---|---|---|---|
| **future epochs** | no | — | — |
| **explicitly transferred history** | **no** | **0** | **0** |
| **unavailable old epochs** | yes, `OutsideRetainedEpochs` | yes, via `reachFor` | **no** — collapsed into `DecryptionFailed` |

### "Future epochs" has no state because it cannot occur

This is the finding that is easy to miss, and it is why the first row is not a bug.

`reachFor` (`MlsLeafProcessingStore.kt:91-95`) is:

```kotlin
internal fun MlsLeafConversationProcessing.reachFor(epoch: Long, currentEpoch: Long?): MlsLeafEpochReach = when {
    epoch < joinedEpoch -> MlsLeafEpochReach.BeforeThisLeafJoined
    currentEpoch != null && currentEpoch - epoch > MAX_RETAINED_PAST_EPOCHS -> MlsLeafEpochReach.OutsideRetainedEpochs
    else -> MlsLeafEpochReach.Reachable
}
```

There is **no** `epoch > currentEpoch` arm. An epoch ahead of local state falls through to
`Reachable`, which is the *optimistic* default — the code says "an open attempt is possible" about
an epoch it has never seen. That is tolerable for a sender-race (the open then fails and reports
`DecryptionFailed`), but it means the client cannot tell "this is the future" from "this is mine".

`probe` count: **0** sites compare an incoming `groupEpoch` against a locally known current epoch
before choosing a message. The comparison happens inside `reachFor`, in the *other* direction.

So "future epochs" is not distinguished. It is absorbed by the optimistic branch, and the
optimistic branch is indistinguishable from the success path.

### "Explicitly transferred history" does not exist

Searched for any carrier of the concept across `core/`, `feature/`, `shared/`, `androidApp/`,
`desktopApp/`, `iosApp/`:

```
transferHistory     0
HistoryTransfer     0
importHistory       0
ShareHistory        0
shareHistory        0
Backfill            0   (history sense; 3 hits are device-session rows)
Transfer           18   (file/share transfer, device-link QR, VT pixel transfer — none history)
```

**0** production call sites can transfer an epoch key or a decrypted history to a newly linked
device, and **0** types name the concept. The design *says* this is out of scope — `GroupEpochAccess`'s
own doc comment reads *"A new leaf gets future epochs; nothing here re-sends or re-encrypts an old
message for it"* — but the acceptance asks the client to **distinguish** transferred history as one
of three outcomes, and a category that can never be produced does not need distinguishing.

This is the same shape as `P04-021`: an acceptance clause that holds **vacuously** because the
thing it constrains does not exist.

## What this box would need

Two independent pieces, and they are not the same size:

1. **Cheap and in-tree:** read `OutsideRetainedEpochs` and `Unknown` in `DecryptMessageUseCase`
   and give them their own `MessageError` seats. Three states, three names, one string each. This
   is a model + string + mapping change with no native surface — it could be built and tested here
   if a Kotlin toolchain existed.
2. **Expensive and out of scope:** an actual history-transfer design. That is `P08` / ADR 0079
   territory, and nothing in this tree starts it.

The box closes when (1) lands and the box's wording is either satisfied by (1) alone or amended to
say that transferred history is deliberately unreachable. Doing (1) and calling the box closed
without saying which would be the dishonest version: the acceptance names three, and the third
would still be a category with no producer.

## What must not be recorded

- **Not** "the client distinguishes unavailable history." It has the enum member; the user-visible
  error is `DecryptionFailed`, and no user can tell the two apart.
- **Not** "future epochs are handled." There is no arm for them; `reachFor` is optimistic by
  omission.
- **Not** "history transfer is forbidden for security reasons." Nothing forbids it — nothing
  implements it. A policy that has never been enforced is not a policy.

## Layer status

| layer | state |
|---|---|
| Kotlin source | read and measured |
| Rust source | not involved |
| Rust build | not run |
| Kotlin build | **not run** — no JDK/toolchain in this environment |
| device | not exercised |

Nothing on this page was executed. The figures are source measurements, and the gate that pins
them runs on the source, not on a binary.

## Related

- `P04-038` — the unavailable-history *state* (this box's `OutsideRetainedEpochs` collapse is its
  input).
- `P04-033` / ADR 0085 — the retention policy that creates `OutsideRetainedEpochs`.
- `P03-047` — the `BeforeThisDevice` half, already closed.
- `P04-021` — the other acceptance in this series that holds vacuously.
