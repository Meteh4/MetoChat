"""Regression tests for the P03-034 static MLS logging guard."""

import importlib.util
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-mls-failure-logging.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_failure_logging", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
lint = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(lint)


class MlsFailureLoggingGuardTest(unittest.TestCase):
    def test_repository_logging_and_feature_posture_pass(self):
        root = MODULE_PATH.parents[1]
        lint.check_kotlin(root)
        lint.check_feature_posture(root)

    def test_raw_throwable_log_is_detected(self):
        for expression in ("log.e(error) { \"failure\" }", "log.w(cause) { \"failure\" }"):
            with self.subTest(expression=expression):
                self.assertIsNotNone(lint.RAW_THROWABLE_LOG.search(expression))

    def test_sensitive_interpolation_is_detected(self):
        self.assertIsNotNone(lint.SENSITIVE_LOG_VALUE.search('"plaintext=${value}"'))


if __name__ == "__main__":
    unittest.main()
