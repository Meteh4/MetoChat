"""Mutation cases for the ADR 0075 guard (P02-052).

Why these exist. A document about claim levels is exactly the kind of artifact that can pass by saying nothing:
sections present, quotes short enough to survive any edit, citations pointing at files that merely exist. So every
case below edits a copy of the real tree and re-runs the guard, and each one names the drift it is meant to catch.

Two of them are the mistakes actually made while drafting this ADR, kept as cases so the mistake cannot return
silently: the quote that read "it is an attack until somebody proves otherwise" (the source says it is *treated
as* one, and drops "history moving backwards"), and "five answers" where the code's own heading says four
classes plus the ordinary `Unchanged`. A guard that cannot see those two is not checking the document.

One case runs the other direction — closing P02-053 on the roadmap must not by itself make the ADR fail — because
a rule that fires on everything is deleted rather than obeyed.
"""

from __future__ import annotations

import importlib.util
import re
import shutil
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-key-history-adr.py")
SPEC = importlib.util.spec_from_file_location("verify_key_history_adr", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
guard = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(guard)

ROOT = Path(__file__).resolve().parents[1]
ADR = Path(guard.ADR)
MIGRATION = Path("supabase/migrations/20270118124000_mls_device_key_history.sql")
HISTORY = Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt")
ADR_0064 = Path("docs/adr/0064-e2ee-protocol-and-library-selection.md")


def needed_files() -> tuple[Path, ...]:
    """Everything the guard reads, derived from the guard itself.

    Listing them by hand is how a fixture starts passing on a half-copied tree: the guard would fail on a missing
    file and the test would read that as a rule firing.
    """
    found = {ADR, Path("MetoChat_E2EE_Remediation_Roadmap.md")}
    found |= {Path(rel) for rel, _ in guard.QUOTES}
    found |= {Path(item[0]) for item in guard.ANCHORS}
    text = (ROOT / ADR).read_text(encoding="utf-8")
    found |= {Path(match.group(1)) for match in guard.CITATION.finditer(text)}
    return tuple(sorted(found))


NEEDED = needed_files()


class Fixture(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name) / "repo"
        for rel in NEEDED:
            src = ROOT / rel
            if not src.is_file():
                continue
            dst = self.root / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(src, dst)
        self.addCleanup(self._tmp.cleanup)

    def errors(self) -> list[str]:
        return guard.check(self.root)[0]

    def edit(self, rel: Path, old: str, new: str) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text, f"mutation target {old!r} is not in {rel} any more")
        path.write_text(text.replace(old, new, 1), encoding="utf-8")

    def assert_fires(self, keyword: str) -> None:
        errors = self.errors()
        self.assertTrue(errors, f"expected an error mentioning {keyword!r}, got none")
        self.assertTrue(
            any(keyword in error for error in errors),
            f"expected an error mentioning {keyword!r}, got: {errors}",
        )


class TestShippedTree(Fixture):
    def test_the_drafted_adr_passes_its_own_guard(self) -> None:
        self.assertEqual([], self.errors())

    def test_the_guard_is_not_looking_at_a_copied_empty_tree(self) -> None:
        _, notes = guard.check(self.root)
        self.assertTrue(notes and "citations" in notes[0])
        # The fixture is only meaningful if it carried real citations; 0 here means the copy lost the ADR.
        count = int(re.search(r"(\d+) file:line citations", notes[0]).group(1))
        self.assertGreaterEqual(count, 10, "the copy lost the citations; the fixture is not testing the real tree")


class TestClaimIntegrity(Fixture):
    def test_a_missing_adr_is_reported_as_missing(self) -> None:
        (self.root / ADR).unlink()
        self.assert_fires("does not exist")

    def test_five_answers_where_the_code_documents_four(self) -> None:
        """The drafting error this suite was written for: the heading count must come from the source."""
        self.edit(ADR, "**Four classes of answer, not \"changed / not changed\"**", "**Five answers, not two**")
        self.assert_fires("lost a claim (the count the code actually documents)")

    def test_a_quote_that_softens_the_rollback_wording(self) -> None:
        """"Treated as an attack" is a policy; "is an attack" is a finding. The source says the first."""
        self.edit(
            ADR,
            "it is history moving backwards, and it is treated as an attack",
            "it is an attack",
        )
        self.assert_fires("the check is two-way")

    def test_the_disclaimer_may_not_be_paraphrased_away(self) -> None:
        self.edit(MIGRATION, "no independent publisher, no Merkle tree, no", "no independent publisher, no tree, no")
        self.assert_fires("no longer says")

    def test_the_marketing_phrase_may_only_appear_negated(self) -> None:
        path = self.root / ADR
        path.write_text(
            path.read_text(encoding="utf-8") + "\nThe app provides independent key transparency for every group.\n",
            encoding="utf-8",
        )
        self.assert_fires("without negating it")

    def test_a_draft_may_not_upgrade_itself_into_a_decision(self) -> None:
        self.edit(ADR, "- **Status:** Drafted by measurement", "- **Status:** **Approved** by measurement")
        self.assert_fires("it decides nothing while P02-053 is open")

    def test_losing_the_self_disclaimer_while_the_owner_item_is_open(self) -> None:
        self.edit(ADR, " **This document decides nothing.**", "")
        self.assert_fires("dropped the sentence that says it has no decision authority")


class TestCitations(Fixture):
    def test_a_cited_line_that_no_longer_holds_the_quote(self) -> None:
        self.edit(ADR, f"{ADR_0064.name}:231", f"{ADR_0064.name}:40")
        self.assert_fires("bind them again")

    def test_a_cited_file_that_is_not_there(self) -> None:
        self.edit(ADR, "docs/security/e2ee-threat-model.md:51", "docs/security/e2ee-threat-modell.md:51")
        self.assert_fires("a file that is not there")

    def test_a_citation_past_the_end_of_a_file(self) -> None:
        self.edit(ADR, f"{HISTORY.name}:102-108", f"{HISTORY.name}:102-9999")
        self.assert_fires("but the file has")

    def test_a_document_without_citations_is_prose(self) -> None:
        path = self.root / ADR
        text = path.read_text(encoding="utf-8")
        stripped = guard.CITATION.sub("`some/file.md`", text)
        path.write_text(stripped, encoding="utf-8")
        self.assert_fires("below 10 it is prose again")

    def test_a_second_adr_in_the_same_slot(self) -> None:
        shutil.copyfile(self.root / ADR, self.root / "docs/adr/0075-key-history-notes.md")
        self.assert_fires("two ADRs numbered 0075")


class TestStructure(Fixture):
    def test_a_lost_section(self) -> None:
        self.edit(ADR, "## What this cannot prove", "## What this proves")
        self.assert_fires("lost a section")

    def test_the_pending_owner_item_must_stay_named(self) -> None:
        self.edit(ADR, "P02-053 (the approval it waits for)", "P02-053")
        self.assert_fires("must name it in its Roadmap tasks line")

    def test_closing_the_owner_item_does_not_break_the_adr(self) -> None:
        """The negative case: the guard's roadmap coupling is one-way, so the file stays valid after P02-053."""
        roadmap = self.root / "MetoChat_E2EE_Remediation_Roadmap.md"
        text = roadmap.read_text(encoding="utf-8")
        self.assertEqual(
            [(" ", "P02-053 [OWNER][DECISION]")],
            guard.ROADMAP_053.findall(text),
            "P02-053 is not an open box in the shape this case expects; re-aim it",
        )
        roadmap.write_text(
            text.replace("- [ ] **P02-053 [OWNER][DECISION]**", "- [x] **P02-053 [OWNER][DECISION]**", 1),
            encoding="utf-8",
        )
        self.assertEqual([], self.errors())


if __name__ == "__main__":
    unittest.main()
