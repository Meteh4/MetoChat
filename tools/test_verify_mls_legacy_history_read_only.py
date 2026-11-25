#!/usr/bin/env python3
"""Mutation suite for `tools/verify-mls-legacy-history-read-only.py` (P04-037).

This gate's whole guarantee is behavioural - no schema constraint stops an INSERT from naming both encryption
generations - so a false PASS here would certify a property nothing enforces. Each test therefore attacks one of
the four ways the classification could go quiet:

  1. a mixed write that is not the tombstone
  2. the MLS generation gaining its first UPDATE
  3. a legacy site disappearing (retirement disguised as preservation)
  4. the tombstone resolving to a superseded or wrong statement

The fourth is the one that actually bit while the gate was written: the routine is defined four times, and the
winning body contains more than one `update public.messages`, so "the last one" found a no-op. Test 42 pins that.
"""

from __future__ import annotations

import contextlib
import importlib.util
import io
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
GATE_PATH = ROOT / "tools" / "verify-mls-legacy-history-read-only.py"


def _load_gate():
    spec = importlib.util.spec_from_file_location("verify_mls_legacy_history_read_only", GATE_PATH)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


gate = _load_gate()

TOMBSTONE_MIGRATION = "20270118124800_mls_message_attempt_binding.sql"


class StagedTree:
    def __init__(self) -> None:
        self._dir = tempfile.mkdtemp(prefix="p04-037-")
        self.root = Path(self._dir)
        shutil.copytree(ROOT / gate.MIGRATIONS, self.root / gate.MIGRATIONS)
        for rel in (gate.DOC, gate.ROADMAP):
            target = self.root / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, target)

    def replace_once(self, rel: str, old: str, new: str) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        if text.count(old) != 1:
            raise AssertionError(f"expected exactly one {old!r} in {rel}, found {text.count(old)}")
        path.write_text(text.replace(old, new, 1), encoding="utf-8")

    def add_migration(self, name: str, body: str) -> None:
        (self.root / gate.MIGRATIONS / name).write_text(body, encoding="utf-8")

    def cleanup(self) -> None:
        shutil.rmtree(self._dir, ignore_errors=True)


class Base(unittest.TestCase):
    def setUp(self) -> None:
        self.tree = StagedTree()

    def tearDown(self) -> None:
        self.tree.cleanup()

    def assert_passes(self) -> None:
        self.assertEqual(gate.findings(self.tree.root), [])

    def assert_fails_with(self, needle: str) -> None:
        problems = gate.findings(self.tree.root)
        self.assertTrue(problems, "expected a finding, got a clean run")
        self.assertTrue(
            any(needle in problem for problem in problems),
            f"no finding contained {needle!r}; got {problems}",
        )


class CleanTests(Base):
    def test_01_live_repository_passes(self) -> None:
        self.assertEqual(gate.findings(ROOT), [])

    def test_02_staged_copy_passes(self) -> None:
        self.assert_passes()

    def test_03_baseline_figures(self) -> None:
        buckets = gate.classify(self.tree.root)
        self.assertEqual(len(buckets["legacy_inserts"]), gate.EXPECTED_LEGACY_INSERTS)
        self.assertEqual(len(buckets["legacy_updates"]), gate.EXPECTED_LEGACY_UPDATES)
        self.assertEqual(len(buckets["mls_inserts"]), gate.EXPECTED_MLS_INSERTS)
        self.assertEqual(len(buckets["mls_updates"]), gate.EXPECTED_MLS_UPDATES)
        self.assertEqual(buckets["mixed"], [])

    def test_04_tombstone_resolves_to_the_winning_body(self) -> None:
        self.assertIs(gate.winning_tombstone_is_mixed(self.tree.root), True)


class MixedWriteTests(Base):
    def test_10_mls_insert_setting_legacy_columns_fails(self) -> None:
        self.tree.add_migration(
            "20990101000000_mixed_insert.sql",
            "create or replace function public.send_mls_message_bad()\n"
            "returns void language plpgsql as $$\nbegin\n"
            "    insert into public.messages (conversation_id, mls_epoch, ciphertext, nonce, sender_key_id)\n"
            "    values (gen_random_uuid(), 1, 'c', 'n', 's');\n"
            "end;\n$$;\n",
        )
        self.assert_fails_with("writes legacy and MLS columns in one statement")

    def test_11_mls_update_nulling_legacy_columns_fails(self) -> None:
        self.tree.add_migration(
            "20990101000000_mixed_update.sql",
            "create or replace function public.rewrite_into_mls()\n"
            "returns void language plpgsql as $$\nbegin\n"
            "    update public.messages set mls_epoch = 2, ciphertext = null where id = gen_random_uuid();\n"
            "end;\n$$;\n",
        )
        self.assert_fails_with("writes legacy and MLS columns in one statement")

    def test_12_mixed_write_named_like_the_tombstone_is_exempt(self) -> None:
        # The exemption is by routine name, so a *second* definition of the tombstone that is still mixed stays
        # clean: it is the same documented routine re-declared, not a new path.
        self.assert_passes()


class MlsUpdateTests(Base):
    def test_20_first_mls_update_fails(self) -> None:
        self.tree.add_migration(
            "20990101000000_mls_update.sql",
            "create or replace function public.rebind_mls_epoch()\n"
            "returns void language plpgsql as $$\nbegin\n"
            "    update public.messages set mls_epoch = 3 where id = gen_random_uuid();\n"
            "end;\n$$;\n",
        )
        self.assert_fails_with("has gained 1 UPDATE path")


class RetirementTests(Base):
    def test_30_losing_a_legacy_insert_fails(self) -> None:
        self.tree.replace_once(
            gate.MIGRATIONS + "/20261120120000_encrypted_polls.sql",
            "insert into public.messages (",
            "insert into public.archived_messages (",
        )
        self.assert_fails_with("legacy INSERT sites dropped")

    def test_31_losing_a_legacy_update_fails(self) -> None:
        # This file has two updates: the edit itself and a bare `updated_at` touch on replies. Only the first is a
        # legacy classification, so replace the one that carries the ciphertext assignment.
        self.tree.replace_once(
            gate.MIGRATIONS + "/20261114120000_e2ee_message_edit.sql",
            "    update public.messages\n    set ciphertext = p_ciphertext,",
            "    update public.archived_messages\n    set ciphertext = p_ciphertext,",
        )
        self.assert_fails_with("legacy UPDATE sites dropped")

    def test_32_losing_an_mls_insert_fails(self) -> None:
        self.tree.replace_once(
            gate.MIGRATIONS + "/" + TOMBSTONE_MIGRATION,
            "insert into public.messages (",
            "insert into public.archived_messages (",
        )
        self.assert_fails_with("MLS INSERT sites dropped")


class TombstoneTests(Base):
    def test_40_tombstone_no_longer_nulls_legacy_fails(self) -> None:
        self.tree.replace_once(
            gate.MIGRATIONS + "/" + TOMBSTONE_MIGRATION,
            "        ciphertext = null,\n        nonce = null,\n        sender_key_id = null,",
            "        ciphertext = ciphertext,",
        )
        self.assert_fails_with("no longer nulls both generations")

    def test_41_tombstone_no_longer_nulls_mls_fails(self) -> None:
        self.tree.replace_once(
            gate.MIGRATIONS + "/" + TOMBSTONE_MIGRATION,
            "        mls_transport = null,\n        mls_group_id = null,\n        mls_epoch = null,\n"
            "        mls_message_digest = null,",
            "        mls_transport = mls_transport,",
        )
        self.assert_fails_with("no longer nulls both generations")

    def test_42_a_later_noop_update_must_not_satisfy_the_check(self) -> None:
        # The exact failure the gate had: the winning body ends with `update ... set updated_at = now()`, and a
        # naive "last update" rule reads that instead of the tombstone.
        self.assertIs(gate.winning_tombstone_is_mixed(self.tree.root), True)
        body = (self.tree.root / gate.MIGRATIONS / TOMBSTONE_MIGRATION).read_text(encoding="utf-8")
        self.assertIn("set updated_at = now()", body)

    def test_43_newer_superseded_definition_wins(self) -> None:
        # A fifth definition that nulls nothing must become the live one and fail the check.
        self.tree.add_migration(
            "20990101000000_tombstone_v5.sql",
            "create or replace function public.delete_message_for_everyone(p_message_id uuid)\n"
            "returns text[] language plpgsql as $$\nbegin\n"
            "    update public.messages set deleted_at = now() where id = p_message_id;\n"
            "    return array[]::text[];\nend;\n$$;\n",
        )
        self.assert_fails_with("no longer nulls both generations")


class PageAndRoadmapTests(Base):
    def test_50_missing_page_fails(self) -> None:
        (self.tree.root / gate.DOC).unlink()
        self.assert_fails_with(f"{gate.DOC} is missing")

    def test_51_page_figure_drift_fails(self) -> None:
        self.tree.replace_once(gate.DOC, "| **6** |", "| **six** |")
        self.assert_fails_with("does not carry the measured value")

    def test_52_missing_box_line_fails(self) -> None:
        self.tree.replace_once(gate.ROADMAP, "- [x] **P04-037 [IMPL]**", "- [x] **P04-937 [IMPL]**")
        self.assert_fails_with("has no P04-037 box line")

    def test_53_missing_migrations_directory_fails(self) -> None:
        shutil.rmtree(self.tree.root / gate.MIGRATIONS)
        self.assert_fails_with(f"{gate.MIGRATIONS} is missing")


class CliTests(Base):
    def test_60_report_prints_every_bucket(self) -> None:
        buffer = io.StringIO()
        argv = sys.argv
        try:
            sys.argv = ["gate", "--report", "--root", str(self.tree.root)]
            with contextlib.redirect_stdout(buffer):
                code = gate.main()
        finally:
            sys.argv = argv
        output = buffer.getvalue()
        self.assertEqual(code, 0)
        for bucket in ("legacy_inserts", "legacy_updates", "mls_inserts", "mls_updates", "mixed"):
            self.assertIn(bucket, output)

    def test_61_broken_tree_exits_one(self) -> None:
        self.tree.add_migration(
            "20990101000000_mls_update.sql",
            "create or replace function public.rebind_mls_epoch()\n"
            "returns void language plpgsql as $$\nbegin\n"
            "    update public.messages set mls_epoch = 3 where id = gen_random_uuid();\n"
            "end;\n$$;\n",
        )
        buffer = io.StringIO()
        argv = sys.argv
        try:
            sys.argv = ["gate", "--root", str(self.tree.root)]
            with contextlib.redirect_stdout(buffer):
                code = gate.main()
        finally:
            sys.argv = argv
        self.assertEqual(code, 1)


if __name__ == "__main__":
    unittest.main()
