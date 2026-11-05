#!/usr/bin/env python3
"""Host-only regression checks for stale Android MLS/JNI libraries; no device required."""

import platform
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


REPO = Path(__file__).resolve().parents[2]
SCRIPT = REPO / "scripts/verify-android-mls-native.py"
JNI = "Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_operationSetVersion"
RUST = "metochat_mls_v2_operation_set_version"


class AndroidMlsNativePackagingTest(unittest.TestCase):
    def test_product_build_checks_actual_native_exports(self) -> None:
        gradle = (REPO / "androidApp/build.gradle.kts").read_text()
        builder = (REPO / "scripts/build-android-mls-native.sh").read_text()
        self.assertIn('tasks.register<Exec>("verifyAndroidMlsNative")', gradle)
        self.assertIn('rootProject.file("scripts/verify-android-mls-native.py")', gradle)
        self.assertIn('it.name == "preBuild"', gradle)
        self.assertIn('dependsOn(verifyAndroidMlsNative)', gradle)
        self.assertIn('verify-android-mls-native.py" --abi "$ABI"', builder)


@unittest.skipUnless(sys.platform == "linux" and shutil.which("cc"),
                     "Synthetic ELF fixtures require a Linux C compiler")
class ElfExportTest(unittest.TestCase):
    def setUp(self) -> None:
        abi = {"x86_64": "x86_64", "aarch64": "arm64-v8a"}.get(platform.machine())
        if abi is None:
            self.skipTest("Unknown ELF host architecture")
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.abi = abi
        self.folder = self.root / "core/data/src/androidMain/jniLibs" / abi
        self.folder.mkdir(parents=True)

    def shared_library(self, name: str, symbol: str) -> None:
        subprocess.run(["cc", "-shared", "-fPIC", "-x", "c", "-", "-o", str(self.folder / name)],
                       input=f"int {symbol}(void) {{ return 1; }}\n", text=True,
                       capture_output=True, check=True)

    def verify(self, *args: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run([sys.executable, str(SCRIPT), "--root", str(self.root), *args],
                              capture_output=True, text=True, check=False)

    def test_pair_with_exact_dynamic_exports_passes(self) -> None:
        self.shared_library("libmetochat_mls_native.so", RUST)
        self.shared_library("libmetochat_mls_jni.so", JNI)
        result = self.verify()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn(self.abi, result.stdout)

    def test_old_jni_library_is_rejected_even_when_rust_has_new_export(self) -> None:
        self.shared_library("libmetochat_mls_native.so", RUST)
        self.shared_library("libmetochat_mls_jni.so", "old_abi_version")
        result = self.verify()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("libmetochat_mls_jni.so: missing current MLS export", result.stderr)
        self.assertIn("Do not uninstall", result.stderr)

    def test_old_rust_library_or_missing_pair_is_rejected(self) -> None:
        self.shared_library("libmetochat_mls_jni.so", JNI)
        self.assertNotEqual(self.verify().returncode, 0)
        self.shared_library("libmetochat_mls_native.so", "old_abi_version")
        self.assertIn("libmetochat_mls_native.so: missing current MLS export",
                      self.verify().stderr)

    def test_symbol_text_not_exported_and_wrong_architecture_are_rejected(self) -> None:
        self.shared_library("libmetochat_mls_native.so", RUST)
        # A string in the ELF file is not a defined dynamic JNI function.
        subprocess.run(["cc", "-shared", "-fPIC", "-x", "c", "-", "-o",
                        str(self.folder / "libmetochat_mls_jni.so")],
                       input=f'const char *unused = "{JNI}";\n', text=True,
                       capture_output=True, check=True)
        self.assertIn("libmetochat_mls_jni.so: missing current MLS export",
                      self.verify().stderr)
        self.shared_library("libmetochat_mls_jni.so", JNI)
        other_abi = "arm64-v8a" if self.abi == "x86_64" else "x86_64"
        wrong = self.root / "core/data/src/androidMain/jniLibs" / other_abi
        wrong.mkdir(parents=True)
        for name in ("libmetochat_mls_native.so", "libmetochat_mls_jni.so"):
            shutil.copyfile(self.folder / name, wrong / name)
        self.assertIn("wrong ELF type or Android architecture", self.verify("--abi", other_abi).stderr)
        self.assertEqual(self.verify("--abi", self.abi).returncode, 0)

    def test_missing_native_libraries_fail_instead_of_shipping_plaintext(self) -> None:
        self.assertIn("libmetochat_mls_native.so: missing current MLS export", self.verify().stderr)
        self.folder.rmdir()
        self.assertIn("no Android MLS native libraries", self.verify().stderr)


if __name__ == "__main__":
    unittest.main()
