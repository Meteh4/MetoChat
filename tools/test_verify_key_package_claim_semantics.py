"""The KeyPackage claim-semantics ratchet must be able to fail, and must fail on exactly what it claims to check.

Each case doctores a real migration (the mailbox file) rather than inventing SQL, so a drift that passes here would
mean the checker stopped reading the thing it is supposed to read.
"""

import importlib.util
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-key-package-claim-semantics.py")
SPEC_LOADER = importlib.util.spec_from_file_location("verify_key_package_claim_semantics", MODULE)
assert SPEC_LOADER is not None and SPEC_LOADER.loader is not None
ratchet = importlib.util.module_from_spec(SPEC_LOADER)
SPEC_LOADER.loader.exec_module(ratchet)

ROOT = Path(__file__).resolve().parents[1]
MAILBOX = ROOT / "supabase" / "migrations" / "20261114143539_mls_key_package_mailbox.sql"
CLAIM_GUARD = "       and p.key_package = p_key_package\n       and p.claimed_at is null\n"


class KeyPackageClaimSemanticsTest(unittest.TestCase):
    def setUp(self):
        self.sql = MAILBOX.read_text(encoding="utf-8")
        # The mailbox migration alone does not contain the commit-path claim, so `files` stays a single-file set and
        # every finding below is attributable to the edit made in the test.
        self.files = [(MAILBOX.name, self.sql)]

    def findings_for(self, doctored: str) -> list[str]:
        return ratchet.evaluate([(MAILBOX.name, doctored)])

    def test_the_real_repository_passes(self):
        self.assertEqual(ratchet.evaluate(ratchet.load_repository_files()), [])

    def test_the_mailbox_migration_has_the_shape_the_rules_assume(self):
        # Guards the fixtures: if a refactor moves this text, the doctored cases below must stop being meaningful
        # rather than silently testing nothing.
        self.assertEqual(self.sql.count(CLAIM_GUARD), 1)
        self.assertEqual(self.sql.count("set claimed_at = now()"), 1)

    def test_an_un_claim_is_caught(self):
        findings = self.findings_for(self.sql.replace("set claimed_at = now()", "set claimed_at = null"))
        self.assertTrue(any("R1" in f for f in findings), findings)

    def test_a_claim_without_its_single_use_guard_is_caught(self):
        findings = self.findings_for(self.sql.replace(CLAIM_GUARD, "       and p.key_package = p_key_package\n"))
        self.assertTrue(any("R2" in f for f in findings), findings)

    def test_a_silent_zero_row_claim_is_caught(self):
        findings = self.findings_for(self.sql.replace("errcode = 'EE024'", "errcode = 'EE099'"))
        self.assertTrue(any("R3" in f for f in findings), findings)

    def test_smuggling_consumed_state_through_an_insert_is_caught(self):
        findings = self.findings_for(
            self.sql.replace(
                "insert into public.mls_key_packages (user_id, device_id, key_version, ciphersuite, key_package)",
                "insert into public.mls_key_packages (user_id, device_id, key_version, ciphersuite, key_package,"
                " claimed_at)",
            )
        )
        self.assertTrue(any("names `claimed_at`" in f for f in findings), findings)

    def test_a_restore_shaped_function_is_caught(self):
        findings = self.findings_for(
            self.sql
            + "\ncreate or replace function public.release_mls_key_package(p_id uuid)\n"
              "returns void language sql as $$ update public.mls_key_packages set claimed_at = null"
              " where id = p_id $$;\n"
        )
        self.assertTrue(any("lease/restore-shaped" in f for f in findings), findings)
        self.assertTrue(any("R1" in f for f in findings), findings)

    def test_a_history_that_lost_the_claim_path_is_a_finding_not_a_pass(self):
        findings = ratchet.evaluate([("anything.sql", "select 1;\n")])
        self.assertTrue(any("claim path is gone" in f for f in findings), findings)

    def test_a_commented_out_restore_is_not_reported(self):
        findings = self.findings_for(self.sql.replace("set claimed_at = now()",
                                                      "set claimed_at = now() -- set claimed_at = null in review"))
        self.assertEqual(findings, [])

    def test_the_rule_count_matches_the_measured_sites(self):
        sites = sum(len(ratchet.CLAIM_ASSIGN.findall(ratchet.strip_comments(t))) for _, t in
                    ratchet.load_repository_files())
        self.assertEqual(sites, 4, "claim sites changed; re-measure before trusting the ratchet's pass")


if __name__ == "__main__":
    unittest.main(verbosity=2)
