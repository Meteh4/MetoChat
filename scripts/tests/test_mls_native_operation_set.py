#!/usr/bin/env python3
"""Host-only contract checks. Not a compiled archive or an on-device MLS test."""

import hashlib
import re
import unittest
from pathlib import Path


REPO = Path(__file__).resolve().parents[2]
RUST = (REPO / "core/mls-native/src/session_ffi.rs").read_text()
HEADER = (REPO / "core/mls-native/include/metochat_mls_native.h").read_text()
JNI = (REPO / "core/mls-native/jni/metochat_mls_jni.c").read_text()
IOS = (REPO / "core/data/src/iosMain/kotlin/com/metoly/metochat/core/data/e2ee/IosMlsNative.kt").read_text()
ANDROID = (REPO / "core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsNativeJni.kt").read_text()
DESKTOP = (REPO / "core/data/src/jvmMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsNativeJni.kt").read_text()
SYMBOL = "metochat_mls_v2_operation_set_version"
# A change to any operation name or request fields must bump the exported version and update
# this snapshot. Response changes also require a manual version bump (not fingerprinted here).
OPERATION_SET_SHA256 = {1: "4a546a8bd975a425024a1f401776d847c7114700808f6a1f60637b5b75c1e477"}


class MlsNativeOperationSetTest(unittest.TestCase):
    def test_v2_operation_schema_is_versioned(self) -> None:
        match = re.search(r"(?s)enum SessionOperation \{(.*?)\n\}\n\n", RUST)
        self.assertIsNotNone(match)
        schema = re.sub(r"\s+", "", re.sub(r"//[^\n]*", "", match.group(1)))
        version = re.search(rf"pub extern \"C\" fn {SYMBOL}\(\) -> u32 \{{ (\d+) \}}", RUST)
        self.assertIsNotNone(version)
        self.assertIn("#[unsafe(no_mangle)]\npub extern \"C\" fn " + SYMBOL, RUST)
        self.assertIn("HiddenHistory {", match.group(1))
        self.assertIn("LocalComparisonSnapshot {", match.group(1))
        self.assertIn("IndexedGroupTitle {", match.group(1))
        self.assertEqual(hashlib.sha256(schema.encode()).hexdigest(),
                         OPERATION_SET_SHA256[int(version.group(1))],
                         "Change to session operations requires an operation-set version bump")
        self.assertIn("uint32_t " + SYMBOL + "(void);", HEADER)

    def test_all_platforms_check_operation_set_before_opening_store(self) -> None:
        self.assertIn("import com.metoly.metochat.core.data.e2ee.ffi." + SYMBOL, IOS)
        self.assertRegex(IOS, rf"(?s)check\(metochat_mls_v1_abi_version\(\).*?"
                              rf"{SYMBOL}\(\)\.toInt\(\) == 1\)")
        self.assertLess(IOS.index(SYMBOL + "().toInt() == 1"), IOS.index("fun create(path:"))
        self.assertIn("Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_operationSetVersion", JNI)
        self.assertIn("return (jint)" + SYMBOL + "();", JNI)
        for name, platform in (("Android", ANDROID), ("Desktop", DESKTOP)):
            with self.subTest(platform=name):
                self.assertIn("check(abiVersion() == 2 && operationSetVersion() == 1)", platform)
                self.assertIn("external fun operationSetVersion(): Int", platform)
                self.assertLess(platform.index("operationSetVersion() == 1"), platform.index("external fun create("))


if __name__ == "__main__":
    unittest.main()
