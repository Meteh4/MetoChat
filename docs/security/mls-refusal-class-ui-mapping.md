# P04-022 — the refusal classes that reach the UI as one word

**Box:** P04-022 — left OPEN on purpose (the diagnostics know five distinct refusal causes; the
user-facing error has no member for any of them).

**Demand:** Map refusal classes to distinct domain/UI outcomes.

**Acceptance:** a temporary epoch race is not shown as an irreversible encryption defect.

The demand asks for a mapping. The acceptance names the one case where the absence of that mapping
does visible harm: a race that resolves itself on retry is presented as a permanent failure. Both
halves are measurable, and they fail together at a single line.

## 1. The information exists and is thrown away one line later

`MlsOutgoingMessageSender` already distinguishes its refusals. It logs **six** distinct
`MlsFailureCode` values across its thirteen `MlsOutgoingCommitResult.Refused` returns —
`ProviderUnavailable` (5 sites), `StaleEpoch` (2), `InvalidInput` (2), `CredentialUnavailable` (1),
`ConfirmationUnknown` (1), `AlreadyExists` (1) — and every one of them returns the *same*
`data object Refused` at
`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt:221`.

The type carries no field, so the reason is structurally unable to leave the function. This is the
P04-021 finding arriving from the other side: there, a vocabulary existed with no caller; here, a
caller exists with a vocabulary of one word.

## 2. The acceptance's own case is the clearest instance

The epoch race the acceptance is about is detected in three places, and each of them names it:

- `MlsOutgoingMessageSender.kt:475-482` — `candidate.epoch != conversation.checkpoint.epoch`, logged
  as `code=${MlsFailureCode.StaleEpoch.value}` before returning `Refused`.
- `MlsOutgoingMessageSender.kt:503-509` — the post-preparation revalidation ("committed leaf
  checkpoint changed before atomic write"), logged as `StaleEpoch`, returning `Refused`.
- `MlsOutgoingMessageSender.kt:463-473` — a candidate the native layer would not bind, logged as
  `InvalidInput` and also `Refused`.

The two `StaleEpoch` sites are transient by construction: the next attempt re-resolves the
directory and builds a fresh candidate against whatever epoch is current. That is exactly what
P04-019 measured — there is no cache to go stale. So the code knows a retry will succeed, logs that
it knows, and then hands the caller a value that says nothing.

## 3. What the caller does with it

`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OfflineFirstMessageRepository.kt:1986-1987`
is the whole mapping:

```kotlin
MlsOutgoingCommitResult.Refused -> {
    fail(store, clientId, MessageError.EncryptionFailed)
    return
}
```

`MessageError.EncryptionFailed` is documented in
`core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/message/MessageError.kt:116-118` as
"the content could not be encrypted, so nothing was sent (never send plaintext)". Its **26**
production producers make it the most-reused MLS failure value in the tree, and they are spread
across all three layers a message passes through: **22** in
`OfflineFirstMessageRepository.kt`, **2** in `ForwardDrafts.kt` (core:domain), and **2** in
`MessageErrorText.kt` (feature:chat, the layer that turns the value into a string the user reads).
None of them distinguishes a retryable epoch race from a permanently unencryptable payload — and the
UI layer, which is where the acceptance's clause would become visible, has nothing to distinguish
with.

That is the acceptance, violated: a temporary epoch race is rendered as `EncryptionFailed`, which is
the exact name of the irreversible category the acceptance forbids.

## 4. The vocabulary has no seat for the transient case

`MessageError` has **27** members. They include a precise, well-written member for nearly every MLS
fact the tree can establish, and each one is cited from
`core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/message/MessageError.kt`:
`GroupUnresolved` at `MessageError.kt:120-129`, `HistoryBeforeThisDevice` at `MessageError.kt:139-146`,
`ConfirmationUnknown` at `MessageError.kt:97-102`, `DeliveryUnknown` at `MessageError.kt:104-110`,
and `KeyChangedDuringSend` at `MessageError.kt:112-114`. There is **no** member that says "the group
moved; try again". The nearest neighbours are wrong in the direction that matters:

- `EncryptionFailed` reads permanent.
- `GroupUnresolved` reads like a configuration problem, and its own doc says resolving the group
  (directory, leaf set, epoch) is what unblocks a retry — which is true of a stale epoch too, but
  the user cannot tell the two apart from one string.

So the gap is not an oversight in a mapping table. There is no destination to map into.

## 5. Where the discrimination already works, and why that proves the point

The KeyPackage path solved this same problem, and the solution is three lines of type:

- `MlsRpcAttempt.permanent`
  (`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt:265`)
  computes `!rejection.retryable`, and `BlockedLocally` carries its own `retryable` flag so a local
  impossibility is not treated as more retryable than a remote one.
- `MlsRemoteRejection` entries carry that flag per refusal — **38** entries with an explicit
  retryability boolean.
- `MlsKeyPackageTopUp` (`MlsRemoteRejection.kt:287-296`) exposes `permanent` for the same reason its
  doc gives: `published = 0` reads identically for "the network has not come back" and "this device
  will never be approved" unless the refusal says which.

The message path has the same shapes available and does not use them. A caller that wants to know
whether to retry a group send has nothing to ask.

## 6. What a closing would require

1. Give `MlsOutgoingCommitResult.Refused` a reason — the `MlsFailureCode` the sender already computes,
   or a small sealed subset of it.
2. Add the transient seat to `MessageError` (something like `EpochChanged` / `GroupMoved`), documented
   the way `GroupUnresolved` is, and route the three stale-epoch sites into it.
3. Keep `EncryptionFailed` for the cases that are actually irreversible — an `InvalidInput` that no
   retry can fix and a failed AAD binding — so the string means what it says.
4. The UI layer then has two distinct outcomes to render, which is what the demand asks for and what
   the acceptance's clause needs.

Until 1 and 2 land, every group send that loses an epoch race tells the user the message could not be
encrypted. That is not a cosmetic defect: it is the difference between "try again" and "this will
never work", and the tree currently cannot say which.

MEASURED: MlsOutgoingCommitResult.Refused return sites=13; distinct MlsFailureCode values logged in the sender=6; MessageError members=27; MessageError.EncryptionFailed production producers=26; MessageError members naming a transient epoch race=0; stale-epoch diagnostic sites that return Refused=2; retryability booleans in MlsRemoteRejection entries=38; callers of the Refused arm in the message repository=1

**Layer status.**

- `gradle`: not run — no Gradle run was made for this page. Every figure is a static reading of Kotlin
  sources, and no compile step is claimed.
- `cargo`: not run — the native tree is not involved; this box's claim is entirely about the Kotlin
  mapping between a sender result and a user-facing error.
- `unit-test`: `tools/test_verify_mls_refusal_class_ui_mapping.py` — mutation cases for the gate; the
  whole-suite total is recorded in `docs/qa/static-verification-baseline.md`. No Kotlin test was
  compiled or run for this page.
- `device`: not run — rendering the two outcomes differently is a UI fact, and no connected device has
  driven a group send into an epoch race.
- `probe`: not applicable — no live Supabase call was made; the server's `EM020` classification is
  read from `MlsRemoteRejection`, not exercised.
