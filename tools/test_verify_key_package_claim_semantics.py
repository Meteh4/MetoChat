"""The KeyPackage claim-semantics ratchet must be able to fail, and must fail on exactly what it claims to check.

Each case doctores a real migration (the mailbox file) rather than inventing SQL, so a drift that passes here would
mean the checker stopped reading the thing it is supposed to read.
"""

import importlib.util
import re
import unittest
from pathlib import Path

MODULE = Path(__file__).with_name("verify-key-package-claim-semantics.py")
SPEC_LOADER = importlib.util.spec_from_file_location("verify_key_package_claim_semantics", MODULE)
assert SPEC_LOADER is not None and SPEC_LOADER.loader is not None
ratchet = importlib.util.module_from_spec(SPEC_LOADER)
SPEC_LOADER.loader.exec_module(ratchet)

ROOT = Path(__file__).resolve().parents[1]
MAILBOX = ROOT / "supabase" / "migrations" / "20261114143539_mls_key_package_mailbox.sql"
ERRCODES = ROOT / "supabase" / "migrations" / "20270118130400_mls_refusal_errcodes.sql"
CLAIM_FLOOR = ROOT / "supabase" / "migrations" / "20270118130500_mls_key_package_claim_floor.sql"
CLAIM_GUARD = "       and p.key_package = p_key_package\n       and p.claimed_at is null\n"


class KeyPackageClaimSemanticsTest(unittest.TestCase):
    def setUp(self):
        self.sql = MAILBOX.read_text(encoding="utf-8")
        # The mailbox migration alone does not contain the commit-path claim, so `files` stays a single-file set and
        # every finding below is attributable to the edit made in the test.
        self.files = [(MAILBOX.name, self.sql)]

    def findings_for(self, doctored: str) -> list[str]:
        return ratchet.evaluate([(MAILBOX.name, doctored)])

    # --- R9: a refusal has to arrive as a code ---------------------------------

    def test_a_coded_raise_in_the_deployed_definition_is_clean(self):
        sql = ERRCODES.read_text(encoding="utf-8")
        self.assertEqual([f for f in ratchet.evaluate([(ERRCODES.name, sql)]) if "R9" in f], [])

    def test_a_raise_that_hides_its_state_in_the_message_is_reported(self):
        sql = ERRCODES.read_text(encoding="utf-8")
        # A string unique to one function, so the finding can be attributed rather than merely counted.
        doctored = sql.replace(
            "raise exception 'EE020 ciphersuite_unsupported' using errcode = 'EE020';",
            "raise exception 'EE020 ciphersuite_unsupported';",
            1,
        )
        self.assertNotEqual(doctored, sql, "the sample raise no longer matches; R9's test would be vacuous")
        found = [f for f in ratchet.evaluate([(ERRCODES.name, doctored)]) if "R9" in f]
        self.assertTrue(found, "R9 stayed silent while a coded refusal lost its ERRCODE clause")
        self.assertIn("register_mls_device", found[0])

    def test_r9_ignores_superseded_migrations_that_were_never_wrong(self):
        # The registration file raised 8 refusals as prose before P03-093. Its text is immutable and the
        # migration still applies in history, so a rule that read every file would cry at all 13 forever —
        # the R8 lesson. R9 must therefore pass over the older file on its own.
        older = ROOT / "supabase" / "migrations" / "20270118123900_mls_device_registration.sql"
        old_text, new_text = older.read_text(encoding="utf-8"), ERRCODES.read_text(encoding="utf-8")
        self.assertEqual([f for f in ratchet.evaluate([(older.name, old_text), (ERRCODES.name, new_text)])
                          if "R9" in f], [], "the superseded prose raised findings despite P03-093 fixing them")
        # …and the scope is what silenced them: alone, the older file is the latest definition it knows about.
        self.assertTrue([f for f in ratchet.evaluate([(older.name, old_text)]) if "R9" in f],
                        "R9 is silent even on an un-fixed definition, so it would never fire")

    # --- R10: the standalone claim has to bound itself -------------------------

    def test_the_shipped_claim_floor_satisfies_r10(self):
        sql = CLAIM_FLOOR.read_text(encoding="utf-8")
        self.assertEqual([f for f in ratchet.evaluate([(CLAIM_FLOOR.name, sql)]) if "R10" in f], [])

    def test_an_unbounded_claim_is_reported(self):
        sql = CLAIM_FLOOR.read_text(encoding="utf-8")
        doctored = sql.replace("       ) > 10\n", "", 1)
        self.assertNotEqual(doctored, sql, "the floor block moved; R10's test would be vacuous")
        found = [f for f in ratchet.evaluate([(CLAIM_FLOOR.name, doctored)]) if "R10" in f]
        self.assertTrue(found, "R10 stayed silent while the claim RPC lost its drain floor")
        self.assertIn("no stock floor", found[0])

    def test_a_floor_folded_into_the_generic_refusal_is_reported(self):
        sql = CLAIM_FLOOR.read_text(encoding="utf-8")
        doctored = sql.replace(
            "raise exception 'key_package_claim_quota_exceeded' using errcode = 'EE027';",
            "-- attribution dropped in this variant",
            1,
        )
        self.assertNotEqual(doctored, sql, "the EE027 raise moved; the test would be vacuous")
        found = [f for f in ratchet.evaluate([(CLAIM_FLOOR.name, doctored)]) if "R10" in f]
        self.assertTrue(found, "a floor nobody can tell apart from an exhausted mailbox is still unattributed")
        self.assertIn("EE024", found[0])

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
        # Filtered to the rule under test. On a mailbox-only file set R10 reports an unbounded claim, which is
        # true of that set: the floor arrives in a later migration. Swallowing it here would hide the fact that
        # this test is about commented-out SQL not being read as a restore.
        self.assertEqual([f for f in findings if "lease" in f or "restore" in f], [])

    def test_the_rule_count_matches_the_measured_sites(self):
        sites = sum(len(ratchet.CLAIM_ASSIGN.findall(ratchet.strip_comments(t))) for _, t in
                    ratchet.load_repository_files())
        # 6 since P04-014: `20270118131700_mls_group_commit_sequence.sql` redefines accept_mls_group_commit, so
        # the same single conditional UPDATE appears in one more definition (after `20270118130500` added the
        # standalone claim). The count is a measurement of the tree, not a constant to protect.
        self.assertEqual(sites, 6, "claim sites changed; re-measure before trusting the ratchet's pass")

    MIGRATION_WITH_LIFETIME = (
        "alter table public.mls_key_packages\n"
        "    add column if not exists expires_at timestamptz not null default (now() + interval '28 days');\n"
    )

    def test_a_history_without_the_lifetime_column_is_not_judged_for_it(self):
        # The mailbox migration predates `expires_at`. R8 must stay silent there, or a checker would report on a
        # snapshot that was never wrong.
        self.assertEqual([f for f in self.findings_for(self.sql) if "R8" in f], [])

    def test_the_lifetime_column_marker_is_read_from_the_history_itself(self):
        self.assertIn("add column if not exists expires_at", self.MIGRATION_WITH_LIFETIME)
        self.assertNotIn("expires_at", self.sql)

    # --- R6/R7/R8: rules about what a function DOES are read off the LAST definition, because a migration
    # file cannot be edited after the fact. These cases prove each rule is wired to live text, not decoration.

    def setUpLatest(self):
        self.definitions = ratchet.latest_definitions(ratchet.load_repository_files())
        self.publish = self.definitions["publish_mls_key_package"][1]

    def test_the_publish_gate_is_what_the_rules_assume(self):
        self.setUpLatest()
        gate = re.search(r"lifecycle\s+in\s*\(([^)]*)\)", self.publish, re.I)
        self.assertIsNotNone(gate, "the publish RPC lost its device-lifecycle gate; re-read P03-015")
        self.assertEqual([s.strip().strip("'") for s in gate.group(1).split(",")], ["pending_approval", "active"])

    def test_an_account_named_by_the_caller_is_caught(self):
        self.setUpLatest()
        findings = ratchet.evaluate([("9_publish.sql", self.publish.replace("values (me,", "values (p_account_id,"))])
        self.assertTrue(any("R6" in f for f in findings), findings)

    def test_a_terminal_lifecycle_state_in_the_gate_is_caught(self):
        self.setUpLatest()
        findings = ratchet.evaluate(
            [("9_publish.sql", self.publish.replace("in ('pending_approval', 'active')",
                                                     "in ('pending_approval', 'active', 'revoked')"))]
        )
        self.assertTrue(any("R7" in f for f in findings), findings)

    def test_offer_and_claim_lifetime_drift_is_caught(self):
        self.setUpLatest()
        offer = self.definitions["get_mls_key_packages"][1]
        claim = self.definitions["claim_mls_key_package"][1]
        self.assertIn("expires_at + interval '1 hour' > now()", offer)
        # Constructed as a *different window* rather than by deleting a line: since P03-023 the claim repeats the
        # lifetime expression for its stock floor, so removing one occurrence would leave a matching predicate and
        # R8 would be right to stay silent. Drift means the two sides share no expression.
        stripped = re.sub(r"expires_at \+ interval '1 hour' > now\(\)",
                          "expires_at + interval '30 minutes' > now()", claim)
        self.assertNotEqual(stripped, claim)
        self.assertIn("30 minutes", stripped)
        findings = ratchet.evaluate([("0_alter.sql", self.MIGRATION_WITH_LIFETIME), ("1_get.sql", offer),
                                     ("2_claim.sql", stripped)])
        self.assertTrue(any("R8 drift" in f for f in findings), findings)

    def test_lifetime_filter_removed_from_both_sides_is_still_a_finding(self):
        self.setUpLatest()
        # Every occurrence, not the first: the claim carries the lifetime predicate once for the claim itself and
        # again inside the P03-023 floor count, and "neither side gates" has to mean literally neither.
        strip = re.compile(r"\s*and\s+\w+\.expires_at \+ interval '1 hour' > now\(\)")
        findings = ratchet.evaluate([
            ("0_alter.sql", self.MIGRATION_WITH_LIFETIME),
            ("1_get.sql", strip.sub("", self.definitions["get_mls_key_packages"][1])),
            ("2_claim.sql", strip.sub("", self.definitions["claim_mls_key_package"][1])),
        ])
        self.assertTrue(any("neither the mailbox offer nor the claim gates" in f for f in findings), findings)


if __name__ == "__main__":
    unittest.main(verbosity=2)
