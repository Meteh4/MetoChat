"""Tests for tools/verify-test-output-cannot-masquerade-as-failure.py.

The gate exists because four suites spent a long time reporting red while every one of
their cases passed. So the tests here must prove the gate sees the two ways that happens:
a patch that still prints, and a patch that stops printing but also swallows the exit.
"""

from __future__ import annotations

import pathlib
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
GATE = ROOT / "tools/verify-test-output-cannot-masquerade-as-failure.py"

LEDGER_TEST = "tools/test_verify_ledger_truncate_guard.py"
BUDGET_TEST = "tools/test_verify_mls_write_budget.py"
LEDGER_GATE = "tools/verify-ledger-truncate-guard.py"


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="masq_"))
        (self.tmp / "tools").mkdir()
        shutil.copy2(GATE, self.tmp / "tools" / GATE.name)
        # The gate counts patches across every test file, so the fixture needs all of them -
        # copying only the two it mutates made it report "measured 2, pins 4" against itself.
        for src in (ROOT / "tools").glob("test_*.py"):
            shutil.copy2(src, self.tmp / "tools" / src.name)
        # It also shells out to the ledger verifier, which must be present and runnable, and
        # that verifier reads supabase/migrations - so the fixture needs the real SQL too.
        # Every gate a test file patches must exist too: the gate reads `fail()` from the gate's
        # own source to learn whether the replaced function used to raise SystemExit.
        for name in ("test_verify_mls_write_budget", "test_verify_message_access_gates",
                     "test_verify_mls_key_history_ledger", "test_verify_ledger_truncate_guard"):
            src = ROOT / "tools" / (name[len("test_"):].replace("_", "-") + ".py")
            if src.is_file():
                shutil.copy2(src, self.tmp / "tools" / src.name)
        for src in (ROOT / "supabase" / "migrations").glob("*.sql"):
            dst = self.tmp / "supabase" / "migrations" / src.name
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(src, dst)

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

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

    def test_gate_passes_on_the_real_tree(self) -> None:
        result = self.run_gate()
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_a_patch_that_calls_the_original_is_caught(self) -> None:
        """The original defect, restored: the collected message also gets printed."""
        self.edit(
            LEDGER_TEST,
            "    recorded.append(message)",
            "    recorded.append(message)\n    _original_fail(message)",
        )
        # Re-introduce the saved original the gate looks for.
        self.edit(
            LEDGER_TEST,
            "recorded: list[str] = []",
            "recorded: list[str] = []\n_original_fail = guard.fail",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("do not call the original", result.stdout)

    def test_a_patch_that_swallows_system_exit_is_caught(self) -> None:
        """The opposite mask: green-looking, but every expected refusal becomes an error."""
        self.edit(
            BUDGET_TEST,
            "    raise SystemExit(1)",
            "    pass",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("SystemExit", result.stdout)

    def test_a_test_file_printing_the_reserved_prefix_is_caught(self) -> None:
        self.edit(
            LEDGER_TEST,
            "    recorded.append(message)",
            '    print("FA" "IL: fabricated")\n    recorded.append(message)',
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("reserved" if "reserved" in result.stdout else "prefix", result.stdout)

    def test_a_fifth_patch_needing_review_is_caught(self) -> None:
        """The pin is 4; a new file patching `guard.fail` must be looked at."""
        extra = self.tmp / "tools" / "test_zz_new_suite.py"
        extra.write_text(
            "from __future__ import annotations\n"
            "import importlib.util\n"
            "spec = importlib.util.spec_from_file_location('g', 'x')\n"
            "guard = importlib.util.module_from_spec(spec)\n"
            "def _record(message):\n"
            "    pass\n"
            "guard.fail = _record\n",
            encoding="utf-8",
        )
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("measured 5", result.stdout)

    def test_the_ledger_gate_failing_on_the_real_tree_is_caught(self) -> None:
        """If the gate it audits starts failing, the old phantoms were hiding something."""
        self.edit(
            LEDGER_GATE,
            "def fail(message: str) -> None:",
            "def fail(message: str) -> None:\n    pass\n\n\ndef _unused(message: str) -> None:",
        )
        self.edit(LEDGER_GATE, '"PASS: both ledgers refuse', '"NOTPASS: both ledgers refuse')
        result = self.run_gate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("ledger", result.stdout.lower())


if __name__ == "__main__":
    unittest.main()
