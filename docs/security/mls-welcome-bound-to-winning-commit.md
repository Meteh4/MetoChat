# P04-063 — bind a Welcome to the winning Commit, not only a caller-supplied hash

**Box:** `P04-063 [IMPL]` — *Bind each Welcome to the exact winning commit hash rather than only an epoch number.*

**Status: CLOSED (2026-11-17).** Source guards and mutation tests pass; the owner-reported filtered Kotlin JVM run selecting both superseded-Welcome guard tests completed successfully (no test count was printed). The approved migration is applied to project `wflcfgmqwymgqnuuxwqc`, migration history records version `20270118131700`, and live read-back confirms `superseded_by_seq`. The owner reports the pinned native validator passed with **38/38 Rust tests**, including the mismatched Commit/Welcome test, plus formatting, build, feature audit and binding generation. The owner also reports the two-device debug runtime probe passed against the dev project: the real losing Welcome was superseded, the live reader returned its marker, and recipient B retained no native group state. The fixture conversation is intentionally left unused.

## Result

A Commit event can lose a race to a later Commit that explicitly supersedes it. A Welcome receipt staged for the losing event must not initialize this device. The current tree has complementary source-level defenses:

1. The SQL event reader derives `superseded_by_seq` from a later event's supersede pointer.
2. The Kotlin catch-up path skips a marked event before decoding either the Commit or Welcome bytes.
3. A staged Welcome receipt is also looked up against its exact event; if that row is now marked superseded, the coordinator deletes the stale, unjoined receipt and continues catch-up rather than retrying it indefinitely. This staged receipt cleanup removes stale work only; it does not select a winning commit.
4. If a Commit/Welcome pair reaches native join, `join_group` validates Commit framing, group, epoch and sender; validates Welcome context; and compares the accepted Commit's confirmation tag with the staged Welcome-derived group before flushing staged state.

The coordinator passes the accepted Commit and hash to native. The receipt/hash association is a checksum. It cannot detect a substitution by itself: it provides integrity and lookup, not authority to decide which concurrent Commit won. SQL's derived supersede marker and the client's pre-decode skip are the read-side authority in this path.

Measured source figures remain pinned by the verifier: **13** `supersedes_seq` occurrences in the sequence migration, **4** within the reader, **1** supersede predicate/marker check, and **21** production Kotlin field references after the explicit P04-064 recovery caller was added. The focused defenses each measure **1** client pre-decode guard, **1** native confirmation-tag comparison, and **1** stale staged-receipt cleanup. The native binding is a second defense for a mismatched pair, not a substitute for the server ordering decision.

The user-confirmed recovery initiator belongs to **P04-064** and is not implemented here. This work does not establish a production recovery initiator, peer eviction, post-compromise security, or automatic compromise detection.

## Evidence and validation

- `python3 tools/verify-mls-welcome-bound-to-winning-commit.py` — PASS. Measures one self-check over caller-supplied bytes, four supersede references and one server marker, one client pre-decode guard, one native confirmation-tag check, one stale staged-receipt cleanup, and one receipt binding.
- `python3 -m unittest tools.test_verify_mls_welcome_bound_to_winning_commit` — **14 tests passed**, including mutation checks for native binding, staged-receipt cleanup, and exclusion of the debug fixture from production source counts.
- `python3 tools/verify-mls-group-commit-paging.py` and `python3 tools/test_verify_mls_group_commit_paging.py` — PASS; all **28** paging mutation cases passed.
- `python3 tools/verify-mls-group-commit-sequence-and-prior-epoch-ordering.py` — PASS. `python3 -m unittest tools.test_verify_mls_group_commit_sequence_and_prior_epoch_ordering` — **64 tests passed**.
- `node tools/mls-group-lifecycle-tests/mls-group-lifecycle.test.mjs` — isolated PostgreSQL lifecycle test passed, including the supersede marker behavior. It did not connect to the live Supabase project.
- Roadmap open-box tracking, P04 section progress, product-claim lint, Python compilation, roadmap census, and `git diff --check` passed.
- The owner first ran `rustup toolchain install 1.91.0 --component rustfmt` and `./native/mls-core/validate.sh` on Apple Silicon before the new native regression test; that run passed formatting, **37 Rust tests**, default build (four `dead_code` warnings), both feature audits and UniFFI Kotlin binding generation. ktlint auto-format was unavailable (warning only). A later run stopped at rustfmt on the newly added test; the one-line formatting correction is in commit `48e47b8`.
- Added `join_group_rejects_a_welcome_from_a_different_commit_without_flushing` in `native/mls-core/src/send.rs`: two independent Add commits share GroupId, prior epoch and target epoch; the test supplies Commit A with Welcome B and expects `WrongGroup` with no joined group flushed. The owner then reran `./native/mls-core/validate.sh`: **38/38 Rust tests passed**, including this test; formatting, default-feature build, feature audits and Kotlin binding generation passed. Four `dead_code` warnings and missing ktlint auto-format were non-fatal. This is a native unit test, not a complete two-device scenario. `adb` is unavailable here, and the previously accepted P04-068 two-device proof must not be rerun.
- Supabase project `wflcfgmqwymgqnuuxwqc` was healthy. Following the already-authorized migration-history repair for remote-only `20261122222850`, I applied the reviewed sequence migration with the Supabase connector. Two attempts rolled back: the first exposed the live supersedes-FK dependency on the sequence unique constraint; after reordering the drops, the second exposed the existing four-argument reader's changed return type. The migration was corrected to drop the FK before its referenced unique constraint and drop the existing four-argument overload before recreation. The successful connector migration initially recorded its own generated version (`20261123124048`); I corrected that single row to the repository's exact version `20270118131700` and canonical name `mls_group_commit_sequence`. Read-back confirms the migration history contains `20270118131700` and no longer lists `20261122222850`; the four-argument `get_mls_group_commit_events` returns `superseded_by_seq`, and the live welcome bound, sequence unique constraint, and same-group supersedes foreign key have their intended definitions. No history repair was repeated for `20261122222850`.
- Added focused Kotlin coverage for both a marked Welcome that must not initialize a leaf and an already-staged stale receipt that must be deleted without native join/commit attempts. The first owner run exposed unrelated `MlsSelfUpdateCadenceTest.kt` fixture compile errors (`ownerId` lambda binding and missing `MutableStateFlow` import); these were fixed and pushed. The owner reran the full coordinator test class with `./gradlew :core:data:jvmTest --tests 'com.metoly.metochat.core.data.e2ee.MlsDeviceLifecycleCoordinatorCatchUpTest' --no-daemon`: **BUILD SUCCESSFUL in 38s**, 30 actionable tasks (9 executed, 21 up-to-date). The pasted output printed no test count, so no count is claimed. The owner later reported the complete native validator result above.
- The owner then reran just `supersededWelcomeIsSkippedBeforeCommitOrWelcomeDecoding` and `supersededStagedWelcomeReceiptIsDiscardedBeforeCatchUpRetries` via two exact `--tests` filters with `--rerun-tasks --no-daemon --console=plain`. Reported **BUILD SUCCESSFUL in 1m 18s**, 30 actionable tasks executed. Gradle printed no per-test count; this is recorded as a successful filtered invocation, not an independently confirmed count.
- Owner-reported two-device runtime run on the dev project, using the debug APK built on the owner's workstation (**BUILD SUCCESSFUL in 54s**; compile warnings only) and a fresh disposable MLS conversation. A: `LOSER_ACCEPTED;seq=1;epoch=1;local_epoch=0;welcome=present`; A: `SUPERSEDED;old_seq=1;winner_seq=2;server_marker=true;sender_epoch=1`; B: `RECIPIENT_PASS;loser_skipped_before_decode=true;stale_receipt_deleted=true;catch_up=true;native_group=missing`. This is integrated runtime evidence for the losing-Welcome skip and stale staged-receipt cleanup, not a positive join of the winning self-update (it has no Welcome). The native 38/38 test remains the confirmation-tag mismatch evidence. Device serials, conversation UUID, device UUID and message payloads are deliberately omitted. The disposable fixture is to remain unused: it consumed B's selected KeyPackage and leaves a server leaf-count discrepancy by design.

These are owner-supplied results for filtered coordinator test commands. Neither printed a test count, so this record does not infer one.

## Owner-run two-device superseded-Welcome probe

This fixture is for a **fresh disposable development conversation only**. It deliberately accepts a valid Add Commit and Welcome addressed to device B, then discards that Add's staged local native state on A, and accepts a same-prior-epoch self-update that supersedes the Add. This is a test fixture for the already-shipped server/client read path; it does not add a production recovery initiator (P04-064 remains out of scope). The accepted losing Add consumes B's selected KeyPackage and increments the test group's server-side leaf count even though B must never join it. Never use an existing or user-data conversation, and do not reuse the fixture group after the run.

The debug-only `MlsP04WelcomeRaceProbeActivity` has three actions:

- `create-loser` on A: initializes an owner-only epoch-zero MLS group, prepares a real OpenMLS Add for B, submits its exact Commit/Welcome/KeyPackage to the authenticated `accept_mls_group_commit` RPC, then discards only the local staged candidate so A remains at epoch zero. It prints the losing sequence.
- `supersede` on A: prepares a real OpenMLS self-update from that unchanged epoch zero, submits it with `p_supersedes_seq` set to the losing sequence, commits the exact returned receipt locally, then reads the event page back and requires the server-derived `superseded_by_seq` marker.
- `recipient-check` on B: confirms the real event page targets B and contains the losing Welcome; passes intentionally malformed payload strings for that marked event through the production `joinAcceptedEvent` entry point (which must skip before decoding); seeds a test-only staged local receipt for that exact server event; runs production catch-up; and requires the receipt to be deleted while B still has no native group state.

Only the debug APK exposes the Activity, and the probe refuses to run in a non-debuggable app. It uses existing authenticated RPCs; it adds no migration or database function. Commands (run in a shell on the Android SDK/JDK workstation; replace all example values):

```sh
./gradlew :androidApp:assembleDebug

PKG=com.metoly.metochat
CONVERSATION_ID='fresh-disposable-group-conversation-id'
RECIPIENT_DEVICE_ID='device-b-id-from-the-test-devices-screen'
RUN_ID="p04-063-$(date +%s)"
APK=androidApp/build/outputs/apk/debug/androidApp-debug.apk
DEVICE_A='serial-for-device-a'
DEVICE_B='serial-for-device-b'

adb devices -l
adb -s "$DEVICE_A" install -r "$APK"
adb -s "$DEVICE_B" install -r "$APK"
adb -s "$DEVICE_A" logcat -c
adb -s "$DEVICE_B" logcat -c

# Preconditions: A and B are signed into disposable test accounts; the fresh conversation is
# MLS-enabled and contains both accounts; B's device is active with an unclaimed KeyPackage.
# Do not open/sync the test conversation on B until A has completed both fixture actions.
adb -s "$DEVICE_A" shell am start -n "$PKG/.MlsP04WelcomeRaceProbeActivity" \
  --es p04_welcome_action create-loser \
  --es p04_welcome_conversation_id "$CONVERSATION_ID" \
  --es p04_welcome_recipient_device_id "$RECIPIENT_DEVICE_ID" \
  --es p04_welcome_run_id "$RUN_ID-a-loser"

# Read LOSER_SEQ from A's MlsP04WelcomeRaceProbe log line before continuing.
adb -s "$DEVICE_A" logcat -d -s MlsP04WelcomeRaceProbe:I '*:S'
LOSER_SEQ='paste-the-seq-value-from-LOSER_ACCEPTED'

adb -s "$DEVICE_A" shell am start -n "$PKG/.MlsP04WelcomeRaceProbeActivity" \
  --es p04_welcome_action supersede \
  --es p04_welcome_conversation_id "$CONVERSATION_ID" \
  --el p04_welcome_sequence "$LOSER_SEQ" \
  --es p04_welcome_run_id "$RUN_ID-a-winner"

# Only after SUPERSEDED reports server_marker=true, allow B to run the recipient check.
adb -s "$DEVICE_B" shell am start -n "$PKG/.MlsP04WelcomeRaceProbeActivity" \
  --es p04_welcome_action recipient-check \
  --es p04_welcome_conversation_id "$CONVERSATION_ID" \
  --el p04_welcome_sequence "$LOSER_SEQ" \
  --es p04_welcome_run_id "$RUN_ID-b-check"

adb -s "$DEVICE_A" logcat -d -s MlsP04WelcomeRaceProbe:I '*:S'
adb -s "$DEVICE_B" logcat -d -s MlsP04WelcomeRaceProbe:I '*:S'
```

Expected payload-free lines are `LOSER_ACCEPTED;...;local_epoch=0;welcome=present`, `SUPERSEDED;...;server_marker=true;sender_epoch=1`, and `RECIPIENT_PASS;loser_skipped_before_decode=true;stale_receipt_deleted=true;catch_up=true;native_group=missing`. Any `ERROR`/timeout is a failed or incomplete run, not a pass. Do not paste device IDs, conversation IDs, KeyPackage/Commit/Welcome bytes, tokens, or full logcat into the evidence; share only the three matching probe result lines after redacting run labels if desired. Leave the disposable test group unused after the probe; the fixture intentionally creates an unjoined server leaf-count discrepancy and consumes one test KeyPackage.

## Acceptance matrix

| Acceptance | Current evidence | Remaining |
|---|---|---|
| Superseded server event is marked from a later event's pointer | SQL source gate, paging mutations, isolated lifecycle test, live reader read-back; owner-reported two-device probe confirmed `seq=1 → superseded_by_seq=2` | Met for P04-063; P04-014's broader recovery acceptance remains open |
| Marked Welcome cannot reach decoding/native initialization | Owner-reported two-device probe passed `loser_skipped_before_decode=true`; malformed payload was routed through production `joinAcceptedEvent`; recipient remained `native_group=missing` | Met for P04-063; this probe does not claim a positive winner-Welcome join |
| Staged stale receipt is cleaned up and not retried | Owner-reported two-device probe passed `stale_receipt_deleted=true` and catch-up completed; focused Kotlin test also passed | Met for P04-063 |
| Accepted Commit and Welcome are cryptographically bound | Native source inspection and mutation-gated check; owner-reported pinned validator passed **38/38 Rust tests**, including the mismatched Commit/Welcome refusal-before-flush regression | Met for P04-063; this does not claim server-side MLS validation |
| User-approved recovery initiator exists | Not in scope; assigned to P04-064 | Track and implement separately under P04-064 |

**Decision:** P04-063 is **CLOSED** on the live server marker, production client pre-decode/stale-receipt paths exercised on two physical devices, focused Kotlin tests, and the native confirmation-tag mismatch test. This closes only P04-063's stated acceptance: it does not close P04-014, authorize a production recovery initiator (P04-064), claim that the winning self-update carried a Welcome, or claim server-side MLS validation. PR review remains a separate follow-up.
