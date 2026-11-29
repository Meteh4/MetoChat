"""The P03-087 gate must fail on exactly the regressions it exists to catch."""

from __future__ import annotations

import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-mls-ffi-panic-boundaries.py"
SEND = "native/mls-core/src/send.rs"


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="p03_087_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        shutil.copytree(ROOT / "native/mls-core/src", self.tmp / "native/mls-core/src")
        shutil.copy2(ROOT / "native/mls-core/Cargo.toml", self.tmp / "native/mls-core/Cargo.toml")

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

    def test_an_export_that_skips_the_boundary_is_named(self) -> None:
        self.edit(
            SEND,
            "    pub fn discard_group(&self, operation_id: String) -> Result<(), MlsNativeOutgoingError> {\n",
            "    pub fn discard_group(&self, operation_id: String) -> Result<(), MlsNativeOutgoingError> {\n"
            "        return Err(MlsNativeOutgoingError::InvalidInput);\n    }\n"
            "    pub fn discard_group_unguarded(&self, operation_id: String) -> Result<(), MlsNativeOutgoingError> {\n",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("without a catch_unwind boundary", result.stdout)
        self.assertIn("discard_group", result.stdout)

    def test_a_boundary_that_stops_mapping_panics_is_caught(self) -> None:
        self.edit(
            SEND,
            "        Err(_) => Err(MlsNativeOutgoingError::InternalFailure),",
            "        Err(payload) => std::panic::resume_unwind(payload),",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("boundary helpers mapping a panic", result.stdout)

    def test_dropping_unwind_from_the_release_profile_is_caught(self) -> None:
        cargo = (self.tmp / "native/mls-core/Cargo.toml").read_text(encoding="utf-8")
        head, _, tail = cargo.partition("[profile.release]")
        self.assertTrue(tail, "fixture drifted: no release profile")
        tail = tail.replace('panic = "unwind"', 'panic = "abort"', 1)
        (self.tmp / "native/mls-core/Cargo.toml").write_text(head + "[profile.release]" + tail, encoding="utf-8")
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('panic = "unwind"', result.stdout)

    def test_a_constructor_doing_work_is_not_exempt(self) -> None:
        self.edit(
            "native/mls-core/src/recovery_state.rs",
            "        Arc::new(Self { backend })",
            "        let _ = backend.clone();\n        Arc::new(Self { backend })",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("MlsRecoveryStateReader::new", result.stdout)


if __name__ == "__main__":
    unittest.main()
