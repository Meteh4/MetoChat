# P04-034 — leaf credential pins refuse a replaced device but cannot refuse another group

**Box:** P04-034 — left OPEN on purpose. Half of the acceptance is implemented and
tested; the other half is not, and the type that would have to carry the evidence
has no field for it.

**Acceptance (verbatim):** *a pin from another group or a replaced device is not
accepted.*

Two refusals, joined by "or". They are not equally served by the code: the pin store
refuses a replaced device but cannot refuse another group, because it records no group.

---

## Half two — a replaced device is refused. This works.

`directoryLeafSet` builds the expected leaf set from the conversation's device
directory and keeps only `DeviceLifecycle.Active` rows. Every other lifecycle is
a reason to return `null`, and `null` is fail-closed: no leaves, no checkpoint,
no send.

| lifecycle | outcome |
|---|---|
| `Active` | copied into the expected leaf set |
| `PendingApproval` | refused |
| `Revoked` | refused |
| `Replaced` | refused |
| `LegacyOnly` | refused |

That is **4** non-active lifecycles, and the Kotlin suite exercises each one:
`pendingRevokedReplacedAndLegacyRowsCannotAuthorizeNativeLeaves` loops over all
four and asserts `null` for each.

A fingerprint substitution at the same key version is refused too.
`changedFingerprintOrKeyGenerationFailsClosed` pins both sides — a native leaf
carrying a higher generation with the old fingerprint fails, and one carrying the
same generation with an unapproved fingerprint fails. **2** fail-closed tests
hold this half. Both are Kotlin unit tests over pure functions; neither needs a
device, a provider, or a native call.

So the replaced-device half is not a claim. It is 5 lifecycle branches and 2
tests, and a reader can go read them.

## Half one — a pin from another group is not refused, because a pin has no group

`MlsCommittedLeaf` carries **4** fields:

```
accountId, deviceId, keyVersion, signingKeyFingerprint
```

There is no `groupId`. There is no `conversationId`. The durable pin record,
`DeviceKeyRecord`, carries the same **4** fields and also names no group. A
grep across the whole pin chain — `DeviceKeyHistory.kt`, `KeyHistoryLedger.kt`,
`KeyHistoryRepository.kt` — finds **0** group references.

The ledger that stores the pins is keyed by account and device, **2** components:

```kotlin
private fun key(accountId: String, deviceId: String)
```

A pin is therefore *global to the installation per device*, not scoped to a
conversation. When group A learns that device D's key version 2 has fingerprint
`F`, that fact is stored under `(D, v2)`, and group B reading the same key is
handed the same answer. Nothing anywhere compares a pin against the group it was
learned in, because nothing anywhere remembers which group that was. `MlsCommittedLeaf` has no group field,
and neither does `DeviceKeyRecord`.

This is not a bug in the comparison. The comparison is correct for what it
compares. It is that the acceptance asks for a property the data model does not
represent: **a pin from another group cannot be rejected by a store that does
not record groups.** Measuring `Refused` counts or adding an error code would not
change it.

## Why this is left open rather than fixed here

The fix is a schema change with a product consequence, not a patch:

- `DeviceKeyRecord` and `KeyHistoryCheckpoint` must gain a group scope, and
  `KeyHistoryCodec` — the on-disk format — must gain a version.
- Every existing on-disk checkpoint has no scope. A migration has to decide what
  an unscoped historical pin means, and that decision is a security judgement:
  treating old pins as valid everywhere preserves the status quo, treating them
  as valid nowhere logs every device out of its verification state.
- Key history is surfaced in the device list as *verified / unverified* per
  device. Scoping it per group changes what that badge means on screen, which is
  a product decision, not an implementation detail.

Writing that here, uncompiled and unrun, was rejected earlier in this roadmap for
good reason. The Kotlin half of this repo cannot be built in this environment, so
a migration written now would be a schema nobody has executed over data that does
not exist here.

**What would close it:** a `groupId` (or group-scope) field on the pin record, a
codec version bump with a documented migration policy for existing unscoped
pins, and a test that feeds a pin learned in group A to a send in group B and
asserts refusal. That test does not exist and cannot be written meaningfully
until the field does.

## What must not happen

It must not become true by a page saying so. The box stays open, and the tracking
gate reads this page's `refuses a replaced device but cannot refuse another
group` sentence to confirm the gap is still declared. If the group scope is ever
added, that sentence and this page are what force the gate and the box to be
updated together.

## Layer status

| layer | state |
|---|---|
| Kotlin source | read and measured |
| Kotlin tests | **read, not run** — no JVM here |
| native (Rust) | not on this path; the pin set is a Kotlin projection |
| device | not exercised |

The figures above are source measurements. The "works" in half two means *the
code path exists, is fail-closed, and has a unit test asserting it* — not that a
JVM executed it today.
