"""The P09-013 gate must be able to fail, and only on the defects it was written for.

Every case copies the real migration tree and the real document into a scratch root and breaks one thing. The
tree is copied rather than synthesised because the gate's whole argument is a count over it — a fixture with three
hand-written migrations would let the census line, the generated table and the class letters all "agree" about a
repository that does not exist. The anchor case runs against the repository itself, so a mutation that stops
matching real content cannot report a green it did not earn.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-rollback-limits-doc.py")
SPEC = importlib.util.spec_from_file_location("verify_rollback_limits_doc", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
DOC = guard.DOC
BEGIN = guard.BEGIN


STAGED: list[Path] = []


def stage() -> Path:
    """A scratch repository root: the real migrations, the real docs, nothing else."""
    root = Path(tempfile.mkdtemp(prefix="rollback-limits-"))
    STAGED.append(root)
    shutil.copytree(ROOT / "supabase" / "migrations", root / "supabase" / "migrations")
    (root / "docs").mkdir(parents=True, exist_ok=True)
    shutil.copytree(ROOT / "docs" / "qa", root / "docs" / "qa")
    return root


def doc_text(root: Path) -> str:
    return (root / DOC).read_text(encoding="utf-8")


def rewrite(root: Path, text: str) -> None:
    (root / DOC).write_text(text, encoding="utf-8")


def first_data_row(text: str) -> str:
    return text.split(BEGIN, 1)[1].splitlines()[3]


class Gate(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        # Eighteen cases copy a 2 MB migration tree each; the scratch roots are the test's to clean up.
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()


class Anchor(Gate):
    def test_real_repository_is_clean(self):
        self.assertEqual([], guard.findings(ROOT))

    def test_the_generated_block_is_the_thing_under_test(self):
        # Before mutating: prove the needle the cases edit is real table content, not prose that happens to
        # contain the same letters.
        row = first_data_row(doc_text(ROOT))
        self.assertTrue(row.startswith("| `"), row)
        self.assertIn("**", row)


class Census(Gate):
    def test_a_stretched_number_is_a_finding(self):
        root = stage()
        rewrite(root, doc_text(root).replace("orphans=102", "orphans=101"))
        self.assertTrue(any("orphans=101" in f and "the tree gives 102" in f
                            for f in guard.findings(root)), guard.findings(root))

    def test_a_missing_key_is_a_finding(self):
        root = stage()
        rewrite(root, re.sub(r" applydml=\d+", "", doc_text(root), count=1))
        self.assertTrue(any("omits `applydml`" in f for f in guard.findings(root)), guard.findings(root))

    def test_a_new_migration_makes_the_document_stale(self):
        root = stage()
        (root / "supabase" / "migrations" / "20270118999900_gate_fixture.sql").write_text(
            "create or replace function public.gate_fixture_fn() returns int language sql as $$ select 1 $$;\n",
            encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("the tree gives 94" in f for f in found), found)
        self.assertTrue(any("no longer matches the tree" in f for f in found), found)

    def test_no_census_line_at_all(self):
        root = stage()
        rewrite(root, re.sub(r"^\s*CENSUS:.*$", "", doc_text(root), count=1, flags=re.M))
        self.assertTrue(any("no `CENSUS:` line" in f for f in guard.findings(root)), guard.findings(root))


class Table(Gate):
    def test_one_edited_cell_is_a_finding(self):
        root = stage()
        text = doc_text(root)
        rewrite(root, text.replace(first_data_row(text), first_data_row(text).replace("3 (3)", "3 (2)"), 1))
        self.assertTrue(any("first difference at row 3" in f for f in guard.findings(root)), guard.findings(root))

    def test_dropped_rows_are_a_finding(self):
        root = stage()
        lines = doc_text(root).splitlines()
        i = lines.index(BEGIN)
        del lines[i + 3:i + 6]
        rewrite(root, "\n".join(lines) + "\n")
        self.assertTrue(any("no longer matches the tree" in f for f in guard.findings(root)), guard.findings(root))

    def test_missing_markers_are_a_finding(self):
        # A hand-typed table is a claim, not a view: without the markers the gate has nothing to compare.
        root = stage()
        rewrite(root, doc_text(root).replace(BEGIN, "<!-- the table -->", 1))
        self.assertTrue(any("hand-typed table" in f for f in guard.findings(root)), guard.findings(root))

    def test_emit_table_reproduces_the_document(self):
        # The generation path and the document must agree by construction, or the gate is checking a rendering
        # that nothing can produce.
        totals, rows = guard.derive(ROOT)
        rendered = "\n".join(guard.render_table(rows))
        self.assertIn(rendered, doc_text(ROOT))
        self.assertEqual(93, totals["files"])


class Prohibition(Gate):
    def test_a_softened_rule_is_a_finding(self):
        root = stage()
        rewrite(root, doc_text(root).replace(guard.PROHIBITION,
                                             "avoid dropping the migration ledger during a rollback"))
        self.assertTrue(any("acceptance sentence is gone or reworded" in f
                            for f in guard.findings(root)), guard.findings(root))

    def test_a_runbook_told_to_empty_the_ledger_is_a_finding(self):
        root = stage()
        victim = root / "docs" / "qa" / "retention-containment-runbook.md"
        victim.write_text(victim.read_text(encoding="utf-8") +
                          "\nIf the ledger disagrees, run:\n\n    truncate supabase_migrations.schema_migrations;\n",
                          encoding="utf-8")
        self.assertTrue(any("empties the migration ledger" in f for f in guard.findings(root)), guard.findings(root))

    def test_an_instruction_to_truncate_evidence_is_a_finding(self):
        root = stage()
        victim = root / "docs" / "qa" / "retention-containment-runbook.md"
        victim.write_text(victim.read_text(encoding="utf-8") +
                          "\n    truncate public.mls_device_key_history;\n", encoding="utf-8")
        self.assertTrue(any("empties the key-history ledger" in f for f in guard.findings(root)), guard.findings(root))

    def test_a_linked_db_reset_is_a_finding(self):
        root = stage()
        victim = root / "docs" / "qa" / "isolated-test-environment-runbook.md"
        victim.write_text(victim.read_text(encoding="utf-8") + "\n    supabase db reset --linked\n",
                          encoding="utf-8")
        self.assertTrue(any("resets the linked (production) project" in f
                            for f in guard.findings(root)), guard.findings(root))


class LiveAndScope(Gate):
    def test_losing_a_live_readback_line_is_a_finding(self):
        root = stage()
        rewrite(root, "\n".join(l for l in doc_text(root).splitlines()
                               if "svc_truncate_evidence" not in l) + "\n")
        self.assertTrue(any("live TRUNCATE answer is missing" in f
                            for f in guard.findings(root)), guard.findings(root))

    def test_the_sanctioned_ledger_edit_must_be_named(self):
        root = stage()
        rewrite(root, doc_text(root).replace(guard.LEDGER_EDIT_EXCEPTION, "an earlier rollback migration"))
        self.assertTrue(any("sanctioned exception has to be written down" in f
                            for f in guard.findings(root)), guard.findings(root))

    def test_history_deletes_hidden_in_bodies_must_be_called_out(self):
        root = stage()
        rewrite(root, doc_text(root).replace("sits inside a function body or a dynamic `execute '…'` string",
                                             "is not visible to the operator"))
        self.assertTrue(any("dynamic `execute`" in f for f in guard.findings(root)), guard.findings(root))

    def test_only_one_migration_may_edit_the_ledger(self):
        root = stage()
        (root / "supabase" / "migrations" / "20270118999950_ledger_scrub.sql").write_text(
            "delete from supabase_migrations.schema_migrations where version < '20260101000000';\n",
            encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("ledger-editing migrations" in f for f in found), found)


if __name__ == "__main__":
    unittest.main()
