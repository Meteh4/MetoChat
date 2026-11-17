"""Mutation cases for the push-cleanup retry guard (P02-032).

The box's promise is that an owed cleanup is not lost and cannot reach another account. Nothing here adds a queue,
so each case breaks one of the shipped mechanisms that already carries that promise and requires the guard to
notice: the persisted target, the signed-out bail, the derived unregister, the server-side scoping of the delete,
and the fact that logout treats both cleanups as non-blocking.

Two cases protect the neighbouring box rather than this one: making sign-out *capture* the push-cleanup result is
reported as a P02-029 hazard, because a captured value is how a local clear starts depending on a network call.
"""

from __future__ import annotations

import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-push-cleanup-retry.py")
SPEC = importlib.util.spec_from_file_location("verify_push_cleanup_retry", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
FILES = (Path(guard.TARGETS), Path(guard.REPOSITORY), Path(guard.USE_CASE), Path(guard.MIGRATION))


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "repo"
        for rel in FILES:
            dst = self.root / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / rel, dst)

    def errors(self) -> list[str]:
        return guard.check(self.root)[0]

    def assert_fires(self, keyword: str) -> None:
        errors = self.errors()
        self.assertTrue(any(keyword in e for e in errors), f"expected {keyword!r}, got: {errors}")

    def edit(self, rel: Path, old: str, new: str) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text, f"mutation anchor {old[:60]!r} is no longer in {rel.name}")
        path.write_text(text.replace(old, new, 1), encoding="utf-8")


class TestShippedTree(Fixture):
    def test_the_mechanism_as_it_stands_passes(self) -> None:
        self.assertEqual([], self.errors())

    def test_the_note_reports_all_four_rules(self) -> None:
        _, notes = guard.check(self.root)
        self.assertIn("7/7", notes[0])
        self.assertIn("signed-out bail", notes[0])
        self.assertIn("scoped delete", notes[0])


class TestDurableRecord(Fixture):
    def test_a_target_that_never_reaches_disk(self) -> None:
        self.edit(guard.Path(guard.TARGETS), "putString(KEY_TARGET, installationId)", "putString(KEY_TARGET, null)")
        self.assert_fires("lost the write that survives process death")

    def test_a_target_nobody_reads_back(self) -> None:
        self.edit(
            guard.Path(guard.TARGETS),
            "        loadStored(context)\n        return target.asStateFlow()",
            "        return target.asStateFlow()",
        )
        self.assert_fires("a restart forgets the owed cleanup")

    def test_a_file_that_stopped_being_the_record_at_all(self) -> None:
        # Vacuity check: if the needles match nothing, that must be an error and not a silent pass.
        (self.root / guard.TARGETS).write_text("public object AndroidPushTargets {}\n", encoding="utf-8")
        self.assert_fires("the needles stopped describing the tree")


class TestDerivedRetry(Fixture):
    def test_a_retry_that_runs_while_signed_out(self) -> None:
        self.edit(
            guard.Path(guard.REPOSITORY),
            "        if (owner.userId.value == null) return AppResult.Success(Unit)\n",
            "",
        )
        self.assert_fires("without an account to authorize it")

    def test_the_unregister_fallback_being_deleted(self) -> None:
        self.edit(
            guard.Path(guard.REPOSITORY),
            "            target != null -> call { remote.unregisterDevice(target) }",
            "            else -> AppResult.Success(Unit)",
        )
        self.assert_fires("no longer derives from")

    def test_no_sync_method_left(self) -> None:
        self.edit(guard.Path(guard.REPOSITORY), "suspend fun sync(", "suspend fun syncRemovedLater(")
        self.assert_fires("the derived retry that replaces the queue no longer exists")


class TestServerScoping(Fixture):
    def test_a_delete_that_stops_being_scoped_to_the_caller(self) -> None:
        self.edit(guard.Path(guard.MIGRATION), "      and user_id = me;\n", ";\n")
        self.assert_fires("the delete cannot reach another account")

    def test_a_definer_that_becomes_invoker(self) -> None:
        text = (self.root / guard.MIGRATION).read_text(encoding="utf-8")
        start = text.index("create function public.unregister_device_token")
        head, tail = text[:start], text[start:].replace("security definer", "security invoker", 1)
        (self.root / guard.MIGRATION).write_text(head + tail, encoding="utf-8")
        self.assert_fires("so the scoping cannot be bypassed")

    def test_the_body_not_beating_the_dollar_quoting(self) -> None:
        """A regression for the slicing bug found while writing this guard: `$$` first matches the OPENING."""
        text = (self.root / guard.MIGRATION).read_text(encoding="utf-8")
        start = text.index("create function public.unregister_device_token")
        end = text.index("as $$", start)
        (self.root / guard.MIGRATION).write_text(text[:end] + "as $$\nend;\n$$;\n", encoding="utf-8")
        self.assert_fires("the scoped delete lost")


class TestLogoutDelegation(Fixture):
    def test_a_sign_out_that_stops_running_the_cleanups(self) -> None:
        self.edit(guard.Path(guard.USE_CASE), "        presenceRepository?.disconnect()\n", "")
        self.assert_fires("a failure there is not something to retry")

    def test_capturing_the_cleanup_result_is_reported_as_a_p02_029_hazard(self) -> None:
        self.edit(
            guard.Path(guard.USE_CASE),
            "        pushRegistration.removeCurrentTarget()",
            "        val cleanup = pushRegistration.removeCurrentTarget()",
        )
        self.assert_fires("P02-029 is broken")

    def test_moving_the_use_case_out_of_the_tree_is_itself_a_failure(self) -> None:
        (self.root / guard.USE_CASE).unlink()
        self.assert_fires("has no caller")


if __name__ == "__main__":
    unittest.main()
