"""The witness-hygiene gate must be able to fail, and on exactly the defects it was written for.

The cases copy real witness directories out of the repository and mutate those copies, because a synthetic
fixture would let this gate pass on a tree the repo does not produce: the three routes a witness uses to settle
its exit status, the two spellings of a migration chain (full path, bare filename in a loop), and the README
phrasing all come from files that exist. The anchor case asserts the real repository is clean, so a mutation that
stops matching cannot report a green it did not earn.
"""

import importlib.util
import json
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-witness-hygiene.py")
SPEC = importlib.util.spec_from_file_location("verify_witness_hygiene", MODULE)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
WITNESS = "p02-038-tests"
TEST_FILE = "directory-fetch-bound.test.mjs"
CLOSE_COMMENT = "// PGlite's runtime leaves the WASM instance alive"

STAMP = "20270118131600_mls_directory_fetch_bound.sql"


def stage(directory: str = WITNESS) -> Path:
    """Copy one witness directory into a scratch repository root, without node_modules."""
    root = Path(tempfile.mkdtemp(prefix="witness-hygiene-"))
    shutil.copytree(ROOT / "tools" / directory, root / "tools" / directory,
                    ignore=shutil.ignore_patterns("node_modules"))
    return root


def test_path(root: Path, directory: str = WITNESS, name: str = TEST_FILE) -> Path:
    return root / "tools" / directory / name


def findings(root: Path) -> list[str]:
    return guard.findings(root)


class Gate(unittest.TestCase):
    @classmethod
    def tearDownClass(cls) -> None:
        # Nothing is written back into the repository, but temp roots accumulate across 18 cases.
        pass

    # --- anchor ---------------------------------------------------------------------------
    def test_real_repository_is_clean(self):
        found = findings(ROOT)
        self.assertEqual([], found, "\n".join(found))

    def test_the_close_the_gate_requires_is_a_real_top_level_statement(self):
        # Guard the anchor before mutating it: if the line ever moves into a comment or a helper, every case
        # below would "pass" by removing something that was never there.
        text = test_path(ROOT).read_text(encoding="utf-8")
        self.assertIn("\nawait db.close();\n", text)
        self.assertIn(CLOSE_COMMENT, text)

    # --- exit status ----------------------------------------------------------------------
    def test_missing_close_is_a_finding(self):
        root = stage()
        p = test_path(root)
        p.write_text(p.read_text(encoding="utf-8").replace("\nawait db.close();\n", "\n"), encoding="utf-8")
        self.assertTrue(any("never closed" in f for f in findings(root)), findings(root))

    def test_process_exit_is_accepted_without_a_close(self):
        # Six retention witnesses take this route and are green; rejecting it would have flagged working files.
        root = stage()
        p = test_path(root)
        s = p.read_text(encoding="utf-8").replace("\nawait db.close();\n", "\nprocess.exit(0);\n")
        p.write_text(s, encoding="utf-8")
        self.assertEqual([], [f for f in findings(root) if "exit status" in f or "never closed" in f])

    def test_exit_code_assignment_is_not_an_exit(self):
        root = stage()
        p = test_path(root)
        s = p.read_text(encoding="utf-8").replace("\nawait db.close();\n", "\nif (false) process.exitCode = 1;\n")
        p.write_text(s, encoding="utf-8")
        self.assertTrue(any("never closed" in f for f in findings(root)), findings(root))

    def test_close_must_be_top_level(self):
        root = stage()
        p = test_path(root)
        s = p.read_text(encoding="utf-8").replace("\nawait db.close();\n", "\n  await db.close();\n")
        p.write_text(s, encoding="utf-8")
        self.assertTrue(any("never closed" in f for f in findings(root)), findings(root))

    def test_the_handle_name_is_what_the_file_constructed(self):
        root = stage()
        p = test_path(root)
        s = p.read_text(encoding="utf-8").replace("const db = new PGlite();", "const pg = new PGlite();")
        s = s.replace("db.query(", "pg.query(").replace("db.exec(", "pg.exec(")
        p.write_text(s, encoding="utf-8")
        found = findings(root)
        self.assertTrue(any("`pg` is never closed" in f for f in found), found)

    def test_a_second_close_is_a_finding(self):
        root = stage()
        p = test_path(root)
        p.write_text(p.read_text(encoding="utf-8").replace("\nawait db.close();\n",
                                                            "\nawait db.close();\nawait db.close();\n"),
                     encoding="utf-8")
        self.assertTrue(any("top-level `await db.close();`" in f for f in findings(root)), findings(root))

    def test_a_query_after_the_close_is_a_finding(self):
        root = stage()
        p = test_path(root)
        s = p.read_text(encoding="utf-8").replace("\nawait db.close();\n", "\n", 1)
        anchor = "const db = new PGlite();\n"
        assert s.count(anchor) == 1, "the construction line the case repositions the close against is gone"
        s = s.replace(anchor, anchor + "await db.close();\n", 1)
        p.write_text(s, encoding="utf-8")
        self.assertTrue(any("follows the close" in f for f in findings(root)), findings(root))

    # --- wiring ---------------------------------------------------------------------------
    def test_a_witness_no_script_runs_is_a_finding(self):
        root = stage()
        pkg = root / "tools" / WITNESS / "package.json"
        data = json.loads(pkg.read_text(encoding="utf-8"))
        data["scripts"]["test"] = "node directory-fetch-bound.test.mjs"  # the second file is dropped
        pkg.write_text(json.dumps(data, indent=2), encoding="utf-8")
        found = findings(root)
        self.assertTrue(any("does not run directory-scoping.test.mjs" in f for f in found), found)

    def test_a_directory_with_no_manifest_is_a_finding(self):
        root = stage()
        (root / "tools" / WITNESS / "package.json").unlink()
        found = findings(root)
        self.assertTrue(any("no package.json" in f for f in found), found)

    def test_a_manifest_without_a_test_script_is_a_finding(self):
        root = stage()
        pkg = root / "tools" / WITNESS / "package.json"
        data = json.loads(pkg.read_text(encoding="utf-8"))
        data["scripts"] = {}
        pkg.write_text(json.dumps(data, indent=2), encoding="utf-8")
        self.assertTrue(any("no `scripts.test`" in f for f in findings(root)), findings(root))

    def test_an_unparseable_manifest_is_reported_not_skipped(self):
        root = stage()
        (root / "tools" / WITNESS / "package.json").write_text("{ this is not json", encoding="utf-8")
        found = findings(root)
        self.assertTrue(any("not valid JSON" in f or "no package.json" in f for f in found), found)

    def test_a_tree_with_no_witness_disables_the_gate_and_says_so(self):
        root = Path(tempfile.mkdtemp(prefix="no-witness-"))
        (root / "tools").mkdir()
        found = findings(root)
        self.assertEqual(1, len(found), found)
        self.assertIn("no runnable PGlite witness found", found[0])

    # --- documented chain ------------------------------------------------------------------
    def test_readme_naming_no_chain_is_a_finding(self):
        root = stage()
        readme = root / "tools" / WITNESS / "README.md"
        text = readme.read_text(encoding="utf-8")
        for stamp in guard.MIGRATION_RE.findall((test_path(root)).read_text(encoding="utf-8")):
            text = text.replace(stamp[0], stamp[0].replace("2027", "1999"))
        readme.write_text(text, encoding="utf-8")
        self.assertTrue(any("replays" in f for f in findings(root)), findings(root))

    def test_a_missing_readme_is_a_finding(self):
        root = stage()
        (root / "tools" / WITNESS / "README.md").unlink()
        self.assertTrue(any("no README.md" in f for f in findings(root)), findings(root))

    def test_a_readme_without_the_run_command_is_a_finding(self):
        root = stage()
        readme = root / "tools" / WITNESS / "README.md"
        text = readme.read_text(encoding="utf-8").replace("npm test", "the runner")
        readme.write_text(text, encoding="utf-8")
        self.assertTrue(any("no `npm test` line" in f for f in findings(root)), findings(root))

    def test_a_chain_written_as_bare_filenames_is_still_a_chain(self):
        # tools/mls-group-lifecycle-tests builds its path in a loop from a list of names. A gate that only read
        # `migrations/NNNN_name.sql` would call that directory documented while seeing none of what it applies.
        root = stage()
        p = test_path(root, name="bare-chain.test.mjs")
        p.write_text('const db = new PGlite();\nconst CHAIN = ["20270118131600_mls_directory_fetch_bound.sql"];\n'
                     "await db.exec('select 1');\nawait db.close();\n", encoding="utf-8")
        pkg = root / "tools" / WITNESS / "package.json"
        data = json.loads(pkg.read_text(encoding="utf-8"))
        data["scripts"]["test"] += " && node bare-chain.test.mjs"
        pkg.write_text(json.dumps(data, indent=2), encoding="utf-8")
        readme = root / "tools" / WITNESS / "README.md"
        # The README also names the migration in prose as a bare timestamp, and the gate's rule is "the stamp
        # appears somewhere in this file" — so a mutation that only edited the table would prove nothing.
        readme.write_text(readme.read_text(encoding="utf-8").replace("20270118131600", "19990101100000"),
                          encoding="utf-8")
        found = findings(root)
        self.assertTrue(any(STAMP in f for f in found), found)

    def test_report_counts_match_the_tree(self):
        info = guard.facts(ROOT)
        self.assertEqual(info["witness test files"], len(list(ROOT.glob("tools/*-tests/*.test.mjs"))))
        self.assertGreaterEqual(info["files settling their exit status"], info["witness test files"] - 0)
        self.assertEqual(info["files settling their exit status"], info["witness test files"],
                         "the report claims every witness settles its status; a red `npm test` would contradict it")


if __name__ == "__main__":
    unittest.main(verbosity=2)
