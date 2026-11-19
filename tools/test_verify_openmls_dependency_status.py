#!/usr/bin/env python3
"""Mutation suite for `tools/verify-openmls-dependency-status.py` (P04-055).

The gate closed a box, which makes it a different kind of gate from the ones that hold a box open: a false
PASS here does not just leave a measurement unproven, it ticks a box the tree no longer supports. So the
suite attacks both directions — every finding must fire when its fact is removed, and the tick must be
refused when any of them is.

The tree is staged by copy (the gate reads two build files and two Markdown files), so no test writes to the
repository.
"""

from __future__ import annotations

import importlib.util
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
GATE_PATH = ROOT / "tools" / "verify-openmls-dependency-status.py"


def _load_gate():
    spec = importlib.util.spec_from_file_location("verify_openmls_dependency_status", GATE_PATH)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


gate = _load_gate()


class StagedTree:
    """A throwaway copy of every file the gate reads."""

    def __init__(self) -> None:
        self._dir = tempfile.mkdtemp(prefix="p04-055-")
        self.root = Path(self._dir)
        for rel in (gate.MANIFEST, gate.LOCKFILE, gate.INVENTORY, gate.ROADMAP):
            target = self.root / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / rel, target)

    def replace_once(self, rel: str, old: str, new: str) -> None:
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        if text.count(old) != 1:
            raise AssertionError(f"expected exactly one {old!r} in {rel}, found {text.count(old)}")
        path.write_text(text.replace(old, new, 1), encoding="utf-8")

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


class CleanAndStagingTests(Base):
    def test_01_live_repository_passes(self) -> None:
        self.assertEqual(gate.findings(ROOT), [])

    def test_02_staged_copy_passes(self) -> None:
        self.assert_passes()

    def test_03_ticker_reports_six_figures(self) -> None:
        figures = {
            "pinned exact version": gate.manifest_pin((self.tree.root / gate.MANIFEST).read_text()),
            "resolved": gate.resolved_versions((self.tree.root / gate.LOCKFILE).read_text()).get("openmls"),
            "declared": gate.manifest_crate_count((self.tree.root / gate.MANIFEST).read_text()),
        }
        self.assertEqual(figures["pinned exact version"], gate.RECORDED_VERSION)
        self.assertEqual(figures["resolved"], gate.RECORDED_VERSION)
        self.assertEqual(figures["declared"], len(gate.WORKSPACE_CRATES))


class PinTests(Base):
    def test_10_caret_range_fails(self) -> None:
        self.tree.replace_once(gate.MANIFEST, 'openmls = { version = "=0.9.2"', 'openmls = { version = "0.9.2"')
        self.assert_fails_with("no longer pins openmls with an exact")

    def test_11_version_bump_is_refused(self) -> None:
        self.tree.replace_once(gate.MANIFEST, 'version = "=0.9.2"', 'version = "=0.9.3"')
        self.assert_fails_with("the openmls pin moved to 0.9.3")

    def test_12_lockfile_drift_is_refused(self) -> None:
        self.tree.replace_once(gate.LOCKFILE, 'name = "openmls"\nversion = "0.9.2"', 'name = "openmls"\nversion = "0.9.4"')
        self.assert_fails_with("resolves openmls 0.9.4")

    def test_13_empty_lockfile_is_refused(self) -> None:
        (self.tree.root / gate.LOCKFILE).write_text("", encoding="utf-8")
        self.assert_fails_with("resolves no openmls crate")

    def test_14_missing_manifest_is_refused(self) -> None:
        (self.tree.root / gate.MANIFEST).unlink()
        self.assert_fails_with(f"{gate.MANIFEST} is missing")


class CrateSetTests(Base):
    def test_20_dropped_companion_crate_is_refused(self) -> None:
        self.tree.replace_once(gate.MANIFEST, 'openmls_traits = "=0.6.0"\n', "")
        self.assert_fails_with("no longer declares ['openmls_traits']")

    def test_21_undeclared_crate_missing_from_lockfile_is_refused(self) -> None:
        self.tree.replace_once(gate.LOCKFILE, 'name = "openmls_rust_crypto"\nversion = "0.6.0"', 'name = "openmls_rust_crypto_v2"\nversion = "0.6.0"')
        self.assert_fails_with("openmls_rust_crypto is pinned at 0.6.0")

    def test_22_crate_missing_from_inventory_is_refused(self) -> None:
        self.tree.replace_once(gate.INVENTORY, "| `openmls_basic_credential` | `0.6.0` |", "| `basic_credential_renamed` | `0.6.0` |")
        self.assert_fails_with("has no table row for openmls_basic_credential")

    def test_23_companion_drift_from_its_own_pin_is_refused(self) -> None:
        self.tree.replace_once(gate.LOCKFILE, 'name = "openmls_traits"\nversion = "0.6.0"', 'name = "openmls_traits"\nversion = "0.6.1"')
        self.assert_fails_with("openmls_traits is pinned at 0.6.0")


class RecordTests(Base):
    def test_30_license_dropped_is_refused(self) -> None:
        self.tree.replace_once(gate.INVENTORY, "| `openmls` | `0.9.2` | MIT", "| `openmls` | `0.9.2` | Apache-2.0")
        self.assert_fails_with("no longer records MIT")

    def test_31_each_advisory_is_required(self) -> None:
        for advisory in gate.ADVISORIES:
            with self.subTest(advisory=advisory):
                tree = StagedTree()
                try:
                    tree.replace_once(gate.INVENTORY, advisory, "GHSA-0000-0000-0000")
                    problems = gate.findings(tree.root)
                    self.assertTrue(
                        any(advisory in problem for problem in problems),
                        f"{advisory} removal produced {problems}",
                    )
                finally:
                    tree.cleanup()

    def test_32_patch_level_sentence_is_required(self) -> None:
        self.tree.replace_once(gate.INVENTORY, "patched 0.9.2 for the 0.9 line", "patched at some point")
        self.assert_fails_with("no longer ties the advisory set")

    def test_33_maintenance_date_is_required(self) -> None:
        self.tree.replace_once(gate.INVENTORY, "Repository pushed 2026-11-05", "Repository pushed at some point")
        self.assert_fails_with("no longer records the maintenance observation")

    def test_34_audit_caveat_is_required(self) -> None:
        self.tree.replace_once(gate.INVENTORY, "not tested; this is not mobile acceptance", "tested on mobile")
        self.assert_fails_with("no longer states that upstream CI coverage is not mobile acceptance")


class DirectionTests(Base):
    def test_40_open_box_with_complete_record_fails(self) -> None:
        self.tree.replace_once(gate.ROADMAP, "- [x] **P04-055 [IMPL]**", "- [ ] **P04-055 [IMPL]**")
        self.assert_fails_with("is left open although the pin")

    def test_41_tick_on_a_broken_record_fails(self) -> None:
        self.tree.replace_once(gate.INVENTORY, "| `openmls` | `0.9.2` | MIT", "| `openmls` | `0.9.2` | Apache-2.0")
        problems = gate.findings(self.tree.root)
        self.assertTrue(any("is ticked, but the record no longer matches" in p for p in problems), problems)

    def test_42_missing_box_line_is_refused(self) -> None:
        self.tree.replace_once(gate.ROADMAP, "- [x] **P04-055 [IMPL]**", "- [x] **P04-955 [IMPL]**")
        self.assert_fails_with("has no P04-055 box line")

    def test_43_missing_inventory_is_refused(self) -> None:
        (self.tree.root / gate.INVENTORY).unlink()
        self.assert_fails_with(f"{gate.INVENTORY} is missing")


class CliTests(Base):
    def test_50_report_lists_every_measurement(self) -> None:
        import contextlib
        import io

        buffer = io.StringIO()
        with contextlib.redirect_stdout(buffer):
            code = gate.main.__wrapped__() if hasattr(gate.main, "__wrapped__") else None
        # main() parses argv, so drive it through subprocess-free argv patching instead.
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
        for label in (
            "pinned exact version",
            "resolved openmls version",
            "openmls crates resolved",
            "openmls crates declared",
            "advisories recorded",
            "license",
        ):
            self.assertIn(label, output)


if __name__ == "__main__":
    unittest.main()
