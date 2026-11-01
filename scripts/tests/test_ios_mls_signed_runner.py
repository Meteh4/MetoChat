#!/usr/bin/env python3
"""Mock the Mac-only CLI to check signed iOS runner install/launch decisions."""

import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from test_ios_mls_simulator_entitlements import ios, mock_macho

REPO = Path(__file__).resolve().parents[2]
TEST_NAMES = (
    "keychainSqlcipherSignerAndExactPackagesSurviveColdReopen",
    "deletedKeychainItemAndPartialReservationNeverRegenerate",
    "serviceScopedErasureClearsOrphanedKeysAndReservations",
)


class SignedRunnerTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.bin = self.root / "core/data/build/bin/iosSimulatorArm64/debugTest/tests.kexe"
        self.bin.parent.mkdir(parents=True)
        scripts = self.root / "scripts"
        scripts.mkdir()
        for name in ("run-ios-mls-signed-tests.sh", "ios-mls-signed-tests.entitlements",
                     "ios_mls_simulator_entitlements.py"):
            shutil.copyfile(REPO / "scripts" / name, scripts / name)
        self.der = self.root / "core/data/build/ios-mls-signed-tests/MetoChatMlsTests.entitlements.der"
        xml = (scripts / "ios-mls-signed-tests.entitlements").read_bytes()
        der = ios.encode_der(xml)
        self.der.parent.mkdir(parents=True)
        self.der.write_bytes(der)
        self.bin.write_bytes(mock_macho({"__entitlements": xml, "__ents_der": der}))
        self.stub_bin = self.root / "stub-bin"
        self.stub_bin.mkdir()
        (self.stub_bin / "uname").write_text("#!/usr/bin/env bash\necho Darwin\n")
        (self.stub_bin / "codesign").write_text("""#!/usr/bin/env bash
printf 'codesign %s\\n' "$*" >> "$STUB_EVENTS"
if [[ "$1" == '--force' ]]; then
    for arg in "$@"; do [[ "$arg" != '--entitlements' ]] || exit 21; done
fi
""")
        (self.stub_bin / "xcrun").write_text("""#!/usr/bin/env bash
printf 'xcrun %s\\n' "$*" >> "$STUB_EVENTS"
case "$1 $2" in
    'simctl list') echo '{"devices":{"iOS 18.2":[{"state":"Booted","isAvailable":true,"name":"iPhone 16","udid":"SIM-123"}]}}' ;;
    'simctl bootstatus') ;;
    'simctl get_app_container')
        [[ -f "$STUB_INSTALLED/MetoChatMlsTests" ]] || exit 1
        echo "$STUB_INSTALLED"
        ;;
    'simctl install')
        mkdir -p "$(dirname "$STUB_INSTALLED")"
        cp -R "$4" "$STUB_INSTALLED"
        ;;
    'simctl uninstall') exit 22 ;;
    'simctl launch')
        if [[ "${STUB_LAUNCH_FAIL:-}" == 1 ]]; then echo 'SpringBoard denied' >&2; exit 1; fi
        for name in keychainSqlcipherSignerAndExactPackagesSurviveColdReopen \\
                    deletedKeychainItemAndPartialReservationNeverRegenerate \\
                    serviceScopedErasureClearsOrphanedKeysAndReservations; do
            echo "[ RUN ] $name"; echo "[ OK ] $name"
        done
        echo '[ PASSED ] 3 tests.'
        ;;
    'simctl spawn') echo 'amfid: representative launch diagnostic' ;;
    *) exit 23 ;;
esac
""")
        for stub in self.stub_bin.iterdir():
            stub.chmod(0o755)
        self.events = self.root / "events.log"
        self.installed = self.root / "installed/MetoChatMlsTests.app"
        self.env = {**os.environ, "PATH": f"{self.stub_bin}:{os.environ['PATH']}",
                    "STUB_EVENTS": str(self.events), "STUB_INSTALLED": str(self.installed)}

    def run_smoke(self, *, fail_launch: bool = False) -> subprocess.CompletedProcess[str]:
        return subprocess.run(["bash", str(self.root / "scripts/run-ios-mls-signed-tests.sh"), "smoke"],
                              env={**self.env, "STUB_LAUNCH_FAIL": "1" if fail_launch else "0"},
                              capture_output=True, text=True, check=False)

    def test_first_install_then_reuse_without_uninstall_or_entitlement_signature(self) -> None:
        first = self.run_smoke()
        self.assertEqual(first.returncode, 0, first.stderr + first.stdout)
        second = self.run_smoke()
        self.assertEqual(second.returncode, 0, second.stderr + second.stdout)
        self.assertIn("skipping reinstall", second.stdout)
        events = self.events.read_text()
        self.assertEqual(events.count("xcrun simctl install"), 1)
        self.assertNotIn("xcrun simctl uninstall", events)
        signed = [line for line in events.splitlines() if line.startswith("codesign --force")]
        self.assertEqual(len(signed), 2)
        self.assertTrue(all("--sign - --timestamp=none" in line for line in signed))
        self.assertTrue(all("--entitlements" not in line for line in signed))
        for name in TEST_NAMES:
            self.assertIn(name, first.stdout)

    def test_launch_denial_collects_process_logs_and_never_claims_tests(self) -> None:
        result = self.run_smoke(fail_launch=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("verification passed", result.stdout)
        self.assertNotIn("uninstall", self.events.read_text())
        self.assertIn('process == "amfid"', self.events.read_text())
        self.assertIn('process == "launchd_sim"', self.events.read_text())
        self.assertIn('process == "runningboardd"', self.events.read_text())
        diagnostic = self.der.parent / "smoke-launch-diagnostics.log"
        self.assertIn("amfid: representative", diagnostic.read_text())

    def test_missing_section_fails_before_sign_or_install(self) -> None:
        self.bin.write_bytes(mock_macho({"__entitlements":
            (self.root / "scripts/ios-mls-signed-tests.entitlements").read_bytes()}))
        result = self.run_smoke()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Missing/stale", result.stderr)
        if self.events.exists():
            self.assertNotIn("codesign", self.events.read_text())
            self.assertNotIn("simctl install", self.events.read_text())


if __name__ == "__main__":
    unittest.main()
