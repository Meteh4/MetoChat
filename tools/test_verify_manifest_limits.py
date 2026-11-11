"""The manifest-limits checker must be able to fail, and must fail on the things it claims to check."""

import importlib.util
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-manifest-limits.py")
SPEC_LOADER = importlib.util.spec_from_file_location("verify_manifest_limits", MODULE)
assert SPEC_LOADER is not None and SPEC_LOADER.loader is not None
limits = importlib.util.module_from_spec(SPEC_LOADER)
SPEC_LOADER.loader.exec_module(limits)


class ManifestLimitsTest(unittest.TestCase):
    def setUp(self):
        self.constants = limits.constants()
        self.spec = limits.SPEC.read_text(encoding="utf-8")

    def test_repository_spec_matches_the_code(self):
        self.assertEqual(limits.check(self.spec, self.constants), [])

    def test_a_wrong_chunk_count_bound_is_caught(self):
        doctored = self.spec.replace("| **`MAX_CHUNK_COUNT`** | **800**", "| **`MAX_CHUNK_COUNT`** | **801**")
        self.assertNotEqual(doctored, self.spec)
        findings = limits.check(doctored, self.constants)
        self.assertTrue(any("MAX_CHUNK_COUNT" in f for f in findings), findings)

    def test_a_missing_row_is_caught(self):
        doctored = self.spec.replace("| **`MAX_CHUNK_COUNT`** |", "| ~~removed~~ |", 1)
        findings = limits.check(doctored, self.constants)
        self.assertTrue(any("row missing" in f for f in findings), findings)

    def test_a_silent_overflow_is_caught(self):
        # The spec must state the 208-byte overflow at the default chunk size; MessageLimits says it,
        # and a spec that omits it lets an implementation use one ceiling number for all chunk sizes.
        doctored = self.spec.replace("208", "").replace("** B over**", "")
        findings = limits.check(doctored, self.constants)
        self.assertTrue(any("208" in f for f in findings), findings)

    def test_the_derived_numbers_are_the_documented_ones(self):
        c = self.constants
        self.assertEqual(c["plain_ceiling"] // c["min_chunk"], 800)
        self.assertEqual(limits.chunk_count(c["plain_ceiling"], c["chunk"]), 13)
        self.assertEqual(limits.sealed_size(c["plain_ceiling"], c["chunk"]) - c["sealed_ceiling"], 208)
        self.assertEqual(limits.sealed_size(c["plain_ceiling"], c["max_chunk"]) - c["sealed_ceiling"], 64)
        self.assertEqual(c["sealed_ceiling"] - 800 * 16, 52_416_000)

    def test_a_manifest_constant_that_drifts_is_caught(self):
        # core/model cannot depend on core/crypto or core/domain, so it carries its own copy of these numbers.
        # This is the gate that makes the copy safe: if the manifest's 800 stops matching the sources, it fails.
        model = dict(limits.model_constants())
        self.assertEqual(model["MAX_CHUNK_COUNT"], 800)
        model["MAX_CHUNK_COUNT"] = 801
        findings = limits.check(self.spec, self.constants, model=model)
        self.assertTrue(any("MAX_CHUNK_COUNT" in f for f in findings), findings)

    def test_the_manifest_and_the_sources_agree_today(self):
        model = limits.model_constants()
        self.assertEqual(model["CHUNK_SIZE_MIN"], self.constants["min_chunk"])
        self.assertEqual(model["CHUNK_SIZE_MAX"], self.constants["max_chunk"])
        self.assertEqual(model["TAG_SIZE"], self.constants["tag"])
        self.assertEqual(model["MAX_SEALED_BYTES"], self.constants["sealed_ceiling"])
        self.assertEqual(model["MAX_PLAIN_BYTES"], self.constants["plain_ceiling"])
        self.assertEqual(model["MAX_CHUNK_COUNT"], self.constants["plain_ceiling"] // self.constants["min_chunk"])

    def test_a_stated_but_unenforced_bound_is_caught(self):
        # A limit declared and not enforced is a comment. The refusal has to live in the same object.
        source = limits.MODEL.read_text(encoding="utf-8")
        doctored = source.replace("chunkCount > MAX_CHUNK_COUNT", "chunkCount > 1_000_000_000")
        self.assertNotEqual(doctored, source)
        findings = limits.check(self.spec, self.constants, model_source=doctored)
        self.assertTrue(any("does not enforce" in f for f in findings), findings)

    def test_an_empty_file_is_one_chunk(self):
        self.assertEqual(limits.chunk_count(0, self.constants["chunk"]), 1)


if __name__ == "__main__":
    unittest.main()
