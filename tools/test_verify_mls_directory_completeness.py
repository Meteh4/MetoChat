"""The P03-021a directory-completeness guard must be able to fail, and on exactly what it claims.

Every case doctores a real file from the repository rather than inventing a fixture, so a drift that passes
here would mean the guard stopped reading the thing it is supposed to read — which is how the first draft of
this checker silently audited the interface stub instead of the implementation.
"""

import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-mls-directory-completeness.py")
SPEC = importlib.util.spec_from_file_location("verify_mls_directory_completeness", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
SQL_FILE = ROOT / "supabase" / "migrations" / "20270118124700_mls_conversation_device_checkpoint.sql"

READER_LOOP = """                    val entries = ArrayList<MlsConversationDeviceEntry>(rows.size)
                    for (index in rows.indices) {
                        val entry = toConversationDeviceEntry(rows[index])
                        if (entry == null) {
                            return@let AppResult.Failure(
                                "MLS conversation device directory row $index unrecognized code=" +
                                    MlsFailureCode.DirectoryRowUnrecognized.value,
                            )
                        }
                        entries += entry
                    }
                    AppResult.Success(entries)"""


def stage(replacements: dict[Path, tuple[str, ...]] | None = None) -> Path:
    """Copy the audited files into a scratch root, applying each exact substitution.

    A replacement is ``(old, new)`` or ``(old, new, expected_count)``; the count is asserted so a case that
    quietly stops matching the repository cannot report a green it did not earn.
    """
    root = Path(tempfile.mkdtemp(prefix="p03-021a-"))
    sources = [ROOT / guard.SOURCE, ROOT / guard.COORDINATOR, SQL_FILE]
    for source in sources:
        target = root / source.relative_to(ROOT)
        target.parent.mkdir(parents=True, exist_ok=True)
        text = source.read_text(encoding="utf-8")
        for path, spec in (replacements or {}).items():
            if path == source:
                old, new = spec[0], spec[1]
                expected = spec[2] if len(spec) > 2 else 1
                assert text.count(old) == expected, (
                    f"sample matched {text.count(old)}x, expected {expected}x, in {source.name}: {old[:60]!r}"
                )
                text = text.replace(old, new)
        target.write_text(text, encoding="utf-8")
    return root


class MlsDirectoryCompletenessGuardTest(unittest.TestCase):
    def tearDown(self) -> None:
        if getattr(self, "root", None) is not None:
            shutil.rmtree(self.root, ignore_errors=True)

    # --- the repository as it stands ------------------------------------------

    def test_repository_passes_every_rule(self):
        guard.check_reader(ROOT)
        guard.check_sql(ROOT)
        guard.check_callers(ROOT)

    # --- D1: the reader may refuse, but it may not filter ----------------------

    def test_tolerant_reader_is_detected(self):
        self.root = stage({ROOT / guard.SOURCE: (READER_LOOP, "                .mapNotNull(::toConversationDeviceEntry)")})
        with self.assertRaises(SystemExit):
            guard.check_reader(self.root)

    def test_a_refusal_that_names_no_code_is_detected(self):
        old = '''return@let AppResult.Failure(
                                "MLS conversation device directory row $index unrecognized code=" +
                                    MlsFailureCode.DirectoryRowUnrecognized.value,
                            )'''
        new = 'return@let AppResult.Failure("MLS conversation device directory row $index unrecognized")'
        self.root = stage({ROOT / guard.SOURCE: (old, new)})
        with self.assertRaises(SystemExit):
            guard.check_reader(self.root)

    def test_a_reader_that_stops_calling_the_rpc_is_detected(self):
        old = '"get_mls_conversation_devices",'
        new = '"get_mls_conversation_devices_page_1",'
        self.root = stage({ROOT / guard.SOURCE: (old, new)})
        with self.assertRaises(SystemExit):
            guard.check_reader(self.root)

    def test_a_stub_that_returns_an_empty_directory_is_detected(self):
        # The interface default refuses on purpose. Making it look "complete but empty" is the exact shape
        # that would let an unimplemented source commit a group to nobody, so the guard must not skip it.
        old = '''    suspend fun loadConversationDevices(conversationId: String): AppResult<List<MlsConversationDeviceEntry>, String> =\n        AppResult.Failure("MLS conversation directory unavailable")'''
        new = '''    suspend fun loadConversationDevices(conversationId: String): AppResult<List<MlsConversationDeviceEntry>, String> =\n        AppResult.Success(emptyList())'''
        self.root = stage({ROOT / guard.SOURCE: (old, new)})
        with self.assertRaises(SystemExit):
            guard.check_reader(self.root)

    def test_a_missing_implementation_is_not_read_as_a_clean_interface(self):
        # Vacuity test for the guard itself: if the override disappears, "nothing to audit" must be a failure.
        text = (ROOT / guard.SOURCE).read_text(encoding="utf-8")
        start = text.index("    override suspend fun loadConversationDevices(")
        end = text.index("    override suspend fun ", start + 10)
        self.root = stage()
        target = self.root / guard.SOURCE
        target.write_text(text[:start] + text[end:], encoding="utf-8")
        with self.assertRaises(SystemExit):
            guard.check_reader(self.root)

    # --- D3: one unbounded, ordered statement ----------------------------------

    def test_truncating_rpc_is_detected(self):
        old = "     order by d.user_id, d.device_id, d.key_version desc;"
        new = "     order by d.user_id, d.device_id, d.key_version desc\n     limit 500;"
        self.root = stage({SQL_FILE: (old, new)})
        with self.assertRaises(SystemExit):
            guard.check_sql(self.root)

    def test_unordered_rpc_is_detected(self):
        old = "     order by d.user_id, d.device_id, d.key_version desc;"
        new = "     /* ordered by arrival */;"
        self.root = stage({SQL_FILE: (old, new)})
        with self.assertRaises(SystemExit):
            guard.check_sql(self.root)

    def test_an_rpc_defined_nowhere_is_detected(self):
        self.root = stage()
        shutil.rmtree(self.root / "supabase")
        with self.assertRaises(SystemExit):
            guard.check_sql(self.root)

    # --- D4: the refusal has to survive the caller -----------------------------

    def test_caller_that_drops_the_failure_branch_is_detected(self):
        old = """            is AppResult.Failure -> return@withLifecycleLock false"""
        new = """            else -> Unit"""
        self.root = stage({ROOT / guard.COORDINATOR: (old, new)})
        with self.assertRaises(SystemExit):
            guard.check_callers(self.root)

    def test_caller_that_logs_without_refusing_is_detected(self):
        old = """                log.w { "[MLS-DIAG] committed leaf directory unavailable code=${MlsFailureCode.RemoteRefused.value}" }\n                return null"""
        new = """                log.w { "[MLS-DIAG] committed leaf directory unavailable code=${MlsFailureCode.RemoteRefused.value}" }"""
        self.root = stage({ROOT / guard.COORDINATOR: (old, new)})
        with self.assertRaises(SystemExit):
            guard.check_callers(self.root)

    def test_a_file_that_stops_reading_the_directory_is_detected(self):
        # Both commit-path call sites, so no caller is left holding a guaranteed read.
        self.root = stage(
            {ROOT / guard.COORDINATOR: (".loadConversationDevices(", ".loadSomethingElse(", 2)}
        )
        with self.assertRaises(SystemExit):
            guard.check_callers(self.root)


if __name__ == "__main__":
    unittest.main()
