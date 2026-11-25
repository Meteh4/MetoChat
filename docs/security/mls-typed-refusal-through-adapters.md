# P04-021 — the typed refusals that never reach an adapter

**Box:** P04-021 — left OPEN on purpose (the acceptance holds, but only because the boundary it describes does not
exist; the five refusals it names are not modelled anywhere a collapse could happen).

**Demand:** Preserve WrongEpoch, NotMember, CredentialUntrusted, CommitConflict, ForkSuspected, AlreadyCommitted, and
permanent-invalid results through the group adapter.

**Acceptance:** no typed refusal is collapsed to null at the message boundary.

The demand asks for six named refusal classes to survive a trip *through* the group adapter. The acceptance asks a
narrower question about the same vocabulary: at the message boundary, does any typed refusal become `null`? The page
measures both halves separately, because they come apart badly — the acceptance holds vacuously and the demand fails
outright.

## 1. The acceptance is true because the boundary carries no typed refusal

`MlsIncomingMessageProcessor.process` returns `Message`, not a nullable or a result type:

- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/MlsIncomingMessageProcessor.kt:42-44` declares
  `suspend fun process(row: MessageDto, existing: Message?): Message` — a non-null `Message` on both
  sides. There is no `Message?` return anywhere in the interface or in
  `DefaultMlsIncomingMessageProcessor`.
- A refusal is *rendered*, never propagated. Fourteen `keepSealed(base, existing)` arms decide what
  the row looks like, and `MlsLeafRefusalReason` (`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsLeafProcessingStore.kt:47-56`,
  three values)
  is recorded as an observation beside the row rather than returned in place of it.

So the sentence "no typed refusal is collapsed to null at the message boundary" is true, and it is true because nothing
typed crosses that boundary to be collapsed. This is the P04-019 shape inverted: there, the outcome held because the
precondition had been removed; here, the outcome holds because the subject is absent. The difference matters for the
tick — P04-019 could close, and this box cannot.

## 2. The demand names six classes, and five of them do not exist

Counted over the production Kotlin tree, excluding `commonTest`:

| Class named by the demand | Production occurrences |
| --- | --- |
| `WrongEpoch` | 2 — both are the `MlsTransportEnvelopeFailure.WrongEpoch` enum member, an envelope-parse verdict, not a refusal type |
| `NotMember` | 0 |
| `CredentialUntrusted` | 0 |
| `CommitConflict` | 0 |
| `AlreadyCommitted` | 0 |
| `ForkSuspected` | 3 — one `MlsAdapterError` object, one `MlsFailureCode` member, one `MlsRemoteRejection` entry |

The closest honest neighbour is `MlsFailureDiagnostics.kt:18-66` in
`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt`. It carries
near synonyms with different spellings — `CredentialUnavailable` at `MlsFailureDiagnostics.kt:35`,
`StaleEpoch` at `MlsFailureDiagnostics.kt:45`, `NotAMember` at `MlsFailureDiagnostics.kt:46`, and
`ForkSuspected` at `MlsFailureDiagnostics.kt:66` — and no `CommitConflict` or `AlreadyCommitted` at all.
That is a diagnostics allow-list for log lines, not a result type a caller can branch on, and the file
says so.

A demand that names a type the tree does not define cannot be satisfied by preserving it. This is the finding, and it is
not repairable by writing more prose: either the six names become real types or the demand is restated in the vocabulary
the tree actually uses.

## 3. The adapter contract is a parallel, unwired vocabulary

`core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/MlsConversationAdapter.kt:212-234` defines
`MlsAdapterError` with fourteen `data object` members and `MlsResult.Failure(error)` to carry them. The vocabulary is
genuinely typed — and it terminates there:

- **1** production implementer exists (`SerializedMlsConversationAdapter`, a decorator that forwards
  to a delegate). No production class implements the interface as a leaf.
- **0** mentions of `MlsResult` in `core/data/src/commonMain`.
- **0** mentions of `MlsAdapterError` outside its own declaration file, across all of production.

The real receive path does not use this contract at all. `MlsNativeApplicationReceiver.processNativeApplication`
returns `MlsIncomingReceiveResult` (`MlsAtomicCommit.kt:59-65`), declared in
`core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsAtomicCommit.kt`: `Released`, `Replayed`,
`Refused(reason: MlsAtomicCommitRefusal)`, `RecoveryNotReady`. `MlsAtomicCommitRefusal` at
`MlsAtomicCommit.kt:37-44` has three arms — `InvalidInput`, `GroupState(MlsStorageRefusal)`,
`Write(part, reason)` — and none of them names an epoch, a membership or a credential problem.

So the group adapter whose boundary the demand protects has no production body, and the boundary that does exist speaks
a different, coarser vocabulary. Both halves are typed; neither half is the one the demand is about.

## 4. Where refusals actually go

The live receive path is honest about its refusals but deliberately does not distinguish them at the row level.
`MlsIncomingMessageProcessor.kt`:

- `MlsIncomingMessageProcessor.kt:40` — the file's own doc comment states the rule: "A row that
  advertises MLS transport is never retried through the legacy application-ciphertext opener."
- `MlsIncomingMessageProcessor.kt:121-128` — an unparseable envelope is `keepSealed`; only
  `UnsupportedVersion` and `UnsupportedCiphersuite` are promoted to `MessageContent.Unsupported` via
  `preserveOrRefuse`.
- `MlsIncomingMessageProcessor.kt:226-235` — `Refused` and `RecoveryNotReady` land in the same arm,
  and both call `keepSealed` after recording `MlsLeafRefusalReason`.
- **2** `catch (_: Exception)` arms — `MlsIncomingMessageProcessor.kt:127` and
  `MlsIncomingMessageProcessor.kt:203` — swallow to a value rather than rethrowing.

That is the opposite failure from the one the acceptance names. Nothing becomes `null`; distinct refusals
become *the same visible outcome*, a sealed row. The information is not lost — it is recorded in the
leaf-processing ledger — but it is not preserved *through* the boundary either, which is what the demand asks
for. The three-value
`MlsLeafRefusalReason` cannot express a wrong epoch, a removal or a credential problem, so the ledger cannot carry the
distinction the demand wants to keep.

## 5. Why this box cannot close the way P04-019 did

P04-019 closed because every clause of its acceptance was a statement about this client's send path, and the code could
be read to settle it. Two of this box's six names have no type to read, and the contract that has the types has no
production caller. A gate written to close this box would be asserting the absence it is supposed to prove — the same
error as a page that cites a test nobody ran.

There is also a boundary this page cannot cross: the refusals would have to survive a **device** receive to be observed
end to end, and no connected device has run the MLS receive path in this series. That is not a reason to guess; it is
the reason the box stays open.

## 6. What a closing would require

Four changes, in the order that makes them verifiable:

1. Define the six refusals as one sealed type, in the layer that owns the decision — not as strings
   in a diagnostics allow-list.
2. Give `MlsConversationAdapter` a production leaf so `MlsResult.Failure` has a real producer, or
   retire the interface and move `MlsAdapterError`'s categories onto the path that runs.
3. Widen `MlsAtomicCommitRefusal` so `processNativeApplication` can return an epoch, membership or
   credential refusal instead of folding all three into `GroupState`.
4. Keep the leaf ledger honest: `MlsLeafRefusalReason` needs values for at least the wrong-epoch and
   not-a-member cases before the row-level fold can be called a lossless choice.

Until 1 and 2 land, this gate fails in the direction that matters: it refuses to let the box be ticked, and it refuses a
page that claims the refusals are preserved.

MEASURED: production Kotlin occurrences of the six demand classes=17; distinct definitions among them=2; adapter contract error members=14; production implementations of the adapter interface=1; MlsResult mentions in core/data production=0; MlsAdapterError mentions outside its declaration file=0; MlsLeafRefusalReason values=4; message-boundary arms that fold a refusal into keepSealed=14; message-boundary arms that swallow an exception=2

**Layer status.**

- `gradle`: not run — no Gradle run was made for this page. Everything above is a static reading of
  Kotlin sources, and no compile step is claimed.
- `cargo`: not run — the native tree is not involved in this box's claim; the six refusals live in
  Kotlin surfaces only.
- `unit-test`: `tools/test_verify_mls_typed_refusal_through_adapters.py` — mutation cases for the
  gate; the whole-suite total is recorded in `docs/qa/static-verification-baseline.md`. No Kotlin
  test was compiled or run for this page.
- `device`: not run — no connected device has exercised the MLS receive path, which is the only
  place an end-to-end refusal would become observable.
- `probe`: not applicable — no live Supabase call was made; every figure is derived from the
  checked-in tree.
