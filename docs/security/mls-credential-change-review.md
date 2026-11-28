# P04-027 — the review exists, and it guards the wrong door

**Box:** `P04-027 [IMPL]` — *Require credential-change review before committing an Add/Update for a changed member identity.*
**Acceptance:** *the group does not silently trust a replacement credential.*

Measured 2026-11-17 against the shipped tree, no build. Every figure below is pinned by
`tools/verify-mls-credential-change-review.py`.

## The short answer

The roadmap recorded this box as *"the `checkpoint.hasCredentialReview()` seat exists, the measurement does
not."* That was wrong in both halves, and the correction matters.

There **is** a complete review flow: a notice queue with no `dismiss`, an approval that names the exact
fingerprint that was shown, a refusal that retires the device, and a persistence boundary. It is not a seat.
And it is **not** unmeasured — it runs, on every outgoing message preparation, and it blocks.

What it does **not** do is guard the operation the box names. `hasCredentialReview()` has exactly **2**
consumers in production and both are on the **message** path. Member **add** never
reaches MLS at all.

So the acceptance holds where the box did not ask, and fails exactly where it did.

## The review flow that exists

`KeyChangeNoticeQueue` (`core/data/.../device/KeyChangeNotice.kt`) is carefully built, and the care is worth
recording because it is the half that will be reused:

| property | how |
|---|---|
| cannot be dismissed | the type has **no** `dismiss` operation at all |
| approval names the shown key | `approve()` refuses unless `presentedVersion` **and** `presentedFingerprint` both match |
| refusal resolves it | `refuse()` removes the notice; the device stops being a recipient |
| a repeat is not a decision | re-observing the same unreviewed change replaces the notice rather than clearing it |
| survives restart | `DefaultDeviceSecurityCenter.approve()` also calls `repository.approve(...)` |

The class doc says it directly: *"A notice is cleared by **resolving** it — approving a fingerprint, or
refusing the device — and nothing else."* This is `P02-023`'s work and it is finished.

## Where the review is enforced

`MlsDeviceLifecycleCoordinator.observeDirectoryKeyHistory()` (`:382-412`) walks the conversation directory,
records each leaf's `(keyVersion, signingKeyFingerprint)` into the ledger, and returns the set of device ids
whose key changed without approval. That set becomes `MlsCommittedLeafSetCheckpoint.credentialReviewDeviceIds`.

It is consumed in exactly **2** places. The first is the send path:

```kotlin
val groupId = conversation.copyGroupId()
if (conversation.checkpoint.hasCredentialReview() && existing == null) {
    log.w { "[MLS-DIAG] outgoing blocked by unapproved credential change ..." }
    groupId.fill(0); conversation.clear(); plaintext.fill(0)
    return@withLock MlsOutgoingCommitResult.CredentialChangeBlocked
}
```

`MlsOutgoingMessageSender.kt:460-470`.

The second is a **re-check after native preparation and before the atomic write** —
`MlsDeviceLifecycleCoordinator.kt:540`, inside `validateCommittedLeafSet`:

```kotlin
refreshed.epoch == candidateEpoch &&
    refreshed.sameMembership(checkpoint) &&
    !refreshed.hasCredentialReview()
```

That second one is the stronger of the two and it is worth stating plainly: a credential change that
appears **while** a send is being prepared still refuses, because the directory is reloaded and the
verdict recomputed under the same lock. Two consumers, both on the send path, one before and one after.

The result reaches a real surface:
`OfflineFirstMessageRepository.kt:2018` maps it to `MessageError.VerificationRequired`, and
`strings.xml` carries `chat_error_verification_required` for it.

**That is a correct, complete, load-bearing control — for sending.** It is not the control this box asks for.

## Where it is not enforced

| operation | MLS commit produced | review consulted |
|---|---|---|
| send a group message | yes | **yes** — `MlsOutgoingMessageSender.kt:460` and `MlsDeviceLifecycleCoordinator.kt:540` |
| add a member | **no** | **no** |

`OfflineFirstGroupRepository.addMembers` (`:396-399`) is:

```kotlin
override suspend fun addMembers(conversationId: ConversationId, memberIds: List<UserId>) =
    mutate(conversationId) { remote.addMembers(conversationId.value, memberIds.distinct().map(UserId::value)) }
```

It calls the DS RPC and nothing else. The file contains **0** `native.` calls, so **no MLS Add proposal and no
commit** is produced here at all. `P04-015` measured the same gap from the other side: the join half landed in
`native/mls-core/src/lifecycle.rs` and the discovery half has no server object to enforce it.

`hasCredentialReview` appears **3** times in production Kotlin: the declaration in
`MlsCommittedLeafSet.kt:51`, and the two reads that are the only consumers —
`MlsDeviceLifecycleCoordinator.kt:540` and `MlsOutgoingMessageSender.kt:460`. **Both readers guard a
send.** A reader on the Add path is what this box needs, and there is nowhere yet to put it, because
there is no Add-commit path.

## Why this is not a duplicate of P04-013

`P04-013` asks that the **committer's** leaf credential and the resulting member set be verified client-side
before merging a staged commit — the inbound direction. This box asks that a **changed member identity** be
reviewed before an Add/Update is **committed** — the outbound direction. Different directions, different
gaps: `P04-013` has 64 mutation tests and a missing server fingerprint check; this one has a working review
mechanism and no outbound path to attach it to.

## What closes this box

1. An MLS Add/Update commit path that the app actually constructs (blocked on the same adapter surface
   `P04-021` needs a production caller for).
2. A second `hasCredentialReview()` consumption at that path, refusing to commit while any leaf in the
   affected set is unapproved.

Until then the box is not "nearly done because the flow exists". The flow protects sends. Add is unprotected
because Add does not happen — the same vacuum as `P04-065`, one layer down.

## What must not be recorded

- **Not** "credential-change review is required before commits." It is required before **sends**. The
  distinction is the entire box.
- **Not** "the seat exists, the measurement does not." Both exist; the **second consumer** does not. The old
  wording would send the next person looking for a page instead of a call site.
- **Not** "Add is safe because removal and revocation are handled." They are separate paths with their own
  boxes (`P04-016`, `P04-010`).

## Layer status

| layer | state |
|---|---|
| Kotlin source | read and measured |
| Rust source | read and measured |
| Rust build | **not run** |
| Kotlin build | **not run** |
| Postgres | not involved |
| device | not exercised |

Nothing on this page was executed. The figures are source measurements.

## Related

- `P02-023` — the notice queue this page credits, closed.
- `P04-021` — the adapter surface an Add-commit path would need.
- `P04-013` — the inbound half of credential verification.
- `P04-015` — the Add transition, whose join half landed without a discovery half.
- `P04-065` — the same shape: an acceptance that holds because the operation is absent.
