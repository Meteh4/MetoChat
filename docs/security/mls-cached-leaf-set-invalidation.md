# P04-019 — cached leaf sets: there is no cache, and the epoch proves it

**Box:** P04-019 — closed by measurement (the acceptance holds because the stale snapshot has nowhere
to live, not because an invalidation hook fires)
**Demand:** Invalidate cached leaf sets on membership/credential changes.
**Acceptance:** subsequent sends use the newly committed epoch rather than a stale snapshot.
**Gate:** `tools/verify-mls-cached-leaf-set-invalidation.py`
**Suite:** `tools/test_verify_mls_cached_leaf_set_invalidation.py`
**Measured:** 2026-11-17

MEASURED: cached leaf-set or checkpoint fields across the outgoing path = 0;
invalidation verbs naming a leaf set or checkpoint = 0;
per-send checkpoint resolutions at the sender = 1;
post-preparation checkpoint revalidations = 1;
epoch-equality guards between candidate and checkpoint = 1;
native-epoch bindings on the decoded leaf projection = 1;
checkpoint helpers that compare the epoch, not only the leaves = 2;
credential-review carriers on the checkpoint = 9

## 1. The demand describes a mechanism; the acceptance describes an outcome

"Invalidate cached leaf sets" asks for a hook. "Subsequent sends use the newly committed epoch" asks
for a result. The tree delivers the result by removing the precondition: **there is no cache**, so
there is nothing that can go stale between sends.

This page is the first in this series that closes a box by measuring an absence rather than a
presence, and the distinction needs stating plainly. An absence closes a box only when the thing it
would have protected against cannot occur for a structural reason — not because nobody wrote the
bug yet. §2 and §3 give that reason.

## 2. The checkpoint is rebuilt on every send

`MlsOutgoingMessageSender.kt:316-317` calls `lifecycle.ensureConversation(conversationId)` on every
send, inside the send mutex. That call lands in the coordinator, which decodes native state and
loads the directory from scratch: `MlsDeviceLifecycleCoordinator.kt:446-454` parses the committed
leaf projection and **binds it to the epoch that native reports** (`takeIf { it.epoch ==
nativeLifecycle.epoch }`), then
`MlsDeviceLifecycleCoordinator.kt:468-475` resolves it against the freshly loaded directory.

Nothing in that path is retained. **0** cached leaf-set or checkpoint fields and **0** invalidation
verbs appear across the sender, the coordinator and the checkpoint type — the grep is in the gate,
not in a footnote. A membership change therefore cannot leave a stale snapshot behind, because the
next send begins by reconstructing the snapshot from the two sources that changed.

## 3. What replaces invalidation: four guards, in order

The absence in §2 is only safe because four checks stand where a cache would have been.

| # | Guard | Where | What it stops |
|---|---|---|---|
| 1 | native epoch binds the decoded projection | `MlsDeviceLifecycleCoordinator.kt:446-454` | a projection decoded from a different epoch than native currently reports |
| 2 | directory resolution at send time | `MlsDeviceLifecycleCoordinator.kt:468-475` | a roster that no longer matches the active directory |
| 3 | candidate epoch equals checkpoint epoch | `MlsOutgoingMessageSender.kt:475-482` | a prepared candidate built against an epoch the group has left |
| 4 | post-preparation revalidation | `MlsOutgoingMessageSender.kt:484-502` | a change landing *between* resolution and the atomic write |

Guard 4 is the one that would have been the hard half of a cached design, and it is present anyway.
`validateCommittedLeafSet` is called again after native preparation and before the durable write,
and a failure logs `committed leaf checkpoint changed before atomic write` and returns `Refused`
(`MlsOutgoingMessageSender.kt:503-509`). So the window a cache would have widened to "between
sends" is closed to "between preparation and write", and then closed again there.

The checkpoint type makes the same choice at the data level. `MlsCommittedLeafSetCheckpoint`
carries the epoch alongside the leaves (`MlsCommittedLeafSet.kt:35-39`), and both equality helpers
compare **epoch and leaves** rather than leaves alone: `sameMembership` at
`MlsCommittedLeafSet.kt:45-49` and `matchesNative` at `MlsCommittedLeafSet.kt:48-49`. A roster that
looks identical across two epochs still fails the comparison, which is what makes guard 3 meaningful
rather than cosmetic.
the comparison, which is what makes guard 3 meaningful rather than cosmetic.

## 4. Credential changes are carried, not cached

The demand names credential changes separately from membership changes, and the tree does too.
`credentialReviewDeviceIds` rides on the checkpoint (**9** carriers in `MlsCommittedLeafSet.kt`), so a
device whose credential changed is marked for review at the moment the checkpoint is built, and the
marker cannot outlive the snapshot it belongs to — because the snapshot is rebuilt per send.

That is the same structural answer as §2, applied to the other half of the demand: invalidation is
unnecessary when the thing to be invalidated is never kept.

## 5. Why this box can close where its neighbours cannot

P04-018 closed nothing: `accept_mls_group_commit` applies no role filter, and no measurement of the
client can fix that. P04-016 and P04-017 stayed open because no Remove and no Leave commit exists.

This box is different in kind. The acceptance is a statement about *this client's* send path, every
clause of it is visible in checked-in Kotlin, and the four guards in §3 are what implement it. There
is no owner-side device check that would change the answer and no server behaviour that could
contradict it — the Delivery Service cannot make a client reuse a snapshot it no longer holds.

What would reopen it is written into the gate rather than into a comment. The moment a
`leafSetCache`/`checkpointCache` field or an `invalidateLeafSet`-style verb appears, F3 fires and
demands the page be rewritten, because §2's central sentence would have become false.

## 6. What ran

**Layer status.** Every verdict below is dated 2026-11-17 and describes what was executed.

- `gradle`: not run — no JDK; the guards and the absences are read from source, not exercised by
  a test run.
- `cargo`: not run — no Rust toolchain; this box turns entirely on Kotlin, so that is not a gap here.
- `unit-test`: this gate's own suite runs under `unittest`; no Kotlin test drives a second send
  against a changed roster.
- `device`: not attempted — the interesting case (a membership change between two sends) is covered
  structurally by guards 3 and 4 rather than by a device run.
- `probe`: no live read; every figure here is re-derived from checked-in sources by the gate.

## 7. References

- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt:316-317`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt:475-482`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt:484-502`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt:503-509`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt:446-454`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt:468-475`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt:35-39`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt:45-49`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt:48-49`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt:113-116`
- `MetoChat_E2EE_Remediation_Roadmap.md` — P04-019 and the MEASURED note beneath it
