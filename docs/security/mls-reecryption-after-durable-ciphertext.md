# P04-024 — re-encryption under a new epoch after the ciphertext is durable

**Box:** P04-024 (`MetoChat_E2EE_Remediation_Roadmap.md`). This page measures the box; it does not close it.

**Demand.** Prevent re-encryption under a new epoch after the exact ciphertext enters the durable outbox.

**Acceptance.** Unknown delivery uses confirmation/retry of the same bytes.

**Verdict — left OPEN on purpose.** The acceptance half holds, and it holds in the strongest form the tree can
express: once an MLS envelope is durable, no code path in production Kotlin can replace it,
downsample it, re-derive it, or re-encrypt the same client message id. The demand half is the reason this box
stays open, and the reason is subtler than "the guard is missing". The guard exists and is airtight — for the
*outbox* message. It does not exist for a *different* kind of send: an **edit**, which re-seals the same logical
message under whatever epoch is current at the moment the user presses save.

So the page has to answer two questions that look like one question:

1. Can a durable outbox ciphertext be re-encrypted? **No — structurally.**
2. Can a message that was already encrypted once be encrypted again under a newer epoch? **Yes — on the edit path.**

The box's wording is about the first. A reader who checks only the wording will conclude the box is done. The
second is the same hazard by another door, and it is why the box stays `[ ]`.

## 1. Why the outbox envelope cannot be replaced

The immunity is not a check that could be forgotten; it is the shape of the data. Four independent facts, each of
which alone would prevent re-sealing:

**The envelope is written once and never cleared.** `Delivery.mlsEnvelope` is assigned from
`MlsOutgoingCommitResult.Committed` (`OfflineFirstMessageRepository.kt:1942`) and from `ProviderPending`
(`OfflineFirstMessageRepository.kt:1970`), and at no other point in production Kotlin. There is
no `mlsEnvelope = null` anywhere: **0** sites. A value that is never removed cannot be re-derived from plaintext,
because nothing later in the pipeline sees plaintext at all.

**The write is the commit.** `MlsAtomicCommitCoordinator.commitOutgoing` inserts the sealed envelope in the same
Room transaction as the native group state (`MlsAtomicCommit.kt:373`), and refuses to proceed if an existing
envelope disagrees with the request in any bound field — group id, epoch, message bytes, authenticated data,
transport string, group state, client message id, digest (`MlsAtomicCommit.kt:352`, and the second guard for the
recovery path at `MlsAtomicCommit.kt:698`). The refusal is typed: `ConstraintViolation`, not a silent overwrite.

**A retry reconstructs nothing.** When a delivery is resumed with an envelope present, `commit` passes an empty
plaintext to the coordinator (`OfflineFirstMessageRepository.kt:1904`) and the sender takes the `existing != null`
branch (`MlsOutgoingMessageSender.kt:357`) instead of ever calling `native.prepare`. There is no plaintext to
seal
and no preparation call to seal it with.

**The retry's confirmation flag comes from the same fact — `confirmBeforeSubmit = prior.mlsEnvelope != null`
(`OfflineFirstMessageRepository.kt:1960`).

The exact bytes are re-verified before the network sees them.** `matchesExactTransport` rebuilds the one
canonical transport projection from the row's immutable fields and compares it byte for byte — digest, group id,
authenticated data, transport string (`MlsOutgoingMessageSender.kt:743`). It runs **3** times: before the provider
fence on the retry path, before `submit`, and as the gate on the recovery path. A row that cannot prove itself is
kept as `ProviderPending`, never re-encrypted.

That is the acceptance: unknown delivery is resolved by confirming the same bytes, not by making new ones.

## 2. Where the same message *is* sealed again

The edit path. `editGroupEncrypted` opens the sealed body, replaces the text, and **seals it again for the epoch
that is current at that moment** (`OfflineFirstMessageRepository.kt:915`, the re-seal at
`OfflineFirstMessageRepository.kt:941`), sending `epoch = sealed.epoch`
(`OfflineFirstMessageRepository.kt:951`). That is correct behaviour for an edit — a new body needs new
ciphertext, and the epoch must be the live
one — and it is not a violation of the box's literal wording, because the message being edited is not sitting in
the outbox waiting for delivery.

The hazard is the adjacency. Two rows can end up describing the same conversation message at two epochs: the
durable outbox envelope at epoch *N*, and a re-sealed edit at epoch *N+1*. Nothing in the tree reconciles them,
because nothing needs to — they travel as separate RPCs with separate client message ids. But the *claim* the
box is making, "a message is encrypted once and that encryption is what happens", is not true of the message;
it is true only of the outbox row.

**Measured:** **1** epoch-dependent re-seal site, the edit path.

## 3. What is genuinely missing

Three things, in decreasing order of importance:

**A re-encryption refusal for a durable row that is also being edited.** Today an outbox message that has not yet
been confirmed can be edited, and the edit seals under the current epoch regardless of the epoch the durable
envelope is bound to. Whether that is right depends on a policy the tree has not written down: is an unconfirmed
message editable at all?

**A reason on the refusal.** `MlsAtomicCommitWriteRefusal.ConstraintViolation` says the bytes disagreed. It does
not say which field, at which epoch, or which of the two rows is the stale one. A recovery decision needs that.

**A cross-epoch reconciliation story for the edit path.** The durable envelope and the re-sealed edit are two
truths about one message. Nothing states which one a reader should prefer, or whether the outbox row becomes
invalid when its message is edited under a newer epoch.

## 4. What the shipped code does guarantee

This is a list of real protections, not a wish list. Each is measured, and each is why the box is not a red flag
but a boundary marker:

- A durable MLS envelope is **never** reinterpreted as a direct ciphertext, a sender-key tuple, or plaintext.
  `outgoingMlsRoute` maps a durable envelope with the provider unavailable to `Blocked`, not to a fallback.
- A confirmation is bound to the exact transport. `confirmsMlsDelivery` re-parses the opaque string, re-derives
  the authenticated data and the digest, and refuses a server row that merely carries the same client id
  (`MessageSendConfirmation.kt`).
- An unknown delivery surfaces as `DeliveryUnknownException` rather than entering the ordinary network retry loop
  (**5** production sites), so a lost response cannot trigger a fresh encryption attempt by accident.
- `retryMessage` refuses a retry whose exact recovery envelope is gone, except for `DeliveryUnknown` with an
  envelope still present.

## 5. Why the box stays open, and what would close it

The acceptance is satisfied and the demand's intent is satisfied for the outbox. It is not satisfied for the
message: an edit under a newer epoch is a second encryption of content that was already encrypted, and the tree
has no rule about what happens to the durable outbox row when that occurs.

Closing needs a decision, not a guard:

1. State whether an unconfirmed message may be edited. If it may not, refuse the edit while
   `committing || mlsEnvelope != null`, and the demand becomes true by construction.
2. If it may, define which row wins: the durable envelope at its bound epoch, or the re-sealed edit at the current
   epoch. Then make the loser visible rather than silently discarded.

Until one of those is written, `[ ]` is the honest state. The gate enforces it.

## Layer status

- `static`: run — every figure on this page re-derived from the files by the gate named above.
- `gradle`: owner ran `./gradlew :core:data:testAndroidHostTest`; compilation succeeded, but
  both new edit-policy tests failed with `NoSuchElementException`. Their offline-send setup
  expected a server-backed message in `latest.messages`, although an unconfirmed offline send
  exists only in the outgoing queue. The tests now create a confirmed encrypted message before
  reintroducing its captured durable outbox row for the refusal case; the allow case edits after
  a normal confirmed send. These test changes await rerun; no pass is claimed.
- `cargo`: not run.
- `device`: not run.
- `probe`: not run / no live call — no Supabase request was made while measuring this box.

MEASURED: sites that clear a durable MLS envelope=0; sites that write a durable MLS envelope=3; atomic-commit envelope equality guards=2; epoch-dependent re-seal sites=1; exact-transport verification sites=3; unknown-delivery exception sites=5; confirm-before-submit sites=9; local retry entry points=1
