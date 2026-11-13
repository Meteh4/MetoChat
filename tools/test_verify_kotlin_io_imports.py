"""The kotlinx-io import checker must fail on the mistake it is for, and must not fail on java.io.

The mistake is real and was found by a build rather than by this script: `.buffered()` on a `RawSource` without
`import kotlinx.io.buffered` produces "candidate mismatch" errors against InputStream/Reader/Writer — a message that points at the
wrong thing entirely. So the checker is tested in both directions, including the false positive it originally produced on
JvmVoiceRecorder's legitimate `java.io.OutputStream.buffered()`.
"""

import importlib.util
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-kotlin-io-imports.py")
LOADER = importlib.util.spec_from_file_location("verify_kotlin_io_imports", MODULE)
assert LOADER is not None and LOADER.loader is not None
checker = importlib.util.module_from_spec(LOADER)
LOADER.loader.exec_module(checker)


def write(root: Path, name: str, source: str) -> None:
    path = root / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(source, encoding="utf-8")


class KotlinIoImportsTest(unittest.TestCase):
    def test_a_kotlinx_io_buffered_call_without_its_import_is_caught(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, "Bad.kt", """
                import kotlinx.io.RawSink
                fun go(sink: RawSink) { sink.buffered() }
            """)
            findings, scanned = checker.check(root)
            self.assertEqual(scanned, 1)
            self.assertEqual(len(findings), 1, findings)
            self.assertIn("kotlinx.io.buffered", findings[0])

    def test_the_same_call_with_its_import_passes(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, "Good.kt", """
                import kotlinx.io.RawSink
                import kotlinx.io.buffered
                fun go(sink: RawSink) { sink.buffered() }
            """)
            findings, _ = checker.check(root)
            self.assertEqual(findings, [])

    def test_a_java_io_call_is_not_a_finding(self):
        # The false positive this checker produced on its first run.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, "Jvm.kt", """
                import java.io.FileOutputStream
                fun go(stream: FileOutputStream) { stream.buffered() }
            """)
            findings, _ = checker.check(root)
            self.assertEqual(findings, [])

    def test_a_call_mentioned_in_a_comment_is_not_a_call(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, "Comment.kt", """
                import kotlinx.io.RawSink
                // sink.buffered() is how the reader wraps it
                fun go(sink: RawSink) = Unit
            """)
            findings, _ = checker.check(root)
            self.assertEqual(findings, [])

    def test_the_repository_passes(self):
        findings, scanned = checker.check(checker.ROOT)
        self.assertEqual(findings, [])
        self.assertGreater(scanned, 100)


if __name__ == "__main__":
    unittest.main()
