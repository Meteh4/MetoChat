# P04-068 — two-device self-update proof recorded; cadence scheduling remains open

**Box:** `P04-068 [IMPL]` — *Implement the self-update round trip that ADR 0078 §3 promises.*
**Acceptance:** *a group whose member rotates its leaf ends up in an epoch that member's previous key
material cannot derive, verified by two devices observing the same `epoch_authenticator` change;
`MlsProposalIntent.SelfUpdate` gains a real caller on both the native and the Kotlin side.*

Measured 2026-11-17 against the working tree. The device logs report local timestamps on 2026-11-23,
and Supabase reports `accepted_at=2026-11-22`; these future timestamps are recorded as returned but
are not used to infer cadence timing. The native staged path, Android lifecycle, fresh APK, and the
physical two-device epoch transition have now been exercised. Before the update, A's
`snapshot` and B's `sync` both reported epoch 1, update count 0, and SHA-256
`e6e841540efee600936de44210e342af0ffe69d06d7fcc0e42d9df89b8321471`. A then reported
`UPDATED;epoch=2;accepted_updates=1` with authenticator fingerprint
`4842d953afaed3c464472d021ed0da417db96e0bf5cb243911b45da34459e135`; B reported
`SYNCED;epoch=2;accepted_updates=0` with the same fingerprint. Supabase recorded the exact epoch-2
self-update receipt (`e828d947-2143-45d4-85b0-3f4e40e916b8`, `commit_seq=2`,
`claimed_prior_epoch=1`, no KeyPackages, recipients, or Welcome). The A `UPDATED` result follows
native receipt-gated flush; B's `SYNCED` result confirms it applied the accepted Commit and read the
new epoch. The per-device counts differ as expected: only A initiated the update.

The run first exposed that the connected Supabase project lacked the repository's group-commit
sequence migration: the client sent the bounded event-page parameters, but the deployed RPC had the
older signature and returned `unexpected_failure`. Applying the migration restored the current
RPC signatures; A's later `PREPARE` succeeded, and the complete two-device round trip above then
passed. The user supplied all device command results. This proves the staged DS-receipt/native-flush
path and matching changed epoch-authenticator fingerprint on the two devices. P04-068 remains **OPEN**:
seven-day and immediate-recovery scheduling remains unwired, as does a production caller
through `MlsProposalIntent.SelfUpdate`. No post-compromise-security claim is made. The host-side
atomic provider-batch acceptance item remains separately open under P04-007.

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

For owner testing, `androidApp/src/debug` has an exported, debug-only ADB activity. It can
run the ordinary outgoing lifecycle preparation (`prepare`), read a snapshot, trigger the existing
DS-receipt-gated self-update, or replay accepted Commit events before reading the snapshot. The
`prepare` action may register this installation as `pending_approval` and/or initialize MLS state
when the directory already authorizes it; it **never activates** a pending device. It reports only
whether the conversation became ready. The `new_test_device` action rotates only the local
installation ID in device preferences; it does not export keys or clear the app database, but old
MLS state remains under the prior ID and is not reused by the new identity. It first retires the
current directory row through the authenticated `revoke_mls_device` RPC. Use it only on an explicitly
disposable test installation after owner approval; the replacement still registers as pending and
requires the separately authorized test activation before it can send. Snapshot reports epoch, accepted-update count, and a SHA-256
fingerprint of the epoch authenticator; it never reports the raw authenticator, GroupId,
account/device IDs, commit, or Welcome. This is a test hook only, not the missing production
`MlsProposalIntent.SelfUpdate` caller or cadence scheduler. After native binding generation, Android
native-library staging, and a debug APK build succeed, use logged-in, ABI-supported devices.
The package/activity and extra names are fixed as below; replace `CONVERSATION_ID` with the app's
conversation ID (only letters, digits, `_`, and `-` are accepted) and choose a shared run label.
Capture each command's `MlsSelfUpdateProbe` log line.

```sh
# Build the debug APK on the machine that has the Android SDK/JDK.
./gradlew :androidApp:assembleDebug

PKG=com.metoly.metochat
CONVERSATION_ID=6e06d11a-3adc-4aeb-b170-be2e1aba7e35
RUN_ID=pcs-check-01
APK=androidApp/build/outputs/apk/debug/androidApp-debug.apk
DEVICE_A='adb-R58M754DK4A-D4d5wy._adb-tls-connect._tcp'
DEVICE_B='adb-RFCW70148EJ-AURzbG._adb-tls-connect._tcp'
adb -s "$DEVICE_A" install -r "$APK"
adb -s "$DEVICE_B" install -r "$APK"

# First, ask both installations to run ordinary lifecycle preparation. This is deliberately
# separate from update/snapshot: it can create a pending device registration but cannot activate it.
adb -s "$DEVICE_A" shell am start -n "$PKG/.MlsSelfUpdateProbeActivity" \
  --es mls_self_update_action prepare --es mls_self_update_conversation_id "$CONVERSATION_ID" \
  --es mls_self_update_run_id "$RUN_ID-a-prepare"
adb -s "$DEVICE_B" shell am start -n "$PKG/.MlsSelfUpdateProbeActivity" \
  --es mls_self_update_action prepare --es mls_self_update_conversation_id "$CONVERSATION_ID" \
  --es mls_self_update_run_id "$RUN_ID-b-prepare"
adb -s "$DEVICE_A" logcat -d -s MlsSelfUpdateProbe:I '*:S'
adb -s "$DEVICE_B" logcat -d -s MlsSelfUpdateProbe:I '*:S'

# Continue with snapshots only after directory/group setup is resolved and both devices are ready.
# On both devices: capture initial state (must already be at the same epoch/fingerprint).
adb -s DEVICE_A shell am start -n "$PKG/.MlsSelfUpdateProbeActivity" \
  --es mls_self_update_action snapshot --es mls_self_update_conversation_id "$CONVERSATION_ID" \
  --es mls_self_update_run_id "$RUN_ID-a-before"
adb -s DEVICE_B shell am start -n "$PKG/.MlsSelfUpdateProbeActivity" \
  --es mls_self_update_action snapshot --es mls_self_update_conversation_id "$CONVERSATION_ID" \
  --es mls_self_update_run_id "$RUN_ID-b-before"

# Trigger the exact DS-receipt-gated self-update on A.
adb -s DEVICE_A shell am start -n "$PKG/.MlsSelfUpdateProbeActivity" \
  --es mls_self_update_action update --es mls_self_update_conversation_id "$CONVERSATION_ID" \
  --es mls_self_update_run_id "$RUN_ID-a-update"

# Replay the accepted Commit on B, then read A and B again.
adb -s DEVICE_B shell am start -n "$PKG/.MlsSelfUpdateProbeActivity" \
  --es mls_self_update_action sync --es mls_self_update_conversation_id "$CONVERSATION_ID" \
  --es mls_self_update_run_id "$RUN_ID-b-sync"
adb -s DEVICE_A shell am start -n "$PKG/.MlsSelfUpdateProbeActivity" \
  --es mls_self_update_action snapshot --es mls_self_update_conversation_id "$CONVERSATION_ID" \
  --es mls_self_update_run_id "$RUN_ID-a-after"
adb -s DEVICE_B shell am start -n "$PKG/.MlsSelfUpdateProbeActivity" \
  --es mls_self_update_action snapshot --es mls_self_update_conversation_id "$CONVERSATION_ID" \
  --es mls_self_update_run_id "$RUN_ID-b-after"

adb -s DEVICE_A logcat -d -s MlsSelfUpdateProbe:I '*:S'
adb -s DEVICE_B logcat -d -s MlsSelfUpdateProbe:I '*:S'
```

A valid observation requires both before snapshots to match, A's update to report success, B's sync
to report success, both after snapshots to agree on the new epoch and fingerprint, and that fingerprint
to differ from the before value. A refusal or missing log line is not a pass. Keep device IDs,
conversation IDs, group IDs, Welcome/Commit bytes, and raw authenticator material out of the shared
evidence; redact shell variables and attach only the probe output lines. This run still does not
prove cadence policy or host-side atomic batch acceptance.

## Open questions and measured status

| acceptance term | state |
|---|---|
| ungated `commit_builder().force_self_update(true)` path | **implemented; native build and Rust tests passed** |
| pending commit + exact DS epoch/hash receipt + staged flush | **physically exercised: A returned `UPDATED` at epoch 2 after the exact DS receipt; Supabase receipt `e828d947-2143-45d4-85b0-3f4e40e916b8`; B returned `SYNCED` at epoch 2** |
| cadence state | **durable accepted-update counter implemented; A count advanced to 1 only after the receipt, B remains 0** |
| cadence policy: at most 7 days while active, immediate after last-resort join/suspected compromise | **not wired** |
| `MlsProposalIntent.SelfUpdate` caller in the generic crypto adapter | **not wired**; production lifecycle currently calls the native outgoing adapter directly |
| two devices observe matching changed `epoch_authenticator` | **observed: both report epoch 2 and SHA-256 `4842d953afaed3c464472d021ed0da417db96e0bf5cb243911b45da34459e135`; the before value was different** |
| PCS / post-compromise recovery claim | **not established; the two-device fingerprint test is evidence of a changed epoch authenticator, not proof that the prior leaf cannot derive new secrets** |

## OpenMLS feature-gate clarification

The named `MlsGroup::self_update` and `MlsGroup::propose` methods can be cfg-limited in OpenMLS
0.9.2; the implementation intentionally uses the public `commit_builder().force_self_update`
path instead. The user reports `cargo check --all-targets` passed in **0.46s**, with zero errors and four `dead_code` warnings (not failures); the focused Rust test passed (1 passed, 0 failed); `./native/mls-core/validate.sh` passed formatting, **37/37 Rust tests**, feature audits, and UniFFI Kotlin binding generation. `./native/mls-core/build-android.sh` passed for `arm64-v8a` and `x86_64` with both 16 KiB alignment audits. Gradle reported `BUILD SUCCESSFUL` for `:androidApp:assembleDebug` and `:core:data:testAndroidHostTest` (83/83 actionable tasks, no test count printed). The physical probe found a missing deployed group-commit-sequence RPC migration; after applying it, the normal DS event-page call and the two-device self-update round trip succeeded. P04-068 remains open only for cadence/recovery scheduling and the production generic-intent caller; host-side atomic provider-batch acceptance remains a separate P04-007 concern.

## Recorded two-device run

The exact run and evidence are at the top of this page. No further device action is required for that round trip. The event history contains Add at epoch/sequence 1, followed by A's welcomeless self-update at epoch/sequence 2 with prior epoch 1. B applied the accepted epoch-2 Commit and read the same authenticator fingerprint as A. Keep the box open: the current production tree still does not schedule the seven-day or immediate-recovery cadence and still has no production `MlsProposalIntent.SelfUpdate` caller. Do not claim PCS from the fingerprint change alone. The PCS claim gate in `docs/security/group-fs-pcs-limits.md` remains unchanged.

## Related

- `P04-039` — FS/PCS limits; still no post-compromise security claim.
- `P04-061` — the two-device/fork test harness gap.
- `P04-007` — the Rust staged flush currently does not establish atomic host-side batch acceptance.
- ADR 0078 §3 — seven-day and immediate post-last-resort/suspected-compromise update promises.
