"""The P09-024 gate must be able to fail, and only on the defects it was written for.

The README is edited, not the migrations, in most cases — because that is the direction the drift actually happens:
a schema change lands, the numbers stop being true, and the prose keeps asserting them. The one case that goes the
other way (R1) adds a migration and expects the document to become stale, since a table generated from the tree is
only worth having if the tree can embarrass the document.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-operator-boundary-doc.py")
SPEC = importlib.util.spec_from_file_location("verify_operator_boundary_doc", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="operator-boundary-"))
    shutil.copytree(ROOT / "supabase" / "migrations", root / "supabase" / "migrations")
    (root / "supabase" / "README.md").write_text((ROOT / "supabase" / "README.md").read_text(encoding="utf-8"),
                                                  encoding="utf-8")
    STAGED.append(root)
    return root


def mutate(root: Path, replace: tuple[str, str]) -> Path:
    path = root / guard.DOC
    text = path.read_text(encoding="utf-8")
    old, new = replace
    assert old in text, f"the case's needle is not in the README any more: {old[:60]!r}"
    path.write_text(text.replace(old, new, 1), encoding="utf-8")
    return root


class Gate(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()


class Anchor(Gate):
    def test_real_repository_is_clean(self):
        self.assertEqual([], guard.findings(ROOT))

    def test_the_section_exists_as_one_section(self):
        text = (ROOT / guard.DOC).read_text(encoding="utf-8")
        section = guard.section_text(text)
        self.assertTrue(section.startswith("\n") or section == "", "the heading must be followed by content")
        self.assertIn("Residual metadata", section)
        self.assertNotIn("\n## 5. ", section, "the section must end before the next top-level heading")

    def test_declared_and_live_agree_where_the_document_says_they_do(self):
        d = guard.declared(ROOT)
        # Files declare 49 RLS enables; the live read-back is 48 — the section states both.
        self.assertEqual(d["rls_tables"], 49)
        self.assertEqual(d["force_rls"], guard.LIVE_KEYS["rls_forced"])
        self.assertEqual(len(d["no_truncate"]), guard.LIVE_KEYS["svc_truncate_refused"])
        # …and the policy count is the row that does *not* agree, which the section states instead of hiding.
        self.assertNotEqual(d["policy_create"] - d["policy_drop"], guard.LIVE_KEYS["policies_live"])


class GeneratedTable(Gate):
    def test_markers_removed(self):
        root = mutate(stage(), (guard.BEGIN, "<!-- table -->"))
        self.assertTrue(any("generated declared/live table markers" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_one_cell_edited(self):
        root = stage()
        path = root / guard.DOC
        text = path.read_text(encoding="utf-8")
        lines = text.splitlines()
        i = lines.index(guard.BEGIN)
        lines[i + 3] = lines[i + 3].replace("| 49 | 48 of 48 |", "| 47 | 48 of 48 |")
        self.assertNotEqual(lines[i + 3], text.splitlines()[i + 3])
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        self.assertTrue(any("first difference at row 3" in f for f in guard.findings(root)), guard.findings(root))

    def test_a_new_rls_migration_makes_the_document_stale(self):
        root = stage()
        (root / "supabase" / "migrations" / "20270118999990_gate_fixture_table.sql").write_text(
            "create table public.gate_fixture (id int primary key);\n"
            "alter table public.gate_fixture enable row level security;\n", encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("no longer matches the tree" in f for f in found), found)
        rendered = "\n".join(guard.render_table(guard.declared(root)))
        self.assertIn("| 50 | 48 of 48 |", rendered, "the derived row must show the new count, not the old one")


class LiveNumbers(Gate):
    def test_a_wrong_number_is_a_finding(self):
        root = mutate(stage(), ("rls_on = 48 |", "rls_on = 47 |"))
        self.assertTrue(any("rls_on = 47, but this turn's read recorded 48" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_a_missing_number_is_a_finding(self):
        root = mutate(stage(), ("tables_without_policies = 19", "tables with no policy"))
        self.assertTrue(any("`tables_without_policies = 19` is not stated" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_recheck_query_must_stay_read_only(self):
        # The needle has to be inside the section's own block — "order by c.relname;" also appears in other
        # queries in this README, and a mutation that edits one of those proves nothing about the re-check route.
        root = mutate(stage(), ("where rolname in ('anon', 'authenticated', 'service_role');",
                                "where rolname in ('anon', 'authenticated', 'service_role');\n"
                                "update public.messages set body = null;"))
        self.assertTrue(any("re-check query is not read-only" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_losing_the_recheck_query_is_a_finding(self):
        root = stage()
        path = root / guard.DOC
        text = path.read_text(encoding="utf-8")
        start = text.index("```sql\n-- re-check")
        end = text.index("```", start + 10) + 3
        path.write_text(text[:start] + text[end:], encoding="utf-8")
        self.assertTrue(any("no fenced re-check query" in f for f in guard.findings(root)), guard.findings(root))

    def test_numbers_without_a_route_are_a_finding(self):
        root = mutate(stage(), ("The live half was read from the\nproject", "The live half was read from a\nmemory"))
        self.assertTrue(any("do not say where they came from" in f for f in guard.findings(root)),
                        guard.findings(root))


class Claims(Gate):
    def test_bypass_must_be_stated(self):
        root = mutate(stage(), ("`service_role` has BYPASSRLS, so Row Level Security is not a defence",
                                "`service_role` is privileged, so Row Level Security protects the tables from "
                                "`service_role` itself"))
        found = guard.findings(root)
        self.assertTrue(any("has BYPASSRLS" in f for f in found), found)
        self.assertTrue(any("claims RLS protects against" in f for f in found), found)

    def test_an_empty_residual_inventory_is_a_finding(self):
        # Deleting the list, not the heading: a section that says "metadata remains" with nothing named is the
        # shape this rule exists to refuse.
        root = stage()
        path = root / guard.DOC
        text = path.read_text(encoding="utf-8")
        start = text.index("* **Who talks to whom")
        end = text.index("**Re-checking this section.**", start)
        path.write_text(text[:start] + text[end:], encoding="utf-8")
        self.assertTrue(any("residual-metadata half" in f for f in guard.findings(root)), guard.findings(root))

    def test_flag_sentence_must_carry_both_counts(self):
        root = mutate(stage(), ("`messages.is_encrypted` is a flag, not proof: the project reported "
                                "messages_flagged_encrypted = 8",
                                "`messages.is_encrypted` is a per-row flag the client sets; the project reports "
                                "messages_other_flag = 8"))
        self.assertTrue(any("does not both call the column a flag and cite" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_a_fourth_protected_table_is_a_finding(self):
        root = mutate(stage(), ("`mls_device_revocation_audit`\nrefuses TRUNCATE",
                                "`mls_device_revocation_audit` and `messages`\nrefuses TRUNCATE"))
        self.assertTrue(any("the migrations install the guard on" in f for f in guard.findings(root)),
                        guard.findings(root))

    def test_admissions_may_not_be_dropped(self):
        root = stage()
        text = (root / guard.DOC).read_text(encoding="utf-8")
        text = text.replace("and no\nmessage content was read: the message table was counted, not selected from.",
                            "and the tables were read.")
        text = text.replace("**No build, no device test and no Gradle result underlies** any figure above",
                            "Every figure above was verified in a build")
        (root / guard.DOC).write_text(text, encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("no message content was read" in f for f in found), found)
        self.assertTrue(any("no Gradle result underlies" in f for f in found), found)

    def test_deleting_the_section_reports_one_clean_finding(self):
        root = stage()
        path = root / guard.DOC
        text = path.read_text(encoding="utf-8")
        start = text.index(guard.HEADING)
        end = text.index("## 5. Push notifications", start)
        path.write_text(text[:start] + text[end:], encoding="utf-8")
        self.assertEqual([f"{guard.DOC}: the operator section ({guard.HEADING!r}) is missing — P09-024 has "
                          f"nothing to check"], guard.findings(root))


if __name__ == "__main__":
    unittest.main()
