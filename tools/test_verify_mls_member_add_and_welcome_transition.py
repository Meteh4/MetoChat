"""Mutation cases for the P04-015 member-add and Welcome-transition verifier."""

from __future__ import annotations

import importlib.util
import io
import os
import shutil
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
GATE_PATH = REPO_ROOT / "tools" / "verify-mls-member-add-and-welcome-transition.py"
SPEC = importlib.util.spec_from_file_location("verify_p04_015", GATE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = gate
SPEC.loader.exec_module(gate)

COPY_FILES = (
    gate.DOC,
    gate.ROADMAP,
    gate.BASELINE,
    gate.HANDOFF,
    gate.HANDOVER,
    gate.GATE,
    gate.SUITE,
)


class P04015VerifierMutationTests(unittest.TestCase):
    def stage_tree(self) -> Path:
        """Hard-linked checkout: mutating a file writes a fresh copy, never the real tree."""
        tmp = Path(tempfile.mkdtemp(prefix="p04_015_test_"))
        self.addCleanup(shutil.rmtree, tmp, True)

        for rel in dict.fromkeys(COPY_FILES):
            self.copy_file(REPO_ROOT / rel, tmp / rel)

        for rel_dir, suffixes in (
            (gate.SQL_DIR, (".sql",)),
            (gate.NATIVE_DIR, (".rs",)),
            ("core/data/src", (".kt",)),
        ):
            for src in (REPO_ROOT / rel_dir).rglob("*"):
                if not src.is_file() or (suffixes and src.suffix not in suffixes):
                    continue
                self.link_file(src, tmp / src.relative_to(REPO_ROOT))

        for src in sorted((REPO_ROOT / "tools").glob("verify-*.py")):
            self.copy_file(src, tmp / src.relative_to(REPO_ROOT))
        return tmp

    @staticmethod
    def copy_file(src: Path, dst: Path) -> None:
        dst.parent.mkdir(parents=True, exist_ok=True)
        if not dst.exists():
            shutil.copy2(src, dst)

    @staticmethod
    def link_file(src: Path, dst: Path) -> None:
        dst.parent.mkdir(parents=True, exist_ok=True)
        if not dst.exists():
            os.link(src, dst)

    def write_rel(self, root: Path, rel: str, content: str) -> None:
        path = root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        if path.exists():
            path.unlink()  # break the hard link before mutating a fixture
        path.write_text(content, encoding="utf-8")

    def replace_once(self, root: Path, rel: str, old: str, new: str) -> None:
        path = root / rel
        text = path.read_text(encoding="utf-8")
        count = text.count(old)
        self.assertEqual(count, 1, f"expected one {old!r} in {rel}; found {count}")
        self.write_rel(root, rel, text.replace(old, new, 1))

    def assert_fails_with(self, root: Path, token: str) -> list[str]:
        findings = gate.findings(root)
        self.assertTrue(
            any(token in finding for finding in findings),
            f"expected a finding containing {token!r}; got {findings}",
        )
        return findings

    def assert_clean(self, root: Path) -> None:
        self.assertEqual(gate.findings(root), [])

    # --- control ---

    def test_01_live_repository_passes(self) -> None:
        self.assert_clean(REPO_ROOT)

    def test_02_staged_copy_passes(self) -> None:
        self.assert_clean(self.stage_tree())

    def test_03_cli_report_lists_every_measurement(self) -> None:
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = gate.main(["--root", str(REPO_ROOT), "--report"])
        self.assertEqual(code, 0)
        self.assertEqual(err.getvalue(), "")
        for key in gate.MEASURED_KEYS:
            self.assertIn(key, out.getvalue())

    def test_04_cli_fails_when_the_page_is_missing(self) -> None:
        root = self.stage_tree()
        (root / gate.DOC).unlink()
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = gate.main(["--root", str(root)])
        self.assertEqual(code, 1)
        self.assertIn("F1: missing security page", err.getvalue())

    # --- F1: envelope ---

    def test_05_f1_requires_the_box_line(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Box:** P04-015", "**Box:** P04-999")
        self.assert_fails_with(root, "F1: `**Box:**` line does not name P04-015")

    def test_06_f1_rejects_a_contradictory_box_line(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "left OPEN on purpose (the join half is enforced in native; the discovery half\nhas no server object to enforce it against)",
            "left OPEN on purpose and closed",
        )
        self.assert_fails_with(root, "says the box is both closed and left open")

    def test_07_f1_requires_the_demand_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "with Welcome delivery only after commit acceptance", "with late Welcome delivery")
        self.assert_fails_with(root, "does not quote the roadmap demand verbatim")

    def test_08_f1_requires_the_acceptance_verbatim(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "the new leaf joins the same epoch the group merged and cannot be left with an\ninvalid group instance.",
            "the new leaf joins eventually.",
        )
        self.assert_fails_with(root, "does not quote the acceptance clause verbatim")

    def test_09_f1_requires_five_sections(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        text = text.replace("## 5. What is deliberately not claimed", "### five")
        text = text.replace("## 6. What ran", "### six")
        text = text.replace("## 7. References", "### seven")
        self.write_rel(root, gate.DOC, text)
        self.assert_fails_with(root, "needs at least five numbered sections")

    def test_10_f1_rejects_a_todo(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "TODO: write this\n\n## 7. References")
        self.assert_fails_with(root, "TODO/TBD/placeholder")

    def test_11_f1_rejects_an_overlong_prose_line(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "word " * 40 + "\n\n## 7. References")
        self.assert_fails_with(root, "exceeds 120 columns")

    def test_12_f1_allows_a_wide_table_row(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "| # | Binding | Where | What it stops |",
            "| # | Binding | Where the check lives | What it stops | " + "x" * 130 + " |",
        )
        self.assert_clean(root)

    # --- F2: figures ---

    def test_13_f2_rejects_a_missing_measured_block(self) -> None:
        root = self.stage_tree()
        text = (root / gate.DOC).read_text(encoding="utf-8")
        start = text.index("MEASURED:")
        end = text.index("## 1.")
        self.write_rel(root, gate.DOC, text[:start] + text[end:])
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_14_f2_rejects_a_dropped_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root,
            gate.DOC,
            "client refusals that treat a redacted Welcome as a terminal defect = 1;\n",
            "",
        )
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_15_f2_rejects_an_extra_key(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "unit tests exercising the invitee join entry point = 0",
            "unit tests exercising the invitee join entry point = 0;\nsomething new = 3",
        )
        self.assert_fails_with(root, "MEASURED keys differ")

    def test_16_f2_rejects_a_non_integer_value(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "native epoch equality checks on the staged Welcome = 1",
            "native epoch equality checks on the staged Welcome = one",
        )
        self.assert_fails_with(root, "no parsable `MEASURED:` block")

    def test_17_f2_rejects_a_flipped_zero(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC,
            "per-device Welcome pointer columns or tables in the MLS schema = 0",
            "per-device Welcome pointer columns or tables in the MLS schema = 1",
        )
        self.assert_fails_with(
            root, "`per-device Welcome pointer columns or tables in the MLS schema` says 1"
        )

    def test_18_f2_rejects_a_flipped_count(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "client catch-up loops that page the log to find a Welcome = 2",
            "client catch-up loops that page the log to find a Welcome = 3",
        )
        self.assert_fails_with(
            root, "`client catch-up loops that page the log to find a Welcome` says 3"
        )

    # --- F3: bidirectional tick ---

    def test_19_f3_refuses_a_tick_while_the_pointer_zero_stands(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-015", "- [x] **P04-015")
        self.assert_fails_with(root, "is ticked [x] while closing preconditions remain unmet")

    def test_20_f3_refuses_a_not_applicable_mark(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-015", "- [~] **P04-015")
        self.assert_fails_with(root, "cannot be marked [~] N/A")

    def test_21_f3_requires_the_measured_sub_bullet(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-015" in line)
        self.assertTrue(lines[idx + 1].startswith("  * **MEASURED "))
        del lines[idx + 1]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "missing MEASURED sub-bullet directly beneath P04-015")

    def test_22_f3_requires_the_page_and_gate_named_in_the_note(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP,
                          "Evidence page `docs/security/mls-member-add-and-welcome-transition.md`, gate",
                          "Evidence page `docs/security/elsewhere.md`, gate")
        self.assert_fails_with(root, "MEASURED sub-bullet is missing `docs/security/mls-member-add-and-welcome-transition.md`")

    def test_23_f3_requires_the_open_reason_in_the_note(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "left OPEN on purpose (`[ ]` retained; the join half",
                          "kept pending (`[ ]` retained; the join half")
        self.assert_fails_with(root, "must say 'left OPEN on purpose'")

    def test_24_f3_requires_the_page_to_keep_saying_open(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Box:** P04-015 — left OPEN on purpose", "**Box:** P04-015 — closed")
        self.assert_fails_with(
            root, "dropped 'left OPEN on purpose' while 2 ordering zero(es) stand"
        )

    def test_25_f3_rejects_a_closed_companion_box(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "- [ ] **P04-066", "- [x] **P04-066")
        self.assert_fails_with(root, "companion box P04-066 is now [x]")

    def test_26_f3_rejects_a_missing_companion_box(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.ROADMAP).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith("- [") and "**P04-063" in line)
        del lines[idx]
        self.write_rel(root, gate.ROADMAP, "\n".join(lines))
        self.assert_fails_with(root, "companion box P04-063 missing")

    def test_27_f3_rejects_a_drifted_census(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "| P04 | 67 | 15 | 52 |", "| P04 | 67 | 14 | 54 |")
        self.assert_fails_with(root, "P04 census drifted")

    def test_28_f3_rejects_a_missing_census_row(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.ROADMAP, "| P04 | 67 | 15 | 52 |", "| P04 | many | few | none |")
        self.assert_fails_with(root, "census row is missing")

    def test_29_f3_accepts_a_tick_once_every_zero_closes(self) -> None:
        root = self.stage_tree()
        # Close both ordering zeroes: a device-keyed Welcome pointer, and one test that joins.
        self.replace_once(
            root, gate.SQL_ACK,
            "create index if not exists mls_group_commit_ack_user_device_epoch_idx",
            "create table if not exists public.pending_welcome (\n    device_id text not null\n);\n\n"
            "create index if not exists mls_group_commit_ack_user_device_epoch_idx",
        )
        self.write_rel(
            root, "core/data/src/commonTest/kotlin/JoinPathTest.kt",
            "class JoinPathTest {\n"
            "    suspend fun exercisesTheInvitee(w: ByteArray) {\n"
            "        native.joinGroup(w)\n"
            "    }\n"
            "}\n",
        )
        self.assertEqual(gate.measured(root)[gate.MEASURED_KEYS[5]], 1)
        self.assertEqual(gate.measured(root)[gate.MEASURED_KEYS[9]], 1)
        findings = gate.findings(root)
        self.assertTrue(
            any("every P04-015 closing precondition now measures present" in f for f in findings),
            f"expected the opposite-direction finding; got {findings}",
        )

    # --- F4: citations ---

    def test_30_f4_rejects_an_unknown_file(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "| 1 | commit hash equals the accepted hash | `lifecycle.rs:433-436` |",
                          "| 1 | commit hash equals the accepted hash | `lifecycleX.rs:433-436` |")
        self.assert_fails_with(root, "cites unknown file")

    def test_31_f4_rejects_a_range_past_eof(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC,
            "`lifecycle.rs:424-431`", "`lifecycle.rs:9000-9005`",
        )
        self.assert_fails_with(root, "outside")

    def test_32_f4_rejects_an_orphan_bare_cite(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "See `lifecycle.rs` then :999 alone.\n\n## 7. References")
        self.assert_fails_with(root, "orphan bare cite")

    def test_33_f4_rejects_a_dropped_pin(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "`lifecycle.rs:449-454`", "`lifecycle.rs:449-453`")
        self.assert_fails_with(root, "no longer cites pinned witness")

    def test_34_f4_rejects_a_source_that_moved_under_its_pin(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.RS_LIFE,
            "|| message.epoch().as_u64().checked_add(1) != Some(accepted_epoch)",
            "|| message.epoch().as_u64() != accepted_epoch",
        )
        self.assert_fails_with(root, "no longer carries")

    def test_35_f4_rejects_a_blank_cited_range(self) -> None:
        root = self.stage_tree()
        path = root / gate.RS_LIFE
        lines = path.read_text(encoding="utf-8").split("\n")
        lines[448:454] = ["", "", "", "", "", ""]
        self.write_rel(root, gate.RS_LIFE, "\n".join(lines))
        self.assert_fails_with(root, "on blank lines")

    # --- F5: the discovery gap and its guards ---

    def test_36_f5_rejects_a_fabricated_per_device_lookup(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.KT_COORD,
            "    suspend fun joinAcceptedEvent(",
            "    suspend fun loadPendingWelcomes(deviceId: String) = Unit\n\n"
            "    suspend fun joinAcceptedEvent(",
        )
        self.assert_fails_with(root, "looks a Welcome up by device")

    def test_37_f5_rejects_a_lookup_anywhere_in_the_data_module(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.KT_DIR,
            "    @SerialName(\"recipient_device_ids\") val recipientDeviceIds: List<String> = emptyList(),",
            "    @SerialName(\"recipient_device_ids\") val recipientDeviceIds: List<String> = emptyList(),\n"
            "    fun welcomeForDevice(d: String): String = d",
        )
        self.assert_fails_with(root, "gained a per-device Welcome lookup")

    def test_38_f5_requires_the_skipped_arm(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.KT_COORD).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if "!targetedToThisDevice) return@withContext" in line)
        del lines[idx]
        self.write_rel(root, gate.KT_COORD, "\n".join(lines))
        self.assert_fails_with(root, "lost the `Skipped` arm")

    def test_39_f5_requires_the_epoch_equality_binding(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.RS_LIFE,
            "|| staged.group_context().epoch().as_u64() != accepted_epoch",
            "|| false",
        )
        self.assert_fails_with(root, "no longer requires the staged Welcome's epoch")

    # --- F6: overreach ---

    def test_40_f6_rejects_a_deferred_delivery_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "The Welcome is delivered only after the commit.\n\n## 7. References")
        self.assert_fails_with(root, "claims the DS defers Welcome delivery")

    def test_41_f6_rejects_a_ds_push_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "The server addresses the invitee directly.\n\n## 7. References")
        self.assert_fails_with(root, "claims the DS addresses an invitee")

    def test_42_f6_rejects_a_closed_claim(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "## 7. References", "P04-015 is now closed and complete.\n\n## 7. References")
        self.assert_fails_with(root, "claims P04-015 is closed")

    def test_43_f6_rejects_the_strongest_reading(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "## 7. References",
            "This ensures that a new leaf cannot be left with an invalid group.\n\n## 7. References",
        )
        self.assert_fails_with(root, "claims the strongest reading")

    def test_44_f6_allows_a_negated_sentence(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC, "## 7. References",
            "The delivery service never addresses the invitee directly, because no pointer exists.\n\n## 7. References",
        )
        self.assert_clean(root)

    # --- F7: registration and layers ---

    def test_45_f7_requires_the_baseline_row(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.BASELINE).read_text(encoding="utf-8").split("\n")
        lines = [line for line in lines if not line.startswith(f"| `python3 {gate.GATE}` |")]
        self.write_rel(root, gate.BASELINE, "\n".join(lines))
        self.assert_fails_with(root, "is not registered as an exit-0 entry point")

    def test_46_f7_requires_the_row_to_name_the_box_and_page(self) -> None:
        root = self.stage_tree()
        lines = (root / gate.BASELINE).read_text(encoding="utf-8").split("\n")
        idx = next(i for i, line in enumerate(lines) if line.startswith(f"| `python3 {gate.GATE}` |"))
        lines[idx] = line = lines[idx].replace(f"`{gate.DOC}`", "`docs/security/other.md`")
        self.write_rel(root, gate.BASELINE, "\n".join(lines))
        self.assert_fails_with(root, "must name both")

    def test_47_f7_requires_a_layer_section(self) -> None:
        root = self.stage_tree()
        self.replace_once(root, gate.DOC, "**Layer status.**", "Layer stuff.")
        self.assert_fails_with(root, "missing `**Layer status.**`")

    def test_48_f7_requires_every_layer_verdict(self) -> None:
        root = self.stage_tree()
        self.replace_once(
            root, gate.DOC,
            "- `device`: not attempted — nothing exercises an invitee receiving a redacted Welcome against a live project.\n",
            "",
        )
        self.assert_fails_with(root, "no verdict for `device`")

    def test_49_f3_rejects_a_second_page_anchor_in_the_roadmap(self) -> None:
        """A path repeated elsewhere in the roadmap is not an anchor a mutation can edit alone."""
        root = self.stage_tree()
        path = root / gate.ROADMAP
        text = path.read_text(encoding="utf-8")
        self.assertEqual(text.count(f"Evidence page `{gate.DOC}`"), 1)
        self.write_rel(
            root, gate.ROADMAP,
            text.replace("## 6. Change and blocker log",
                         f"| 2026-11-17 | X | Evidence page `{gate.DOC}` duplicated | y | z |\n\n"
                         "## 6. Change and blocker log", 1),
        )
        self.assert_fails_with(root, "anchors; the note must be the only one a mutation can edit")



if __name__ == "__main__":
    unittest.main()
