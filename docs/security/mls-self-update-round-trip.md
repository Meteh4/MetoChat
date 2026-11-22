# P04-068 — staged self-update exists; cadence scheduling and two-device proof remain open

**Box:** `P04-068 [IMPL]` — *Implement the self-update round trip that ADR 0078 §3 promises.*
**Acceptance:** *a group whose member rotates its leaf ends up in an epoch that member's previous key
material cannot derive, verified by two devices observing the same `epoch_authenticator` change;
`MlsProposalIntent.SelfUpdate` gains a real caller on both the native and the Kotlin side.*

Measured 2026-11-17 against the working tree. The native staged path and Android lifecycle are written,
and a debug-only two-device probe now exposes snapshot/update/synchronize actions plus only a SHA-256
fingerprint of the epoch authenticator. The owner reports `./native/mls-core/validate.sh` passed
formatting, all 37 Rust tests, builds, feature audits, and UniFFI Kotlin binding generation;
`./native/mls-core/build-android.sh` built both supported ABIs with the 16 KiB alignment audit passing.
Gradle completed `BUILD SUCCESSFUL`, including `:androidApp:assembleDebug`; a later forced
`:core:data:testAndroidHostTest` run also succeeded with all 83 actionable tasks executed (no test
count printed). However, launching the probe on-device failed with `Activity class ...
MlsSelfUpdateProbeActivity does not exist`. The debug manifest names the activity but the installed
APK did not resolve it, so the debug Kotlin source directory was explicitly added to the Android
debug source set and the manifest now uses the fully qualified class name. The owner rebuilt and
reinstalled successfully; the Activity now launches, but two baseline snapshots both return the
generic `lifecycle_unavailable_or_receipt_rejected` refusal. The owner confirms the app/group/network
preconditions are met; the earlier `monkey` network-stat line is not enough to diagnose connectivity.
The probe now exposes fixed, payload-free refusal codes (`owner_unavailable`,
`device_identity_unavailable`, `group_lookup_failed`, `native_group_missing`, and related states) to
identify which boundary is refusing. Both devices later returned `native_epoch_unavailable`; their
`MlsProviderFactory` logs report `native_library_unavailable`, followed by `provider_unavailable`.
The owner confirmed the APK contains both ARM64 `libjnidispatch.so` and `libmetochat_mls_core.so`,
and JNA dispatch itself loads. An initial focused smoke test on the SM-S911B exposed an undefined
UniFFI symbol: the generated Kotlin binding requested
`uniffi_metochat_mls_core_fn_method_mlsnativeoutgoingprocessor_group_epoch_authenticator_fingerprint`,
which was absent from the packaged `.so`. After rebuilding/restaging the Android native libraries,
the owner reran the focused test on SM-S911B, then SM-A736B; both reports show one test finished and
`BUILD SUCCESSFUL`. Each test covers raw library loading, UniFFI initialization, direct bootstrap/ABI
assertion, and the production runtime `Ready` assertion. Gradle printed an `androidx.test.services`
appops warning on one run, but that run still passed. The stale native/binding mismatch is resolved
on both physical devices. Unrelated `libpenguin.so`, Chromium, and TensorFlow Lite messages are not
evidence of the earlier symbol failure. The first fresh probe snapshots after native recovery now
return `REFUSED;code=native_group_missing` on both devices. The DS conversation-to-GroupId lookup
succeeds, but neither device has an initialized native MLS group for that GroupId; the snapshot probe
is read-only and will not create one. Use the normal outgoing-conversation path to initialize the
MLS group, then wait for the accepted Welcome/Commit to reach the other device before taking new
baselines. P04-068 remains **OPEN**: seven-day/last-resort scheduling is not wired, the generic intent
caller is absent, and the required two-device update proof has not happened. No PCS claim follows
from the source change alone.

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
| pending commit + exact DS epoch/hash receipt + staged flush | **wired; 37 Rust tests and forced Android host task passed; focused native smoke test passes on both physical devices; latest probe baselines return `native_group_missing` on both, so native group bootstrap and two-device update proof remain pending** |
| cadence state | **durable accepted-update counter implemented** |
| cadence policy: at most 7 days while active, immediate after last-resort join/suspected compromise | **not wired** |
| `MlsProposalIntent.SelfUpdate` caller in the generic crypto adapter | **not wired**; production lifecycle currently calls the native outgoing adapter directly |
| two devices observe matching `epoch_authenticator` change | **not run** |
| PCS / post-compromise recovery claim | **not established** |

## OpenMLS feature-gate clarification

The named `MlsGroup::self_update` and `MlsGroup::propose` methods can be cfg-limited in OpenMLS
0.9.2; the implementation intentionally uses the public `commit_builder().force_self_update`
path instead. The user first supplied `cargo check --all-targets` passing in **0.46s**, with zero errors and four `dead_code` warnings (not failures); that output predated the local test run. The user reports the focused Rust test **passing** (1 passed, 0 failed), then `./validate.sh` completed successfully: Rust formatting passed; **37/37 Rust tests passed**; default-feature build passed with four `dead_code` warnings; both default and bindgen feature graphs passed the forbidden-feature audit; UniFFI Kotlin binding generation completed. Optional ktlint formatting was unavailable, a non-fatal warning. The user then reports `./native/mls-core/build-android.sh` passed for `arm64-v8a` and `x86_64`, with both LOAD-segment alignment audits at least 16 KiB. A combined Gradle invocation completed **BUILD SUCCESSFUL** (`458 actionable tasks`); the subsequent forced `:core:data:testAndroidHostTest` run also succeeded (`83/83` actionable tasks, no test count printed). The first installed APK returned Activity-not-found; after the source-set/manifest fix, the owner rebuilt and the Activity launched. Both baseline snapshots then refused with the same generic code. The owner confirms connectivity and chat preconditions; use the new fixed refusal code to isolate the boundary rather than infer from `monkey` network stats. Two-device `epoch_authenticator` proof remains pending; P04-068 stays open.

## Required next verification

Both devices' native smoke tests now pass, but the latest fresh snapshots return
`REFUSED;code=native_group_missing`. The probe successfully resolved the conversation's DS GroupId,
but the local native provider has no MLS group for it; snapshot is read-only and cannot initialize
membership. This is not a connectivity refusal. In the app, use a disposable test conversation that
both active devices can access. Open it on A and use the normal outgoing-message flow to initialize
its MLS group; then open it on B and wait for the accepted Commit/Welcome and test message to sync.
Do not invoke the self-update probe to create the group, and do not use a production conversation if
you do not intend to send a test message.

Current ADB serials are `adb-R58M754DK4A-D4d5wy._adb-tls-connect._tcp` (SM-A736B) and
`adb-RFCW70148EJ-AURzbG._adb-tls-connect._tcp` (SM-S911B). To open the app on both:

```sh
adb -s adb-R58M754DK4A-D4d5wy._adb-tls-connect._tcp shell am start -n com.metoly.metochat/.MainActivity
adb -s adb-RFCW70148EJ-AURzbG._adb-tls-connect._tcp shell am start -n com.metoly.metochat/.MainActivity
```

After normal app flow has established and synchronized the MLS group, run the two snapshot commands
from the runbook above with those current serials and the same conversation. Only proceed if both
snapshots succeed and report matching epoch and authenticator fingerprint. Until then, do not call
`update`. Keep P04-068 open; no cadence policy or two-device changed-fingerprint proof has been
established. The PCS claim gate in `docs/security/group-fs-pcs-limits.md` remains unchanged.

## Related

- `P04-039` — FS/PCS limits; still no post-compromise security claim.
- `P04-061` — the two-device/fork test harness gap.
- `P04-007` — the Rust staged flush currently does not establish atomic host-side batch acceptance.
- ADR 0078 §3 — seven-day and immediate post-last-resort/suspected-compromise update promises.
