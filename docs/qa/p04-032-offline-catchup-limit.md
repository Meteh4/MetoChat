# P04-032 — the offline catch-up limit *is* the retention ceiling

Owner: Counter platform (the numbers are configuration; ADR 0078 §2 says so in its own words).
Enforced by `python3 tools/verify-catchup-epoch-ceiling.py`.

The box asks for the catch-up limit to be defined consistently with ADR 0078 §2's five-epoch retention ceiling, with
an explicit resync requirement. Measured, there is **no second limit to reconcile**: the tree has one number,
defined once per layer, and the client path that decides whether to keep waiting for an epoch consults the same
value the native policy enforces.

epoch_ceiling = 5

| where the ceiling lives | as written | what it decides |
|---|---|---|
| `native/mls-core/src/operational_policy.rs:16` | `const MAX_PAST_EPOCHS: usize = 5;` | what OpenMLS keeps: `PastEpochDeletionPolicy::MaxEpochs(MAX_PAST_EPOCHS)`, asserted in that file's own test at line 183 |
| `core/data/…/e2ee/MlsLeafProcessingStore.kt:72` | `internal const val MAX_RETAINED_PAST_EPOCHS: Long = 5L` | `reachFor()`: `currentEpoch - epoch > MAX_RETAINED_PAST_EPOCHS -> OutsideRetainedEpochs` |
| `docs/adr/0078-mls-operational-policy.md` §2 | `MaxEpochs(5)`, cleanup "capped at `max_past_epochs(5)`" | the policy the two lines above are not allowed to contradict |

A fourth place does **not** exist and must not appear quietly: there is no separate `*_CATCH_UP_EPOCHS` or
skipped-history ceiling in Kotlin (measured by this gate's scan of the four files on the catch-up path). The reason
the box is phrased as *define consistently* rather than *add a limit* is exactly this: a second number would be a
second policy, and the only thing that keeps a reconnect from computing its own tolerance is that one number is
shared.

## What "exceeded" means on screen

The acceptance is about where an exceeded limit *lands*. `OutsideRetainedEpochs` is a first-class answer in three
places, and none of them is a failure:

* `MlsIncomingMessageProcessor.kt` routes `MlsLeafEpochReach.OutsideRetainedEpochs -> MlsLeafRefusalReason.OutsideRetainedEpochs`,
  with `GroupStateUnavailable` reserved for the case where the leaf ledger itself is missing (`else ->`) — the two
  are not collapsed into one another;
* `OfflineFirstMessageRepository.groupEpochAccess()` routes the same reach to `GroupEpochAccess.OutsideRetainedEpochs`,
  which sits beside `BeforeThisDevice`, `Openable` and `Unknown`;
* `GroupEpochAccess`'s own declaration carries the limit that matters for the claim: the four-way answer exists so a
  leaf added later is reported as *history that was never addressed to it*, and — quoted from the same comment —
  "no server answer may be read as one of these values".

ADR 0078 §2 states the product consequence in the sentence this document defers to: a device offline across more
than 5 epochs *permanently* loses the ability to decrypt those messages even while the ciphertext is on the server,
and that "must surface as the explicit unavailable-history state … never as a silent gap or a fabricated
placeholder". Nothing here re-encrypts, re-sends, or infers content: the row stays sealed and `Unknown` is the
answer when no local record exists.

## The resync requirement

Stated as a requirement, because it is not a capability:

1. A client whose `reachFor()` answers `OutsideRetainedEpochs` must surface the unavailable-history state for those
   messages and keep going for the epochs it can open. Recovery of the older range is **not** attempted by the
   receive path — ADR 0078 §2 is explicit that nothing may re-send or re-encrypt across an epoch the group already
   left, because that would undo forward secrecy retroactively.
2. The way back to history is the recovery/history decision of **P08 / ADR 0079**, entered deliberately by the user
   with their own identity material, not a background catch-up. A resync that "recovers from the server" is not
   available by construction: the Delivery Service stores ciphertext and never plaintext.
3. Changing the ceiling is a three-file edit with a documentation consequence: the Rust constant, the Kotlin
   constant, and ADR 0078 §2 move together, and the forward-secrecy note in that ADR ("retaining up to 5 past
   epochs … weakens forward secrecy inside that window", SR-40 / P09) has to be re-stated for the new window.
   A wider window is a privacy decision, not a reliability knob; the ADR also records that these are *starting
   values, not measured optima*, and that the owner tunes them after the P04-048 and P04-049 catch-up
   measurements — those two boxes are why this document defines a limit rather than defending the number 5.

## Limits of this document

It is a definition, written from files. The gate proves the three constants agree, that no second catch-up ceiling
has appeared, and that the two routing arms and `GroupEpochAccess`'s disclaimer still say what is quoted above; it
also fails this document if it ever promises a resync that recovers history from the server. What no local check can
establish is the screen itself — that an exceeded window shows the unavailable-history state rather than a spinner
or a broken bubble is a device observation, owned by `P04-049` (and the expired-history fixture of `P06-038`).
**Layer status.** `gradle`: executed for the Kotlin half on 2026-11-17 — the owner's `./gradlew :core:data:jvmTest`
came back **BUILD SUCCESSFUL in 1m 9s** (30 tasks, warnings only), and because `jvmTest` compiles and runs
`commonTest`, `MlsLeafProcessingStoreTest.kt`'s 10 `@Test`s are a passing suite rather than the artefact this page
first recorded. `build`: none; no build was made for this box. `device`: none — that an exceeded window shows the
unavailable-history state rather than a spinner is the observation the two boxes above own.
`unit-test`: the Rust side ran on 2026-11-17 as well — `cargo test` in `native/mls-core`, `36 passed; 0 failed` — which covers
the four `operational_policy::tests` assertions on `MAX_PAST_EPOCHS`; no test anywhere observes a real offline
catch-up, and none of this is a claim about what the ceiling should be — the measurement box above decides that.
