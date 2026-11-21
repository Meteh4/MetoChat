# P04-068 — staged self-update exists; cadence scheduling and two-device proof remain open

**Box:** `P04-068 [IMPL]` — *Implement the self-update round trip that ADR 0078 §3 promises.*
**Acceptance:** *a group whose member rotates its leaf ends up in an epoch that member's previous key
material cannot derive, verified by two devices observing the same `epoch_authenticator` change;
`MlsProposalIntent.SelfUpdate` gains a real caller on both the native and the Kotlin side.*

Measured 2026-11-17 against the working tree. The native and Android lifecycle paths are now written,
but P04-068 remains **OPEN**: the implementation added in this change has not been built, the
seven-day/last-resort scheduling policy is not wired, and the required two-device
`epoch_authenticator` run has not happened. No PCS claim follows from the source change alone.

## Implemented path

`native/mls-core/src/lifecycle.rs::prepare_self_update` uses the ungated OpenMLS 0.9.2 API:

```rust
group.commit_builder()
    .consume_proposal_store(false)
    .force_self_update(true)
    .load_psks(staged_provider.storage())?
    .build(staged_provider.rand(), staged_provider.crypto(), &signing_key, |_| true)?
    .stage_commit(&staged_provider)?
```

This emits one self-update Commit and no Welcome. The operation stays in the same staged provider
view as Add membership changes. `MlsNativeOutgoingProcessor::self_update_group` retains the pending
commit; `commit_group` flushes it only after the caller supplies its exact epoch and SHA-256 hash.
The native framed lifecycle codec identifies this result as kind `4` (`SelfUpdated`).

A per-GroupId counter is staged under `MetoChatMlsSelfUpdateCadence` in the same provider batch as
the pending MLS commit. It is incremented in the staged view, and becomes durable only when that
exact DS receipt authorizes the flush. Discarded, mismatched, or merely prepared operations do not
advance it. `self_update_count` exposes the durable accepted-update count for cadence policy code.
This is a counter, not a wall-clock scheduler and not evidence that an update occurred every seven
days.

The Android native adapter and `MlsDeviceLifecycleCoordinator.selfUpdateConversation` connect the
operation to `accept_mls_group_commit` with an empty Welcome and no KeyPackages, validate the exact
receipt fields and commit hash, and then call the same `native.commitGroup` pending-commit path used
for membership changes. A native counter query is also exposed to the cadence scheduler.

## Open questions and measured status

| acceptance term | state |
|---|---|
| ungated `commit_builder().force_self_update(true)` path | **implemented; native build and Rust tests passed** |
| pending commit + exact DS epoch/hash receipt + staged flush | **wired in Rust and Android lifecycle; Rust path validated, Android/Kotlin tests pending** |
| cadence state | **durable accepted-update counter implemented** |
| cadence policy: at most 7 days while active, immediate after last-resort join/suspected compromise | **not wired** |
| `MlsProposalIntent.SelfUpdate` caller in the generic crypto adapter | **not wired**; production lifecycle currently calls the native outgoing adapter directly |
| two devices observe matching `epoch_authenticator` change | **not run** |
| PCS / post-compromise recovery claim | **not established** |

## OpenMLS feature-gate clarification

The named `MlsGroup::self_update` and `MlsGroup::propose` methods can be cfg-limited in OpenMLS
0.9.2; the implementation intentionally uses the public `commit_builder().force_self_update`
path instead. The user first supplied `cargo check --all-targets` passing in **0.46s**, with zero errors and four `dead_code` warnings (not failures); that output predated the local test run. The user reports the focused Rust test **passing** (1 passed, 0 failed), then `./validate.sh` completed successfully: Rust formatting passed; **37/37 Rust tests passed**; default-feature build passed with four `dead_code` warnings; both default and bindgen feature graphs passed the forbidden-feature audit; UniFFI Kotlin binding generation completed. The binding generator could not run optional ktlint formatting because ktlint was not installed; this was a warning, not a validation failure. The first explicit Kotlin check, `./gradlew :core:data:testAndroidHostTest`, failed during `compileAndroidMain` in `MlsStoragePrimitives.kt`: `applyBatch` converted binary labels/keys to canonical Strings but retained a ByteArray-typed mutation record, and its delete checkpoint flag was scoped inside the transaction lambda. The implementation now uses a separate canonical String-address record and derives the checkpoint condition from the batch; this workspace has no Java runtime, so the fix awaits the user's rerun. Two-device `epoch_authenticator` proof also remains pending; P04-068 stays open.

## Required next verification

```sh
cd native/mls-core && cargo check --all-targets
cd native/mls-core && cargo test self_update_is_staged_and_cadence_advances_only_after_exact_ds_receipt
./gradlew :core:data:testAndroidHostTest
```

The two-device test must also verify both clients observe the same post-update
`epoch_authenticator`. Until those checks pass and cadence scheduling is implemented, keep P04-068
open and keep the PCS claim gate in `docs/security/group-fs-pcs-limits.md` unchanged.

## Related

- `P04-039` — FS/PCS limits; still no post-compromise security claim.
- `P04-061` — the two-device/fork test harness gap.
- `P04-007` — the Rust staged flush currently does not establish atomic host-side batch acceptance.
- ADR 0078 §3 — seven-day and immediate post-last-resort/suspected-compromise update promises.
