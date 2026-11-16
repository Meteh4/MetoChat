"""The P09-012 gate must be able to fail, and only on the defects it was written for.

Each case copies the real `supabase/migrations`, `supabase/functions` and `docs/qa` into a scratch root and breaks
one thing. The migration tree is copied rather than summarised because the gate's whole argument is a join between
a function's code and the file that creates what it reads: three hand-written migrations would let a fabricated
"must not deploy before" stamp look correct. The anchor case runs against the repository itself.
"""

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-deploy-order-doc.py")
SPEC = importlib.util.spec_from_file_location("verify_deploy_order_doc", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
DOC = guard.DOC
BEGIN = guard.BEGIN
STAGED: list[Path] = []


def stage() -> Path:
    root = Path(tempfile.mkdtemp(prefix="deploy-order-"))
    for rel in ("supabase/migrations", "supabase/functions", "docs/qa"):
        shutil.copytree(ROOT / rel, root / rel)
    shutil.copy2(ROOT / "supabase" / "README.md", root / "supabase" / "README.md")
    STAGED.append(root)
    return root


def doc_text(root: Path) -> str:
    return (root / DOC).read_text(encoding="utf-8")


def rewrite(root: Path, text: str) -> None:
    (root / DOC).write_text(text, encoding="utf-8")


class Gate(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        for root in STAGED:
            shutil.rmtree(root, ignore_errors=True)
        STAGED.clear()


class Anchor(Gate):
    def test_real_repository_is_clean(self):
        self.assertEqual([], guard.findings(ROOT))

    def test_the_derivation_sees_every_function(self):
        rows = guard.function_dependencies(ROOT)
        self.assertEqual(["delete-queued-attachments", "export-user-data", "send-push", "unfurl-link"],
                         [r["name"] for r in rows])
        by_name = {r["name"]: r for r in rows}
        # The claim that made this gate's predecessor wrong: send-push reads tables, through _shared/rest.ts.
        self.assertIn("device_tokens", by_name["send-push"]["deps"])
        self.assertIn("PUSH_WEBHOOK_SECRET", by_name["send-push"]["optional"])
        self.assertEqual("20270118120000", by_name["send-push"]["head"])


class DependencyTable(Gate):
    def test_missing_markers_are_a_finding(self):
        root = stage()
        rewrite(root, doc_text(root).replace(BEGIN, "<!-- the order -->", 1))
        self.assertTrue(any("hand-typed order" in f for f in guard.findings(root)), guard.findings(root))

    def test_one_edited_cell_is_a_finding(self):
        root = stage()
        text = doc_text(root)
        lines = text.splitlines()
        i = lines.index(BEGIN)
        lines[i + 3] = lines[i + 3].replace("`20270118121800`", "`20270118121700`")
        rewrite(root, "\n".join(lines) + "\n")
        self.assertTrue(any("first difference at row 3" in f for f in guard.findings(root)), guard.findings(root))

    def test_a_function_that_stops_reading_a_table_makes_the_document_stale(self):
        # The point of generating the table: if the code no longer reads `link_preview_cache`, the order the
        # document states is no longer the order the code needs.
        root = stage()
        victim = root / "supabase" / "functions" / "unfurl-link" / "index.ts"
        # The path is written as a template literal (`${base}/rest/v1/link_preview_cache?...`), so the mutation
        # edits the bare token; a test that only matched the quoted form would have "passed" by changing nothing.
        self.assertIn("link_preview_cache", victim.read_text(encoding="utf-8"))
        victim.write_text(victim.read_text(encoding="utf-8").replace("link_preview_cache", "other_table"),
                          encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("no longer matches the tree" in f for f in found), found)

    def test_a_new_function_must_appear_in_the_document(self):
        root = stage()
        new = root / "supabase" / "functions" / "gate-fixture-worker"
        new.mkdir()
        (new / "index.ts").write_text('const rows = await rest.select<Row>("messages", {});\n'
                                      'const key = requiredEnv("GATE_FIXTURE_SECRET");\n', encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("gate-fixture-worker" in f and "absent from the order" in f for f in found), found)
        self.assertTrue(any("functions_deployed" in f for f in found), found)

    def test_deploying_a_function_that_does_not_exist_is_a_finding(self):
        root = stage()
        rewrite(root, doc_text(root).replace("`supabase functions deploy <name>`",
                                             "`supabase functions deploy send-push`, `supabase functions deploy "
                                             "ghost-worker`"))
        self.assertTrue(any("not a function in the tree" in f for f in guard.findings(root)), guard.findings(root))


class Steps(Gate):
    def test_a_step_without_a_verification_point_is_a_finding(self):
        root = stage()
        lines = doc_text(root).splitlines()
        for i, line in enumerate(lines):
            if line.startswith("| 6. |"):
                cells = [c.strip() for c in line.strip().strip("|").split("|")]
                cells[-1] = "check it worked"  # long enough to look deliberate, too short to be a check
                lines[i] = "| " + " | ".join(cells) + " |"
        rewrite(root, "\n".join(lines) + "\n")
        self.assertTrue(any("runnable owner verification point" in f
                            for f in guard.findings(root)), guard.findings(root))

    def test_a_step_row_may_not_be_dropped_silently(self):
        root = stage()
        lines = [l for l in doc_text(root).splitlines() if not l.startswith("| 5. |")]
        rewrite(root, "\n".join(lines) + "\n")
        found = guard.findings(root)
        self.assertTrue(any("not a run from 1" in f for f in found), found)
        self.assertIn("[1, 2, 3, 4, 6]", " ".join(found))


class ProhibitionAndFacts(Gate):
    def test_the_push_is_not_the_deploy_rule_must_stand(self):
        root = stage()
        rewrite(root, doc_text(root).replace(guard.NO_PUSH, "a push is the deploy"))
        self.assertTrue(any("git push deploys nothing" in f for f in guard.findings(root)), guard.findings(root))

    def test_a_claimed_ci_is_a_finding(self):
        root = stage()
        rewrite(root, doc_text(root) + "\nThe CI deploys the function on merge, so no manual step is needed.\n")
        self.assertTrue(any("claims a CI deploys" in f for f in guard.findings(root)), guard.findings(root))

    def test_workflow_file_count_must_match_the_tree(self):
        root = stage()
        rewrite(root, doc_text(root).replace("- workflow_files = 0", "- workflow_files = 2"))
        self.assertTrue(any("workflow_files = 2, the tree gives 0" in f
                            for f in guard.findings(root)), guard.findings(root))
        # …and the rule bites the other way too: add a workflow, and the document must say so.
        (root / ".github" / "workflows").mkdir(parents=True)
        (root / ".github" / "workflows" / "deploy.yml").write_text("name: deploy\non: push\n", encoding="utf-8")
        rewrite(root, doc_text(root).replace("- workflow_files = 0", "- workflow_files = 2"))
        self.assertFalse(any("workflow_files = 2, the tree gives 0" in f for f in guard.findings(root)),
                         guard.findings(root))

    def test_app_version_floors_are_counted_apart_from_length_checks(self):
        root = stage()
        rewrite(root, re.sub(r"^\s*-?\s*app_version_floors\s*=.*$", "app_version_floors = 3", doc_text(root),
                             flags=re.M))
        self.assertTrue(any("app_version_floors = 3, the tree gives 0" in f
                            for f in guard.findings(root)), guard.findings(root))

    def test_head_stamp_must_be_named(self):
        root = stage()
        facts = guard.measured(root)
        rewrite(root, doc_text(root).replace(facts["ledger_head"], "20260101000000"))
        self.assertTrue(any(f"does not name the tree's head migration {facts['ledger_head']}" in f
                            for f in guard.findings(root)), guard.findings(root))

    def test_the_readme_rule_is_shared_so_it_must_be_quoted_in_both(self):
        root = stage()
        readme = root / "supabase" / "README.md"
        readme.write_text(readme.read_text(encoding="utf-8").replace("Migrations before functions",
                                                                     "Functions before migrations"), encoding="utf-8")
        found = guard.findings(root)
        self.assertTrue(any("the ordering rule this document cites is gone" in f for f in found), found)
        self.assertFalse(any("does not carry the README" in f for f in found),
                         "the document still quotes the rule; only the source moved")
        other = stage()
        rewrite(other, doc_text(other).replace("Migrations before functions", "the README's ordering rule"))
        self.assertTrue(any("does not carry the README's own rule text" in f for f in guard.findings(other)),
                        guard.findings(other))


class Scope(Gate):
    def test_the_missing_document_is_a_finding(self):
        root = stage()
        (root / DOC).unlink()
        self.assertEqual([f"{DOC} is missing; P09-012 has no deployment order to check"], guard.findings(root))

    def test_no_gradle_claim_must_be_stated(self):
        root = stage()
        rewrite(root, doc_text(root).replace("**No build, no device test and no Gradle result underlies any number "
                                             "here**", "Everything here was verified on a device."))
        self.assertTrue(any("no Gradle result or device run underlies" in f
                            for f in guard.findings(root)), guard.findings(root))

    def test_emit_table_reproduces_the_document(self):
        rows = guard.function_dependencies(ROOT)
        self.assertIn("\n".join(guard.render_table(rows)), doc_text(ROOT))


if __name__ == "__main__":
    unittest.main()
