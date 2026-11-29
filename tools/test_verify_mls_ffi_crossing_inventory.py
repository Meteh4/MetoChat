"""The P03-088 gate must notice a new or changed crossing before it lands unclassified."""

from __future__ import annotations

import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-mls-ffi-crossing-inventory.py"
SEND = "native/mls-core/src/send.rs"
PAGE = "docs/security/mls-ffi-crossing-inventory.md"


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p03_088_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        shutil.copytree(ROOT / "native/mls-core/src", self.tmp / "native/mls-core/src")
        (self.tmp / "docs/security").mkdir(parents=True)
        shutil.copy2(ROOT / PAGE, self.tmp / PAGE)

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def run_gate(self) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(self.tmp / "tools" / GATE.name)], capture_output=True, text=True
        )

    def edit(self, rel: str, old: str, new: str) -> None:
        path = self.tmp / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text, f"fixture drifted: {old!r} not in {rel}")
        path.write_text(text.replace(old, new, 1), encoding="utf-8")

    def test_gate_passes_on_the_real_tree(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_an_unclassified_export_is_named(self) -> None:
        self.edit(
            SEND,
            "    pub fn discard_group(&self, operation_id: String)",
            "    pub fn export_secret(&self, label: String) -> Result<Vec<u8>, MlsNativeOutgoingError> {\n"
            "        outgoing_boundary(|| Err(MlsNativeOutgoingError::InvalidInput))\n    }\n\n"
            "    pub fn discard_group(&self, operation_id: String)",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("MlsNativeOutgoingProcessor::export_secret crosses the FFI but is not classified", result.stdout)

    def test_a_new_record_field_must_be_reviewed(self) -> None:
        self.edit(
            SEND,
            "    pub content_digest: Vec<u8>,\n}",
            "    pub content_digest: Vec<u8>,\n    pub exporter_secret: Vec<u8>,\n}",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("record MlsNativeOutgoingResult fields", result.stdout)

    def test_a_changed_return_type_is_caught(self) -> None:
        self.edit(
            PAGE,
            "| `MlsNativeOutgoingProcessor::group_epoch` | `Result<i64, MlsNativeOutgoingError>`",
            "| `MlsNativeOutgoingProcessor::group_epoch` | `Result<u32, MlsNativeOutgoingError>`",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("::group_epoch returns `Result<i64, MlsNativeOutgoingError>`", result.stdout)

    def test_an_unapproved_crossing_type_is_caught(self) -> None:
        self.edit(
            SEND,
            "    pub fn discard_group(&self, operation_id: String)",
            "    pub fn discard_group(&self, operation_id: HashMap<String, String>)",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("outside the approved set", result.stdout)

    def test_dropping_the_fence_marker_length_check_is_caught(self) -> None:
        self.edit(SEND, "serialized_group_state.0.len() != 2 + 32", "serialized_group_state.0.is_empty()")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("34-byte fence marker", result.stdout)


if __name__ == "__main__":
    unittest.main()
