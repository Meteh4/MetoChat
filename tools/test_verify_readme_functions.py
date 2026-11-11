"""P06-042 gate: the Storage README may only name functions that exist in the migration set."""
import subprocess
import sys
import unittest
from pathlib import Path

TOOL = Path(__file__).resolve().parent / "verify-readme-functions.py"


class ReadmeFunctionGate(unittest.TestCase):
    def test_every_documented_function_is_defined(self):
        result = subprocess.run([sys.executable, str(TOOL)], capture_output=True, text=True)
        self.assertEqual(
            result.returncode, 0,
            f"README names functions the migrations do not define:\n{result.stdout}{result.stderr}",
        )
        self.assertIn("cross-check: OK", result.stdout)


if __name__ == "__main__":
    unittest.main()
