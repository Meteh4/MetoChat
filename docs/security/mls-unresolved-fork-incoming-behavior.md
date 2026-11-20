# P04-060 — a message arriving during an unresolved fork is kept sealed, and that is the whole of it

**Box:** P04-060 — left OPEN on purpose. The acceptance allows two outcomes and
the code produces neither of them by name.

**Acceptance (verbatim):** *the client blocks or labels them explicitly instead
of dropping them silently.*

The message is not dropped. It is kept. What is missing is the **explicitly** —
the state is indistinguishable from a replay, from an ordinary refusal, and from
startup recovery not having run.

---

## What actually happens

One branch handles every non-release outcome:

```kotlin
is MlsIncomingReceiveResult.Refused,
MlsIncomingReceiveResult.RecoveryNotReady,
-> {
    record(refused(localDeviceId, row.conversationId, rowEpoch, reasonForRefusal(...)))
    keepSealed(base, existing)
}
```

`Refused` and `RecoveryNotReady` share a body. A message fenced because the
process has not completed recovery and a message refused for any protocol reason
take the same path, write the same ledger reason, and render the same way.
**4** result types collapse into **1** handling arm in
`MlsIncomingMessageProcessor.kt:227-234`.

`keepSealed` is honest about not losing data:

```kotlin
private fun keepSealed(base: Message, existing: Message?): Message =
    if (existing != null) preserved(base, existing) else base
```

If a plaintext was previously released, it is preserved and the new ciphertext is
ignored. If not, the row stays exactly as the server delivered it — sealed. The
KDoc says the alternatives were considered and rejected, and the reasoning is
sound: rewriting to `MessageContent.Unsupported` would claim the app version is
the problem and persist that claim forever.

So the row is **blocked**, in the sense that no plaintext is released. It is not **labelled**.
Nothing on the message, the ledger, or the UI says "a fork is
unresolved". The reader sees a message that has not arrived, with no reason
attached that distinguishes it from one that is merely late.

## The fork is never even detected

This is the part that makes the box unclosable as it stands rather than merely
unfinished. Three things exist that would carry a fork verdict, and not one of
them is ever produced:

| carrier | declared | produced |
|---|---|---|
| `MlsAdapterError.ForkSuspected` | `MlsConversationAdapter.kt:223` | **0** |
| `MlsAdapterError.DeliveryOrderConflict` | `MlsConversationAdapter.kt:222` | **0** |
| `MlsFailureCode.ForkSuspected` | `MlsFailureDiagnostics.kt:66` | **0** |

`MlsAdapterError` has **14** members; two of them describe exactly the situations
this box is about, and both are dead values. `AcceptCommitConflict` exists in
`MlsRemoteRejection.kt:166` and maps a server rejection code, but nothing routes
it into an incoming-receive label.

There is no comparison anywhere between a received Commit's epoch and the
locally committed epoch that classifies the difference as a fork. The native side
rejects a Commit whose epoch does not advance by exactly one
(`lifecycle.rs:826`), which fails closed — but it fails as `WrongGroup`, not as a
fork, and `MlsAtomicCommitRefusal` has no member for one:

```kotlin
internal sealed interface MlsAtomicCommitRefusal {
    data object InvalidInput
    data class GroupState(val reason: MlsStorageRefusal)
    data class Write(val part: MlsAtomicCommitPart, val reason: MlsAtomicCommitWriteRefusal)
}
```

That is **3** members.

Three members, none of them a fork. A refused Commit and a forked Commit are the
same value at this boundary.

## How it is left

I did not write the fork detector. Detecting a fork that is *resolved safely* is
the hard half — P04-061 has an owner forcing two devices to merge conflicting
commits, and the recovery procedure it records is what a detector would have to
call. A detector written here without that procedure would produce a label
pointing at nothing, which is worse than an honest silence: it would look like
the box was addressed.

**What would close it:** a comparison that classifies a received Commit against
the locally committed epoch, a refusal member or result type that carries the
fork as its own value, and a render path that shows it. The first of those is
Rust that cannot be compiled here and whose correctness depends on OpenMLS
staging semantics; the last is UI.

## What must not be recorded

The three dead carriers above are easy to mistake for evidence that fork handling
exists. It does not. A reader who greps `ForkSuspected` finds three hits and
could conclude the feature is wired; all three are declarations, and the gate
pins that as **0** production sites so the mistake cannot be made silently.

## Layer status

| layer | state |
|---|---|
| Kotlin source | read and measured |
| Rust source | read and measured |
| Rust build | **not run** |
| Kotlin build | **not run** |
| device | not exercised |

Behaviour described here is read from source. "Blocks" means the code path
releases no plaintext, not that a device was observed keeping it sealed.
