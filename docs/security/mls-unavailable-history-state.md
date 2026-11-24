# P04-038 — the reason is recorded precisely and the user is told nothing precise

**Box:** `P04-038 [IMPL]` — *Add a clear unavailable-history state for deleted past-epoch secrets.*
**Acceptance:** *the UI does not fabricate plaintext or accept an unauthenticated forwarded key.*

Measured 2026-11-17 against the shipped tree, no build. Every figure below is pinned by
`tools/verify-mls-unavailable-history-state.py`.

## The short answer

Both halves of the acceptance **hold**, and the box is still open, because the acceptance asks only
that the UI not do two bad things. It does not ask the UI to do the good thing, and the roadmap's
demand — *a clear unavailable-history state* — is the good thing.

So this is the rare box where the stated acceptance is fully satisfied and the title is not. The
sentence a user needs does not exist, and the code says so in a comment.

## Half one: no fabricated plaintext

A message whose epoch secrets were deleted by retention is **not** opened, not partially opened, and
not guessed at. `DecryptMessageUseCase` gates on `GroupEpochAccess` before touching the payload:

```kotlin
val access = suspendRunCatching { repository.groupEpochAccess(stored.conversationId, groupEpoch) }
    .getOrDefault(GroupEpochAccess.Unknown)
if (access == GroupEpochAccess.BeforeThisDevice) {
    return AppResult.Failure(MessageError.HistoryBeforeThisDevice)
}
val opened = runCatching { repository.openGroupMessage(stored) }.getOrNull()
    ?: return AppResult.Failure(MessageError.DecryptionFailed)
```

`OutsideRetainedEpochs` falls into the second branch and becomes `DecryptionFailed`. Nothing is
invented. The row stays sealed and the stored ciphertext is never rewritten.

**0** production sites fabricate or reconstruct plaintext for an unavailable epoch.

## Half two: no unauthenticated forwarded key

The one key-import surface in the tree is a **backup/reinstall** path (`P03`), not a message path:

- `importKeyBundle` / `importKeyBundleAsLinkedDevice` (`CryptoPlatform.kt:455-470`) parse a
  `KeyBundle` — `deviceId, publicKey, privateKey, createdAt` — and install it as this installation's
  identity.
- The bundle carries **no signature** and is accepted on the strength of being parseable, which is
  how a password-protected backup is meant to work: the password *is* the authentication. Nothing
  arrives from a peer.

No path accepts a key forwarded by another person for a past epoch: **0** carriers names a forwarded
key, and the only inbound key material the message path trusts is `e2eePeerKeys` behind a pin
check. So the acceptance's second clause is satisfied by the absence of the feature.

That absence is the same shape `P04-065` recorded. Worth stating plainly rather than letting it read
as a control.

## The missing state, measured

`MlsLeafRefusalReason` has **4** members and the middle one is exactly right. `GroupEpochAccess`, the
public enum the use case reads, has **4**:

| member | meaning |
|---|---|
| `BeforeThisLeafJoined` | the epoch predates this leaf |
| `OutsideRetainedEpochs` | the keys were deleted by retention |
| `GroupStateUnavailable` | no local group state |
| `ForkSuspected` | the local tree diverged from the committed roster |

The ledger knows the reason precisely. The user is told `DecryptionFailed`:

> *This device could not open the message. It may be for another device, a lost private key, or
> damaged data.*

Every one of those three guesses is **wrong** for a retention-expired message: it is not for another
device, no private key was lost, and nothing is damaged. The keys were deleted on purpose, by this
app, under ADR 0085.

Measured: `OutsideRetainedEpochs` reaches a `MessageError` **0** times. There are **2**
`MessageError` members for this family (`HistoryBeforeThisDevice`, `KeyUnavailable`) and neither
names retention.

## The code already says where this is supposed to land

`DecryptMessageUseCase.kt:76-78`:

> *An `OutsideRetainedEpochs` answer means the keys are gone: the ordinary failure stays correct
> there, and the leaf ledger keeps the precise reason for the surface **P03-054** builds.*

So the decision is not "nobody thought about it". The precise reason is deliberately parked for a
different box. This box is the one that names the user-visible state, and `P03-054` has not built it.

## What closes this box

1. A `MessageError` seat for retention-expired history — distinct from `HistoryBeforeThisDevice`
   (which means "before you joined") and from `DecryptionFailed` (which means "something is wrong").
2. A string that says the truth: the message is older than the retention window, the keys were
   removed by policy, and no action by the user recovers it.
3. `DecryptMessageUseCase` reading `OutsideRetainedEpochs` — a **second** comparison against
   `GroupEpochAccess`, which is `P04-036`'s item too. The two boxes share one edit.

None of that needs a toolchain or a native export. This box is **not** blocked on `P04-021`.

## What must not be recorded

- **Not** "unavailable history is surfaced." The ledger knows; the user does not.
- **Not** "the UI is correct because it says nothing." Saying nothing is the conservative default,
  not a state. A user who sees *"damaged data"* about deliberately-deleted keys will report a bug
  that does not exist.
- **Not** "forwarded keys are rejected." No forwarding exists. Rejection is by absence.

## Layer status

| layer | state |
|---|---|
| Kotlin source | read and measured |
| Rust source | not involved |
| Rust build | not run |
| Kotlin build | **not run** |
| device | not exercised |

Nothing on this page was executed. The figures are source measurements.

## Related

- `P04-036` — the same `GroupEpochAccess` is read once and has four members; this box is the
  retention member of that finding.
- `P04-033` / ADR 0085 — the retention policy that creates the state.
- `P03-054` — the surface the code comment defers to.
- `P04-060`, `P04-065` — the other boxes where an acceptance holds because the operation is absent.
