"""Tests for tools/verify-p04-fork-detection-not-built.py.

The gate's whole job is to keep two boxes from being scheduled as verification work when
their subject does not exist. A test suite that only asserts the happy path would let the
gate rot into a rubber stamp, so every figure is broken once here.
"""

from __future__ import annotations

import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-p04-fork-detection-not-built.py"

TOUCHED = (
    "MetoChat_E2EE_Remediation_Roadmap.md",
    "native/mls-core/Cargo.toml",
    "native/mls-core/src/lifecycle.rs",
    "native/mls-core/src/send.rs",
    "native/mls-core/src/group_state_echo.rs",
    "docs/qa/p04-manual-device-runbook.md",
    "docs/security/fork-detection-and-recovery-not-built.md",
    "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesScreen.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceCoordinator.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceStore.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkIncidentWrite.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsObservedForkBarrier.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsGroupStateEchoComparison.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkSuspicionStore.kt",
)


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_fork_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        for rel in TOUCHED:
            self.copy(rel)
        # Every client root must exist or the gate now reports it as an
        # incomplete measurement (it used to skip them silently).
        for root in ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp"):
            (self.tmp / root).mkdir(exist_ok=True)
            (self.tmp / root / "Placeholder.kt").write_text(
                "package placeholder\n", encoding="utf-8"
            )

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def copy(self, rel: str) -> None:
        src, dst = ROOT / rel, self.tmp / rel
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, dst)

    def run_gate(self) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(self.tmp / "tools" / GATE.name)],
            capture_output=True,
            text=True,
        )

    def edit(self, rel: str, old: str, new: str) -> None:
        p = self.tmp / rel
        text = p.read_text(encoding="utf-8")
        self.assertIn(old, text, f"fixture drifted: {rel}")
        p.write_text(text.replace(old, new, 1), encoding="utf-8")

    def test_a_recovery_helper_in_a_previously_unscanned_root_is_caught(self) -> None:
        """shared/ was outside CLIENT_ROOTS until the root list was corrected."""
        (self.tmp / "shared" / "Probe.kt").write_text(
            "package probe\n\ninternal class Probe {\n    fun go() { native.readd(g) }\n}\n",
            encoding="utf-8",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("readd", result.stdout)

    def test_a_missing_client_root_is_an_error_not_a_skip(self) -> None:
        shutil.rmtree(self.tmp / "iosApp")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("incomplete", result.stdout)

    def test_gate_passes_on_the_real_tree(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_checkpoint_history_cancellation_must_propagate(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "observeDirectoryKeyHistory(directory)\n            } catch (cancelled: CancellationException) {\n                throw cancelled\n            } catch (_: Throwable)",
            "observeDirectoryKeyHistory(directory)\n            } catch (_: Throwable)",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("checkpoint key-history cancellation must propagate", result.stdout)

    def test_disabled_fork_executor_still_requires_receipt_id(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
            "receipt.receiptId.isBlank() ||\n                receipt.groupId != receiptGroupId",
            "receipt.groupId != receiptGroupId",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("disabled fork executor must reject blank receipt", result.stdout)

    def test_fork_recovery_identity_cancellation_is_not_swallowed(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
            "suspendRunCatching { identity.deviceInfo().deviceId }",
            "runCatching { identity.deviceInfo().deviceId }",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fork recovery identity cancellation must propagate", result.stdout)

    def test_preparation_refuses_unreadable_fork_verdict(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withLifecycleLock null",
            "false) return@withLifecycleLock null",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("outgoing preparation must refuse", result.stdout)

    def test_preparation_verdict_read_is_required_before_side_effects(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "suspendRunCatching { suspicions.read(deviceId, conversationId) }.getOrNull()",
            "MlsForkSuspicionRead.None",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fork verdict helper must check", result.stdout)

    def test_proposal_verdict_preflight_is_required(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withLifecycleLock MlsSelfUpdateProposalResult.Refused\n            if (!retryPendingAcknowledgements())",
            "false) return@withLifecycleLock MlsSelfUpdateProposalResult.Refused\n            if (!retryPendingAcknowledgements())",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("self-update proposal must refuse", result.stdout)

    def test_rejected_commit_recovery_verdict_preflight_is_required(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused",
            "false) return@withLifecycleLock MlsRejectedCommitRecoveryResult.Refused",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("rejected-Commit recovery must refuse", result.stdout)

    def test_recovery_pending_receipt_cleanup_must_survive_cancellation(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            """                    } == true
                } finally {
                    accepted.clear()
                    acceptedPending = null
                }
                // Native already applied this Commit.""",
            """                    } == true
                }.also {
                    accepted.clear()
                    acceptedPending = null
                }
                // Native already applied this Commit.""",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("rejected-Commit recovery must clear applied pending receipt", result.stdout)

    def test_proposal_pending_receipt_cleanup_must_survive_cancellation(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            """                    } == true
                } finally {
                    accepted.clear()
                    acceptedPending = null
                }
                // The pending Commit was already applied""",
            """                    } == true
                }.also {
                    accepted.clear()
                    acceptedPending = null
                }
                // The pending Commit was already applied""",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("self-update proposal must clear applied pending receipt", result.stdout)

    def test_proposal_pending_divergence_must_stop(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "if (divergent) return@withLifecycleLock MlsSelfUpdateProposalResult.DivergentAfterApply(",
            "if (false) return@withLifecycleLock MlsSelfUpdateProposalResult.DivergentAfterApply(",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("self-update must stop after pending divergence", result.stdout)

    def test_identity_cancellation_must_propagate(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "suspendRunCatching { identity.deviceInfo().deviceId }",
            "runCatching { identity.deviceInfo().deviceId }",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("identity lookup must propagate cancellation", result.stdout)

    def test_fresh_recovery_hash_cleanup_must_survive_echo_cancellation(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            """                    } finally {
                        localHash.fill(0)
                    }
                    if (divergent) MlsRejectedCommitRecoveryResult.DivergentAfterApply(recoveryCommitApplied = true)""",
            """                    }.also {
                        localHash.fill(0)
                    }
                    if (divergent) MlsRejectedCommitRecoveryResult.DivergentAfterApply(recoveryCommitApplied = true)""",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("rejected-Commit recovery must clear fresh accepted hash", result.stdout)

    def test_fresh_proposal_hash_cleanup_must_survive_echo_cancellation(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            """                    } finally {
                        localHash.fill(0)
                    }
                    if (divergent) MlsSelfUpdateProposalResult.DivergentAfterApply(selfUpdateApplied = true)""",
            """                    }.also {
                        localHash.fill(0)
                    }
                    if (divergent) MlsSelfUpdateProposalResult.DivergentAfterApply(selfUpdateApplied = true)""",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("self-update proposal must clear fresh accepted hash", result.stdout)

    def test_checkpoint_recheck_requires_verdict(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            """                ?: return@withLifecycleLock false
            if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withLifecycleLock false
            val epochGroupId""",
            """                ?: return@withLifecycleLock false
            val epochGroupId""",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("leaf checkpoint revalidation must refuse", result.stdout)

    def test_sender_submit_requires_verdict_preflight(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt",
            "lifecycle.maySubmitPreparedMessage(conversationId, accountId, localDeviceId)",
            "true",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("sender must require verdict preflight", result.stdout)

    def test_submit_preflight_requires_bound_device(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "if (currentDevice != deviceId) return@withLifecycleLock false",
            "if (false) return@withLifecycleLock false",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("submit preflight must bind owner/device", result.stdout)

    def test_recovery_pending_divergence_must_stop(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "if (divergent) return@withLifecycleLock MlsRejectedCommitRecoveryResult.DivergentAfterApply(wasRecovery, pending = true)",
            "if (false) return@withLifecycleLock MlsRejectedCommitRecoveryResult.DivergentAfterApply(wasRecovery, pending = true)",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("rejected-Commit recovery must stop after pending divergence", result.stdout)

    def test_recovery_fresh_divergence_must_preserve_applied_status(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "if (divergent) MlsRejectedCommitRecoveryResult.DivergentAfterApply(recoveryCommitApplied = true)",
            "if (divergent) MlsRejectedCommitRecoveryResult.Refused",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fresh recovery divergence must report applied recovery", result.stdout)

    def test_applied_fork_recovery_must_not_be_counted_as_converged(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceCoordinator.kt",
            """                            refused++
                            if (result.recoveryCommitApplied""",
            """                            recovered++
                            if (result.recoveryCommitApplied""",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fork-suspected recovery must count unresolved", result.stdout)

    def test_fresh_self_update_cannot_report_success_on_divergence(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "if (divergent) MlsSelfUpdateProposalResult.DivergentAfterApply(selfUpdateApplied = true)",
            "if (false) MlsSelfUpdateProposalResult.DivergentAfterApply(selfUpdateApplied = true)",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fresh self-update divergence must report", result.stdout)

    def test_matching_echo_cannot_erase_warning(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "// A later matching observation does not prove that the first divergent branch was",
            "selfUpdateSchedules.resolveForkIncidents(deviceId, conversationId, localEcho.epoch)\n            // A later matching observation does not prove that the first divergent branch was",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("matching echo must not automatically erase", result.stdout)

    def test_cadence_must_account_typed_self_update_result(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceCoordinator.kt",
            "outcome.selfUpdateApplied",
            "false",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("scheduled and immediate cadence must account", result.stdout)

    def test_pending_cadence_must_not_erase_immediate_marker(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceCoordinator.kt",
            "recordPendingAccepted(deviceId, conversationId, acceptedAtMillis)",
            "recordAccepted(deviceId, conversationId, acceptedAtMillis)",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pending self-update accounting must preserve", result.stdout)

    def test_persisted_incident_must_block_matching_route(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "incidents?.none { it.conversationId == conversationId } != false",
            "true",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("known incident", result.stdout)

    def test_ambiguous_accept_must_not_discard_native_staging(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "// The server may have committed before the response was lost. Keep staging and quarantine.",
            "native.discardGroup(group.operationId)",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("membership must quarantine unknown accept outcomes", result.stdout)

    def test_each_accept_path_requires_a_quarantine_before_submission(self) -> None:
        path = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
        cases = (
            ("if (!uncertainCommits.begin(accountId, deviceId, conversationId)) {\n                    native.discardGroup(group.operationId)", "membership"),
            ("if (!uncertainCommits.begin(accountId, deviceId, conversationId)) {\n                        native.discardGroup(prepared.operationId)", "rejected-Commit recovery"),
        )
        for needle, label in cases:
            with self.subTest(label=label):
                original = (self.tmp / path).read_text(encoding="utf-8")
                self.edit(path, needle, needle.replace("!uncertainCommits.begin(accountId, deviceId, conversationId)", "false"))
                result = self.run_gate()
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(f"{label} must quarantine unknown accept outcomes", result.stdout)
                (self.tmp / path).write_text(original, encoding="utf-8")

    def test_pending_flush_cancellation_cannot_release_quarantine(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "val flushed = native.commitGroupChecked(accepted.operationId, accepted.epoch, accepted.commitHash.copyOf())",
            "val flushed = try { native.commitGroupChecked(accepted.operationId, accepted.epoch, accepted.commitHash.copyOf()) } catch (e: Exception) { MlsGroupCommitFlushResult.Unknown }",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pending flush must retain quarantine", result.stdout)

    def test_uncertain_commit_cannot_produce_a_debug_snapshot(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            'if (uncertainCommits.blocks(accountId, deviceId, conversationId)) {\n                    return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("commit_state_unknown")',
            'if (false) {\n                    return@withLifecycleLock MlsSelfUpdateProbeResult.Refused("commit_state_unknown")',
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("uncertain commit must fence debug snapshot", result.stdout)

    def test_fresh_false_flush_must_not_release_quarantine(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "if (committed == MlsGroupCommitFlushResult.NotStarted) {",
            "if (committed != MlsGroupCommitFlushResult.Applied) {",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fresh unknown native flush", result.stdout)

    def test_pending_false_flush_must_not_release_quarantine(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "if (flushed != MlsGroupCommitFlushResult.Unknown) {",
            "if (flushed != MlsGroupCommitFlushResult.Applied) {",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pending unknown native flush", result.stdout)

    def test_boolean_false_must_not_be_treated_as_proven_not_started(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt",
            "        MlsGroupCommitFlushResult.Unknown\n    }",
            "        MlsGroupCommitFlushResult.NotStarted\n    }",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("legacy Boolean native flush false must map to unknown", result.stdout)

    def test_quarantine_must_fence_lifecycle_preflight(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            " || uncertainCommits.blocks(accountId, deviceId, conversationId)",
            "",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("uncertain commit must fence", result.stdout)

    def test_pending_recovery_must_preserve_immediate_marker(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceCoordinator.kt",
            "if (result.pending) schedules.recordPendingAccepted",
            "if (result.pending) schedules.recordAccepted",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fork-suspected recovery must count unresolved", result.stdout)

    def test_pending_recovery_must_not_submit_another_replacement(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "if (recoveredPendingCommit) {",
            "if (false) {",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pending recovery acceptance must be reported", result.stdout)

    def test_pending_store_write_must_retain_immediate_marker(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceStore.kt",
            "current.copy(lastAcceptedAtMillis = acceptedAtMillis)\n        }",
            "current.copy(lastAcceptedAtMillis = acceptedAtMillis, immediate = false)\n        }",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pending schedule write must retain", result.stdout)

    def test_incoming_catchup_requires_verdict_preflight(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return false",
            "if (false) return false",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("incoming catch-up must refuse", result.stdout)

    def test_incoming_join_requires_verdict_preflight(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "if (!forkVerdictIsClear(accountId, deviceId, conversationId)) return@withContext MlsAcceptedGroupCommitResult.Refused",
            "if (false) return@withContext MlsAcceptedGroupCommitResult.Refused",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("direct incoming join must refuse", result.stdout)

    def test_remembering_observed_divergence_is_required(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "observedForks.remember(accountId, deviceId, conversationId)",
            "Unit",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("clock failure must not suppress", result.stdout)

    def test_observed_barrier_overflow_must_fail_closed(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsObservedForkBarrier.kt",
            "overflow = true else keys.add(key)",
            "overflow = false else keys.add(key)",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("memory barrier must be bounded", result.stdout)

    def test_unready_readd_cannot_be_enabled_by_accident(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
            "is MlsForkRecoveryPlan.Readd -> false",
            "is MlsForkRecoveryPlan.Readd -> native.enabled",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unready native readd plan", result.stdout)

    def test_direct_readd_must_refuse_before_staging(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
            "if (!supports(MlsForkRecoveryPlan.Readd(devices))) return MlsForkRecoveryOutcome.Failed",
            "",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("direct readd entry lost", result.stdout)

    def test_unready_recovery_does_not_report_availability(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
            "override val available: Boolean = false\n\n    override fun supports(plan: MlsForkRecoveryPlan): Boolean = when (plan)",
            "override val available: Boolean = true\n\n    override fun supports(plan: MlsForkRecoveryPlan): Boolean = when (plan)",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unready native recovery must not report availability", result.stdout)

    def test_unready_reboot_cannot_be_enabled_by_accident(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
            "MlsForkRecoveryPlan.Reboot, MlsForkRecoveryPlan.Stop -> false",
            "MlsForkRecoveryPlan.Reboot, MlsForkRecoveryPlan.Stop -> true",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unready native reboot plan", result.stdout)

    def test_availability_must_be_checked_before_reservation(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
            "if (!executor.supports(plan)) return@withLock MlsForkRecoveryResult.Unavailable",
            "if (!executor.available) return@withLock MlsForkRecoveryResult.Unavailable",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("plan availability must be checked before reserving", result.stdout)

    def test_direct_reboot_must_refuse_before_staging(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
            "if (!supports(MlsForkRecoveryPlan.Reboot)) return MlsForkRecoveryOutcome.Failed",
            "",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("direct reboot entry lost", result.stdout)

    def test_uncertain_attempt_barrier_is_required(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
            "if (suspicion.recoveryInFlight) return@withLock MlsForkRecoveryResult.Unavailable",
            "",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("uncertain recovery must block", result.stdout)

    def test_each_store_reserves_the_barrier(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkSuspicionStore.kt",
            "current.copy(recoveryAttemptsStarted = next, recoveryInFlight = true)",
            "current.copy(recoveryAttemptsStarted = next)",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("both suspicion stores must reserve", result.stdout)

    def test_legacy_started_attempts_are_uncertain(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkSuspicionStore.kt",
            "recoveryInFlight = recoveryInFlight ?: (recoveryAttemptsStarted > 0)",
            "recoveryInFlight = recoveryInFlight ?: false",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("legacy started attempts", result.stdout)

    def test_post_submit_staging_cannot_be_discarded(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
            "return MlsForkRecoveryOutcome.Uncertain",
            "native.discardGroup(staged.operationId)\n                    return MlsForkRecoveryOutcome.Uncertain",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("post-submit uncertainty", result.stdout)

    def test_removing_the_pure_comparator_is_measured(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsGroupStateEchoComparison.kt",
            "internal object MlsGroupStateEchoComparator",
            "internal object MissingGroupStateEchoComparator",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pure echo comparator definitions", result.stdout)

    def test_a_production_comparator_call_is_not_misreported_as_unbuilt(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "var lastSequence = afterSequence",
            "MlsGroupStateEchoComparator.compare(localEcho, peerEchoes)\n            var lastSequence = afterSequence",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("production echo-comparator calls", result.stdout)

    def test_locally_accepted_commits_keep_the_echo_publication_path(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            """                val divergent = try {
                    publishLocallyAcceptedGroupStateEcho(
                        conversationId = conversationId,
                        accountId = accountId,
                        deviceId = deviceId,
                        event = receipt.toEchoEvent(accountId, deviceId),
                    )
                } finally {
                    localHash.fill(0)
                }""",
            """                val divergent = false
                localHash.fill(0)""",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("local accepted-Commit echo call sites", result.stdout)

    def test_a_recovery_attempt_counter_only_in_tests_is_not_production(self) -> None:
        test_source = self.tmp / "core/src/commonTest/kotlin/probe/RecoveryTest.kt"
        test_source.parent.mkdir(parents=True, exist_ok=True)
        test_source.write_text(
            "class RecoveryTest { val recoveryAttempts = 0; fun run() { recoveryAttempts += 1 } }",
            encoding="utf-8",
        )
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_an_epoch_authenticator_appearing_in_client_code_is_caught(self) -> None:
        """Raw authenticator identifiers must not escape the native boundary."""
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "var lastSequence = afterSequence",
            "val authenticator = group.epoch_authenticator\n            var lastSequence = afterSequence",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("raw epoch_authenticator names", result.stdout)

    def test_native_echo_verification_must_bind_the_expected_authenticator_fingerprint(self) -> None:
        self.edit(
            "native/mls-core/src/group_state_echo.rs",
            "        || echo.epoch_authenticator_fingerprint != expected_epoch_authenticator_fingerprint\n",
            "",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("not bound to the expected authenticator fingerprint", result.stdout)

    def test_removing_the_native_fingerprint_export_is_caught(self) -> None:
        self.edit(
            "native/mls-core/src/send.rs",
            "    pub fn group_epoch_authenticator_fingerprint(\n",
            "    fn group_epoch_authenticator_fingerprint(\n",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fingerprint exports", result.stdout)

    def test_a_readd_call_site_is_caught(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "var lastSequence = afterSequence",
            "group.readd(forkedLeaves)\n            var lastSequence = afterSequence",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("readd", result.stdout)

    def test_pending_divergence_refusal_is_pinned(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "            if (divergent) return@withLifecycleLock null\n        }\n\n        val entries",
            "        }\n\n        val entries",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pending accepted Commit divergence", result.stdout)

    def test_fresh_divergence_refusal_is_pinned(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "                if (divergent) return@withLifecycleLock null\n                resolveOutgoingConversationLocked(",
            "                resolveOutgoingConversationLocked(",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fresh accepted Commit divergence", result.stdout)

    def test_unguarded_clock_is_caught(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "val now = suspendRunCatching { nowMillis() }.getOrNull()?.takeIf { it >= 0L }",
            "val now = nowMillis().takeIf { it >= 0L }",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("clock failure", result.stdout)

    def test_unguarded_incident_write_is_caught(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "recordForkIncidentSafely {",
            "run {",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("incident write failure", result.stdout)

    def test_incident_helper_losing_cancellation_safe_catch_is_caught(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkIncidentWrite.kt",
            "suspendRunCatching { write() }.getOrDefault(false)",
            "write()",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("incident write failure", result.stdout)

    def test_the_fork_resolution_feature_being_removed_is_caught(self) -> None:
        """The gate's point is that the capability is enabled and unused."""
        self.edit(
            "native/mls-core/Cargo.toml",
            'features = ["fork-resolution"]',
            'features = []',
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fork-resolution", result.stdout)

    def test_the_staleness_skip_moving_is_caught(self) -> None:
        """The one local-vs-log comparison is load-bearing for this page's argument."""
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "if (localEpoch != null && event.claimedPriorEpoch < localEpoch) {",
            "if (localEpoch != null && event.claimedPriorEpoch <= localEpoch) {",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        # The page quotes this line verbatim, so the gate reports it as a misquote
        # rather than as a stale-cursor count - both are the same defect.
        self.assertIn("claimedPriorEpoch", result.stdout)

    def test_the_page_drifting_from_lifecycle_rs_is_caught(self) -> None:
        self.edit(
            "docs/security/fork-detection-and-recovery-not-built.md",
            "`accepted_commit_hash` appears **14** times",
            "`accepted_commit_hash` appears **12** times",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("lifecycle.rs has", result.stdout)

    def test_the_page_losing_a_box_is_caught(self) -> None:
        self.edit(
            "docs/security/fork-detection-and-recovery-not-built.md",
            "**Boxes:** P04-058, P04-059.",
            "**Boxes:** P04-058.",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("P04-059", result.stdout)

    def test_the_runbook_unlabelling_a_box_is_caught(self) -> None:
        self.edit(
            "docs/qa/p04-manual-device-runbook.md",
            "| `P04-058` | **OPEN / PARTIAL** — accepted-Commit echoes",
            "| `P04-058` | runnable — accepted-Commit echoes",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("P04-058", result.stdout)


if __name__ == "__main__":
    unittest.main()
