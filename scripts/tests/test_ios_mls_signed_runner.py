#!/usr/bin/env python3
"""Mock the Mac-only CLI to check signed iOS runner install/launch decisions."""

import importlib.util
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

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
                     "ios_mls_simulator_entitlements.py", "run_ios_mls_app_tests.py"):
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
    'simctl getenv')
        [[ "${STUB_NO_TMP:-}" == 1 ]] || echo "$STUB_SIM_TMP"
        ;;
    'simctl terminate') ;;
    'simctl launch')
        if [[ "${STUB_LAUNCH_FAIL:-}" == 1 ]]; then echo 'SpringBoard denied' >&2; exit 1; fi
        out=''; err=''; filter=''
        for arg in "$@"; do
            case "$arg" in
                --stdout=*) out="${arg#--stdout=}" ;;
                --stderr=*) err="${arg#--stderr=}" ;;
                --ktest_filter=*) filter="$arg" ;;
                --console*) echo 'console pipes are forbidden' >&2; exit 24 ;;
            esac
        done
        [[ -n "$out" && -n "$err" ]] || exit 25
        if [[ "${STUB_NO_OUTPUT:-}" == 1 ]]; then
            echo 'com.metoly.metochat.mls.signedtests: 999999999'
            exit 0
        fi
        if [[ "${STUB_STALL:-}" == 1 ]]; then
            echo '[ RUN ] neverCompletes' > "$out"
            echo "com.metoly.metochat.mls.signedtests: $STUB_LAUNCH_PID"
            exit 0
        fi
        for name in keychainSqlcipherSignerAndExactPackagesSurviveColdReopen \\
                    deletedKeychainItemAndPartialReservationNeverRegenerate \\
                    serviceScopedErasureClearsOrphanedKeysAndReservations; do
            echo "[ RUN ] $name" >> "$out"; echo "[ OK ] $name" >> "$out"
        done
        count=3
        if [[ -z "$filter" ]]; then
            for ((i=0; i<498; i++)); do
                echo "[ RUN ] extraTest$i" >> "$out"
                echo "[ OK ] extraTest$i" >> "$out"
            done
            count=501
        fi
        if [[ "${STUB_NOISY:-}" == 1 ]]; then
            head -c 262144 /dev/zero | tr '\\0' x >> "$out"
            echo >> "$out"
        fi
        if [[ "${STUB_INVALID:-}" == 1 ]]; then
            echo '[ FAILED ] one test failed' >> "$out"
        else
            echo "[ PASSED ] $count tests." >> "$out"
        fi
        echo 'simulator stderr warning' > "$err"
        echo 'com.metoly.metochat.mls.signedtests: 999999999'
        ;;
    'simctl spawn') echo 'amfid: representative launch diagnostic' ;;
    *) exit 23 ;;
esac
""")
        for stub in self.stub_bin.iterdir():
            stub.chmod(0o755)
        self.events = self.root / "events.log"
        self.installed = self.root / "installed/MetoChatMlsTests.app"
        self.sim_tmp = self.root / "simulator-tmp"
        self.sim_tmp.mkdir()
        self.env = {**os.environ, "PATH": f"{self.stub_bin}:{os.environ['PATH']}",
                    "STUB_EVENTS": str(self.events), "STUB_INSTALLED": str(self.installed),
                    "STUB_SIM_TMP": str(self.sim_tmp)}

    def run_tests(self, mode: str = "smoke", *, fail_launch: bool = False,
                  noisy: bool = False, invalid: bool = False,
                  missing_tmp: bool = False, no_output: bool = False) -> subprocess.CompletedProcess[str]:
        return subprocess.run(["bash", str(self.root / "scripts/run-ios-mls-signed-tests.sh"), mode],
                              env={**self.env, "STUB_LAUNCH_FAIL": str(int(fail_launch)),
                                   "STUB_NOISY": str(int(noisy)),
                                   "STUB_INVALID": str(int(invalid)),
                                   "STUB_NO_TMP": str(int(missing_tmp)),
                                   "STUB_NO_OUTPUT": str(int(no_output))},
                              capture_output=True, text=True, check=False)

    def run_smoke(self, *, fail_launch: bool = False) -> subprocess.CompletedProcess[str]:
        return self.run_tests(fail_launch=fail_launch)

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

    def test_all_reads_large_output_from_device_files_without_console_pipe(self) -> None:
        result = self.run_tests("all", noisy=True)
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        self.assertIn("verification passed: 501 real simulator tests", result.stdout)
        log = self.der.parent / "all.log"
        self.assertGreater(log.stat().st_size, 262144)
        self.assertIn("[simulator stderr]\nsimulator stderr warning", log.read_text())
        self.assertIn("--stdout=", self.events.read_text())
        self.assertIn("--stderr=", self.events.read_text())
        self.assertNotIn("--console", self.events.read_text())
        self.assertFalse(list(self.sim_tmp.iterdir()), "simulator capture files must be cleaned")

    def test_all_never_accepts_a_failed_result_even_with_501_started_tests(self) -> None:
        result = self.run_tests("all", invalid=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("verification passed", result.stdout)
        self.assertIn("verification failed", result.stderr)

    def test_missing_simulator_tmpdir_fails_closed_before_launch(self) -> None:
        result = self.run_tests(missing_tmp=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("TMPDIR is unavailable", result.stderr)
        self.assertNotIn("simctl launch", self.events.read_text())
        self.assertNotIn("verification passed", result.stdout)

    def test_empty_device_output_never_counts_as_a_pass(self) -> None:
        result = self.run_tests(no_output=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("verification failed", result.stderr)
        self.assertNotIn("verification passed", result.stdout)

    def test_stalled_test_app_is_sampled_and_terminated_without_passing(self) -> None:
        spec = importlib.util.spec_from_file_location("ios_mls_app_tests", REPO / "scripts/run_ios_mls_app_tests.py")
        assert spec is not None and spec.loader is not None
        capture = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(capture)
        log = self.der.parent / "stalled.log"
        with patch.dict(os.environ, {**self.env, "STUB_STALL": "1",
                                         "STUB_LAUNCH_PID": str(os.getpid())}):
            with patch.object(capture, "MAX_TEST_STALL_SECONDS", 0.2), \
                 patch.object(capture, "sample_stalled_app") as sample:
                status = capture.run("SIM-123", "smoke", log)
        self.assertEqual(status, 65)
        sample.assert_called_once()
        self.assertIn("[ RUN ] neverCompletes", log.read_text())
        self.assertNotIn("[ PASSED ]", log.read_text())
        self.assertIn("xcrun simctl terminate SIM-123", self.events.read_text())
        self.assertFalse(list(self.sim_tmp.iterdir()))


if __name__ == "__main__":
    unittest.main()
