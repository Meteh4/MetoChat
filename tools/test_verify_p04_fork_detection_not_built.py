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
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsGroupStateEchoComparison.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt",
    "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesScreen.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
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

    def test_removing_the_pure_comparator_is_measured(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsGroupStateEchoComparison.kt",
            "internal object MlsGroupStateEchoComparator",
            "internal object MissingGroupStateEchoComparator",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pure echo comparator definitions", result.stdout)

    def test_an_extra_production_comparator_call_is_measured(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "var lastSequence = afterSequence",
            "MlsGroupStateEchoComparator.compare(localEcho, peerEchoes)\n            var lastSequence = afterSequence",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("production echo-comparator calls", result.stdout)

    def test_dropping_the_fail_closed_catch_up_arm_is_caught(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "is MlsAcceptedGroupCommitResult.ForkSuspected -> return false",
            "else -> return false",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("failing closed on ForkSuspected", result.stdout)

    def test_dropping_the_persisted_fork_gate_is_caught(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
            "        if (forkSuspectedFor(deviceId, conversationId)) return false\n",
            "",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("refusing on a recorded fork", result.stdout)

    def test_hiding_the_devices_fork_notice_is_caught(self) -> None:
        self.edit(
            "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesScreen.kt",
            "            DeviceForkNotice(state)\n",
            "",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("fork-notice renders", result.stdout)

    def test_running_the_helper_before_reserving_the_attempt_is_caught(self) -> None:
        rel = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt"
        self.edit(rel, "        val reserved = suspendRunCatching {", "        executor.reboot(accountId, deviceId, conversationId)\n        val reserved = suspendRunCatching {")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("reserved durably first", result.stdout)

    def test_an_executor_claiming_availability_is_caught(self) -> None:
        self.edit(
            "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt",
            "    override val available: Boolean = false",
            "    override val available: Boolean = true",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("reporting available", result.stdout)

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
            "`accepted_commit_hash` appears **16** times",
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
            "| `P04-058` | **OPEN / PARTIAL** — a signed echo",
            "| `P04-058` | runnable — a signed echo",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("P04-058", result.stdout)


if __name__ == "__main__":
    unittest.main()
