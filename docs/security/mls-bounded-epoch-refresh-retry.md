# P04-023 — the retry limit that guards the wrong failure

**Box:** P04-023 — left OPEN on purpose (there is a bounded retry and a per-send revalidation; the
retry does not refresh an epoch, and the revalidation answers a different question).

**Demand:** Implement bounded epoch refresh and commit retry only before a message has been durably
serialized.

**Acceptance:** refresh has a retry limit and revalidates membership/credentials.

The demand has two nouns that sound like one mechanism. Measured separately they come apart: a
bounded retry exists and is scoped correctly to the pre-durable window, but it is triggered by a
missing attachment, not by an epoch. And the revalidation the acceptance asks for already runs on
every send — which means the acceptance is satisfied by machinery the demand did not ask for, and the
demand's own mechanism is absent.

## 1. There is no epoch refresh anywhere in the tree

A search for anything that would carry the verb — `refreshEpoch`, `catchUpEpoch`, `reloadEpoch`,
`syncEpoch`, `advanceEpoch` — over every production Kotlin file returns **0**. There is no function
named for refreshing an epoch, and nothing in the send path calls one.

That is not an oversight in naming. Epoch advancement is driven from the other side: P04-019 measured
that `ensureConversation` runs on every send
(`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt:317`)
and rebuilds the checkpoint from native state, so a sender never holds an epoch it could "refresh".
There is nothing to renew, because nothing is retained.

## 2. A bounded retry exists, and it is scoped correctly

`OfflineFirstMessageRepository.kt:1600` runs `repeat(MAX_COMMIT_ATTEMPTS)` around the upload and the
commit. The constant is `MAX_COMMIT_ATTEMPTS = 2` at `OfflineFirstMessageRepository.kt:2481`. The loop
is bounded, and it stops on the last attempt at `OfflineFirstMessageRepository.kt:1624`. It also sits
in exactly the window the demand names: the durable write happens *before* the loop at
`OfflineFirstMessageRepository.kt:1588`, and what the loop retries is producing the ciphertext that
will be written, not the row that already exists.

So the demand's "only before a message has been durably serialized" clause holds — for the loop that
exists.

## 3. But the retry is triggered by a missing attachment

The one condition that keeps the loop going is `error.isAttachmentMissing()` at
`OfflineFirstMessageRepository.kt:1624`. Nothing about an epoch reaches it:

- A stale epoch inside the sender returns `MlsOutgoingCommitResult.Refused`
  (`MlsOutgoingMessageSender.kt:475-483`) on the first detection. There is no second attempt, and no
  loop for it to be inside of.
- The remote epoch refusal `EM020` / `CommitEpochConflict`
  (`MlsRemoteRejection.kt:173`) is classified as retryable in the table, but nothing in the send path
  reads that classification — the same finding P04-022 recorded, one layer deeper.

So the demand's subject — an epoch refetch followed by a commit retry — is **0**. What exists is an
upload retry that happens to be bounded by the same constant.

## 4. The acceptance's second clause was already true before this box

"Revalidates membership/credentials" holds today, on every send, twice:

- membership — `MlsOutgoingMessageSender.kt:486` calls `lifecycle.validateCommittedLeafSet(...)`
  after the candidate is prepared, and `MlsOutgoingMessageSender.kt:317` resolves the conversation
  before it;
- credentials — `CredentialChangeBlocked` is declared at `MlsOutgoingMessageSender.kt:231` and returned
  at `MlsOutgoingMessageSender.kt:352` when the committed directory contains an unapproved credential
  change, with the reviewed device ids counted at `MlsOutgoingMessageSender.kt:347`.

That is the P04-019 machinery, measured from the other end. It means the acceptance's clause cannot
distinguish this box from an unstarted one: a reviewer checking only that sentence would tick it today.

## 5. Why the box stays open, and what would close it

The acceptance is satisfiable by machinery that already exists; the demand is not. Ticking on the
acceptance alone would record a retry limit as evidence for an epoch refresh that the tree cannot
perform, which is the failure mode this series exists to prevent.

A closing needs the middle term the demand assumes:

1. Give `MlsOutgoingCommitResult.Refused` a reason (P04-022's first step), so a stale epoch is
   distinguishable from an invalid input at the point of refusal.
2. Sequence the bounded revalidation so a stale-epoch refusal is *retried*, after the epoch is
   re-resolved, before any ciphertext becomes durable. Today the refusal is terminal and the caller
   sees a failure.
3. Keep the bound tied to the epoch cause rather than to the attachment cause, so `MAX_COMMIT_ATTEMPTS`
   stops being the only limit and the two failures stop sharing one constant.

The retry limit the acceptance asks for already exists as a number. What does not exist is the thing
it is supposed to be limiting.

MEASURED: epoch refresh functions in production Kotlin=0; bounded commit-retry constants=1; trigger predicates that keep the retry loop going=1; durable writes that precede the retry loop=1; send-time membership revalidations=1; send-time credential revalidations=1; epoch refusals that reach a retry=0; remote retryability classifications in the rejection table=38

**Layer status.**

- `gradle`: not run — no Gradle run was made for this page. Every figure is a static reading of Kotlin
  sources, and no compile step is claimed.
- `cargo`: not run — the native tree is not involved; the claim is about the Kotlin send path.
- `unit-test`: `tools/test_verify_mls_bounded_epoch_refresh_retry.py` — mutation cases for the gate; the
  whole-suite total is recorded in `docs/qa/static-verification-baseline.md`. No Kotlin test was
  compiled or run for this page.
- `device`: not run — observing a retry after a real epoch race needs two devices sending into the same
  group, and no connected device has done that.
- `probe`: not applicable — no live Supabase call was made; `EM020` is read from the rejection table,
  not exercised against the server.
