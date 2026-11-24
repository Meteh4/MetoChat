"""Regression tests for the P04-068 staged self-update source gate."""
from __future__ import annotations

import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-mls-self-update-round-trip.py"
FILES = (
    "native/mls-core/src/lifecycle.rs",
    "native/mls-core/src/send.rs",
    "core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/e2ee/AndroidMlsNativeOutgoingAdapter.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceCoordinator.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceStore.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsPastEpochSecretCleanup.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsNativeLifecycle.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/di/DataModule.kt",
    "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsSelfUpdateCadenceTest.kt",
    "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DefaultDeviceSecurityCenter.kt",
    "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesViewModel.kt",
    "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesScreen.kt",
    "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesContract.kt",
    "feature/profile/impl/src/commonTest/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesViewModelTest.kt",
    "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/device/DefaultDeviceSecurityCenterTest.kt",
    "native/mls-core/bindings/kotlin/uniffi/metochat_mls_core/metochat_mls_core.kt",
    "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinatorCatchUpTest.kt",
    "docs/security/mls-self-update-round-trip.md",
    "MetoChat_E2EE_Remediation_Roadmap.md",
)


class SelfUpdateGateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p04_068_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        for rel in FILES:
            target = self.tmp / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, target)

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def run_gate(self) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(self.tmp / "tools" / GATE.name)],
            capture_output=True,
            text=True,
        )

    def edit(self, rel: str, old: str, new: str) -> None:
        path = self.tmp / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text, f"fixture drifted: {old!r} not in {rel}")
        path.write_text(text.replace(old, new), encoding="utf-8")

    def test_gate_accepts_validated_implementation_and_closed_box(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("P04-068 closed, PCS unclaimed", result.stdout)

    def test_removing_force_self_update_is_caught(self) -> None:
        self.edit("native/mls-core/src/lifecycle.rs", ".force_self_update(true)", ".force_self_update(false)")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("forces a path", result.stdout)

    def test_consuming_unrelated_proposals_is_caught(self) -> None:
        self.edit("native/mls-core/src/lifecycle.rs", ".consume_proposal_store(false)", ".consume_proposal_store(true)")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("not consumed", result.stdout)

    def test_unstaged_cadence_counter_is_caught(self) -> None:
        self.edit("native/mls-core/src/lifecycle.rs", "counter.to_be_bytes()", "counter.to_le_bytes()")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("counter is staged", result.stdout)

    def test_missing_android_native_caller_is_caught(self) -> None:
        self.edit("core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/e2ee/AndroidMlsNativeOutgoingAdapter.kt", ".selfUpdateGroup(accountId, deviceId, nativeGroupId)", ".ensureGroup(accountId, deviceId, nativeGroupId, encodedPackages)")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Android calls", result.stdout)

    def test_dropping_welcomeless_ds_route_is_caught(self) -> None:
        self.edit("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt", 'welcome = ""', 'welcome = "placeholder"')
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("welcomeless", result.stdout)

    def test_dropping_receipt_hash_check_is_caught(self) -> None:
        self.edit("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt", "receipt.commitHash.equals(localHash.toLowerHex(), ignoreCase = true)", "receipt.commitHash.isNotBlank()")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("hash receipt", result.stdout)

    def test_removing_user_reported_compromise_action_is_caught(self) -> None:
        self.edit(
            "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesViewModel.kt",
            "center.requestImmediateMlsSelfUpdateForJoinedGroups()",
            "false",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("user-reported compromise action", result.stdout)

    def test_closure_without_owner_supplied_host_test_evidence_is_caught(self) -> None:
        self.edit("docs/security/mls-self-update-round-trip.md", "BUILD SUCCESSFUL in 50s", "BUILD FAILED in 50s")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("owner-supplied Kotlin host-test result", result.stdout)

    def test_reopening_the_validated_box_is_caught(self) -> None:
        self.edit("docs/security/mls-self-update-round-trip.md", "P04-068 is **CLOSED**", "P04-068 remains **OPEN**")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("record closure after acceptance", result.stdout)

    def test_missing_user_supplied_two_device_proof_is_caught(self) -> None:
        self.edit(
            "docs/security/mls-self-update-round-trip.md",
            "UPDATED;epoch=2;accepted_updates=1",
            "UPDATED;epoch=1;accepted_updates=0",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("user-supplied two-device", result.stdout)

    def test_omitting_build_warning_distinction_is_caught(self) -> None:
        page = self.tmp / "docs/security/mls-self-update-round-trip.md"
        text = page.read_text(encoding="utf-8")
        page.write_text(text.replace("four `dead_code` warnings", "zero warnings"), encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("warnings from errors", result.stdout)


if __name__ == "__main__":
    unittest.main()
