"""Mutation cases for the derived-cursor guard (P03-051).

Each case edits a copy of the real tree and re-runs the guard, so every rule is proven to fire on the code
shape it describes. The one that matters most is `test_c2_stored_position_column_is_a_finding`: the whole
decision this box rests on is "no durable cursor, because a stored position can outrun the rows", so a rule
that failed to notice exactly that column would be decoration. The empty-scan case is the other half: a
guard whose scan directory vanished must report, not green.
"""

from __future__ import annotations

import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-cursor-derived-not-stored.py")
SPEC = importlib.util.spec_from_file_location("verify_cursor_derived_not_stored", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
verifier = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(verifier)

ROOT = Path(__file__).resolve().parents[1]
PAGER = verifier.PAGER
COORD = verifier.COORDINATOR
ENTITY = "core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/entity/ConversationEntity.kt"
FETCH = "val page = fetch(cursor, config.pageSize)"
APPLY = "transactions.write { applyPageAfter(cursor, page) }"
APPLY_LINE = "val removed = transactions.write { applyPageAfter(cursor, page) }"


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        shutil.copytree(ROOT / "core/data/src/commonMain", self.root / "core/data/src/commonMain")
        shutil.copytree(ROOT / "core/database/src/commonMain", self.root / "core/database/src/commonMain")

    def mutate(self, rel: str, old: str, new: str, count: int = 1) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        self.assertEqual(count, text.count(old), f"mutation target appeared {text.count(old)}x in {rel}")
        path.write_text(text.replace(old, new, count), encoding="utf-8")

    def errors(self) -> list[str]:
        return verifier.check(self.root)[0]

    def fired(self, prefix: str) -> list[str]:
        return [e for e in self.errors() if e.startswith(prefix)]

    # ---- the tree as shipped -------------------------------------------------------------

    def test_shipped_tree_passes(self):
        self.assertEqual([], self.errors(), "\n".join(self.errors()))

    def test_scanned_set_is_reported_not_assumed(self):
        _, notes = verifier.check(self.root)
        joined = "\n".join(notes)
        self.assertIn("storage-layer files scanned for a stored position: none exists", joined)
        self.assertIn("applied inside transactions.write", joined)

    # ---- C1: the position stays derived, and the commit stays paired with the fetch --------

    def test_c1_position_stops_being_derived(self):
        self.mutate(PAGER, "            val cursor = rows.take(shown).lastOrNull()?.let(keyOf)",
                    "            val cursor = pendingPosition")
        fired = self.fired("C1")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("derives its read position", fired[0])

    def test_c1_commit_separates_from_fetch(self):
        self.mutate(PAGER, f"                    {FETCH}\n                    {APPLY_LINE}",
                    f"                    {FETCH}\n                    notifyUi(page)\n                    {APPLY_LINE}")
        fired = self.fired("C1")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("not on the next one", fired[0])

    def test_c1_apply_before_fetch_is_a_finding(self):
        self.mutate(PAGER, f"                    {FETCH}\n                    {APPLY_LINE}",
                    f"                    {APPLY_LINE}\n                    {FETCH}")
        fired = self.fired("C1")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("the order derive", fired[0])

    def test_c1_sequence_crossing_into_a_nested_function_is_a_finding(self):
        inject = "                    fun commitIt() { }" + chr(10)
        self.mutate(PAGER, "                    " + APPLY_LINE, inject + "                    " + APPLY_LINE)
        fired = self.fired("C1")
        # Both invariants break at once here — the injected declaration adds a line *and* opens a nested
        # function — so the assertion is about the boundary finding being present, not about being alone.
        self.assertTrue(any("function boundary" in e for e in fired), fired)
        self.assertTrue(any("not on the next one" in e for e in fired), fired)

    def test_c1_pager_gains_its_own_durable_store(self):
        self.mutate(PAGER, "internal class KeysetPager", "private val prefs: DataStore<Preferences>,\n)\n\ninternal class KeysetPager")
        fired = self.fired("C1")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("names a durable store", fired[0])

    # ---- C2: the schema stays position-free -----------------------------------------------

    def test_c2_stored_position_column_is_a_finding(self):
        self.mutate(ENTITY, "    @ColumnInfo(name = \"id\")",
                    "    @ColumnInfo(name = \"sync_cursor\") val syncCursor: String = \"\",\n"
                    "    @ColumnInfo(name = \"id\")")
        fired = self.fired("C2")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("stores a sync position", fired[0])
        self.assertIn("ConversationEntity.kt", fired[0])

    def test_c2_refuses_to_pass_on_an_empty_scan(self):
        shutil.rmtree(self.root / verifier.DATABASE_SRC)
        fired = self.fired("C2")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("passing on an empty set", fired[0])

    # ---- C3 / C4: the commit stream -------------------------------------------------------

    def test_c3_stall_refusal_removed(self):
        self.mutate(COORD, "if (event.commitSeq <= lastSequence) {", "if (event.commitSeq > lastSequence) {")
        fired = self.fired("C3")
        self.assertTrue(any("strict sequence advance" in error for error in fired), fired)

    def test_c3_start_position_stops_being_the_vault_epoch(self):
        self.mutate(
            COORD,
            "var localEpoch: Long? = try {\n            when (val epoch = native.currentGroupEpoch(accountId, deviceId, epochGroupId))",
            "var localEpoch: Long? = try {\n            when (val epoch = native.storedResumePoint(accountId, deviceId, epochGroupId))",
        )
        fired = self.fired("C3")
        self.assertTrue(any("native-state epoch" in error for error in fired), fired)

    def test_c3_rejected_candidate_must_not_be_reported_as_caught_up(self):
        self.mutate(COORD, "return !hasUnresolvedRejectedCandidate", "return true")
        fired = self.fired("C3")
        self.assertTrue(any("fail-closed empty page" in error for error in fired), fired)

    def test_c3_non_advancing_sequence_must_refuse(self):
        self.mutate(
            COORD,
            '"[MLS-DIAG] group commit sequence did not advance " +\n'
            '                            "code=${MlsFailureCode.GroupCommitCatchUpStalled.value}"\n'
            '                    }\n                    return false',
            '"[MLS-DIAG] group commit sequence did not advance " +\n'
            '                            "code=${MlsFailureCode.GroupCommitCatchUpStalled.value}"\n'
            '                    }\n                    return true',
        )
        fired = self.fired("C3")
        self.assertTrue(any("no longer refuses a stalled page" in error for error in fired), fired)

    def test_c4_coordinator_persists_its_own_position(self):
        self.mutate(COORD, "    private suspend fun synchronizeAcceptedEventsLocked(",
                    "    private suspend fun rememberCursor() { prefs.edit { it[KEY] = cursor } }\n\n"
                    "    private suspend fun synchronizeAcceptedEventsLocked(")
        fired = self.fired("C4")
        self.assertEqual(1, len(fired), fired)
        self.assertIn("two answers", fired[0])


if __name__ == "__main__":
    unittest.main()
