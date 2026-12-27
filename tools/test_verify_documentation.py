"""Mutation cases for `tools/verify-documentation.py`.

Each case builds a minimal tree shaped like the real one (hub -> index -> ADR files,
hub -> topic documents) and breaks exactly one link in the map. The gate must name
that break — and stay quiet about everything else, so a finding always means the
thing it says.
"""

from __future__ import annotations

import importlib.util
import pathlib
import shutil
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location(
    "documentation_gate", ROOT / "tools/verify-documentation.py"
)
gate = importlib.util.module_from_spec(spec)
assert spec is not None and spec.loader is not None
spec.loader.exec_module(gate)


class DocumentationGateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = pathlib.Path(tempfile.mkdtemp(prefix="docgate_"))
        (self.tmp / "docs/adr").mkdir(parents=True)
        (self.tmp / "DOCUMENTATION.md").write_text(
            "# Map\n\n"
            "- [QA](docs/qa.md)\n"
            "- [Platforms](docs/qa.md#1-product--platforms)\n"
            "- [Decisions](docs/adr/README.md)\n"
            "- [Guide](guide.md)\n"
            "- [External](https://example.com/docs)\n"
            "- Illustrations use labels like [Ada](uuid) that are not paths.\n",
            encoding="utf-8",
        )
        (self.tmp / "docs/qa.md").write_text(
            "# QA\n\n## 1. Product & platforms\n\nRun the checks.\n",
            encoding="utf-8",
        )
        (self.tmp / "docs/adr/README.md").write_text(
            "# ADRs\n\n| [0001](0001-test-decision.md) | Test decision | Accepted |\n",
            encoding="utf-8",
        )
        (self.tmp / "docs/adr/0001-test-decision.md").write_text(
            "# ADR 0001: Test decision\n\n- **Status:** Accepted\n",
            encoding="utf-8",
        )
        (self.tmp / "guide.md").write_text("# Guide\n\nBody.\n", encoding="utf-8")

    def tearDown(self) -> None:
        shutil.rmtree(self.tmp, ignore_errors=True)

    def findings(self) -> list[str]:
        return gate.find_findings(self.tmp)

    def append(self, rel: str, text: str) -> None:
        p = self.tmp / rel
        p.write_text(p.read_text(encoding="utf-8") + text, encoding="utf-8")

    def test_clean_tree_passes(self) -> None:
        self.assertEqual([], self.findings())

    def test_broken_link_is_caught(self) -> None:
        self.append("docs/qa.md", "\n[Missing](gone.md)\n")
        findings = self.findings()
        self.assertTrue(any("missing target" in f and "gone.md" in f for f in findings), findings)

    def test_broken_anchor_is_caught_with_github_slugging(self) -> None:
        # "#1-product--platforms" is the GitHub slug of "## 1. Product & platforms"
        # (the removed `&` leaves two spaces, hence two hyphens). The single-hyphen
        # spelling must be reported, not silently accepted.
        self.append("DOCUMENTATION.md", "- [Wrong](docs/qa.md#1-product-platforms)\n")
        findings = self.findings()
        self.assertTrue(any("broken anchor" in f for f in findings), findings)

    def test_heading_inside_code_fence_is_not_an_anchor(self) -> None:
        self.append("docs/qa.md", "\n```\n# fake heading\n```\n\n[Fake](#fake-heading)\n")
        findings = self.findings()
        self.assertTrue(any("broken anchor" in f for f in findings), findings)

    def test_unreachable_document_is_caught(self) -> None:
        (self.tmp / "docs/orphan.md").write_text("# Orphan\n", encoding="utf-8")
        findings = self.findings()
        self.assertTrue(any("not reachable" in f and "orphan.md" in f for f in findings), findings)

    def test_adr_missing_from_index_is_caught(self) -> None:
        (self.tmp / "docs/adr/0002-second-decision.md").write_text(
            "# ADR 0002: Second decision\n", encoding="utf-8"
        )
        # Reachable from the hub, so the only finding may be the missing index row.
        self.append("DOCUMENTATION.md", "- [Second](docs/adr/0002-second-decision.md)\n")
        findings = self.findings()
        self.assertTrue(any("missing index row" in f and "0002" in f for f in findings), findings)
        self.assertFalse(any("not reachable" in f for f in findings), findings)

    def test_index_linking_removed_adr_is_caught(self) -> None:
        self.append(
            "docs/adr/README.md",
            "| [0009](0009-removed-decision.md) | Removed | Superseded |\n",
        )
        findings = self.findings()
        self.assertTrue(any("links removed ADR file" in f for f in findings), findings)


if __name__ == "__main__":
    unittest.main()
