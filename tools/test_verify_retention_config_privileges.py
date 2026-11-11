"""Regression tests for the retention-config privilege ratchet (no database, no network)."""

import importlib.util
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-retention-config-privileges.py")
SPEC = importlib.util.spec_from_file_location("verify_retention_config_privileges", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
gate = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(gate)

CREATE_DENY = (
    'create policy "No direct writes to retention config" on public.retention_config '
    "for all to authenticated using (false) with check (false);\n"
)
BASELINE = (
    "revoke all on public.retention_config from anon;\n"
    "grant select on public.retention_config to authenticated;\n" + CREATE_DENY
)


def compliant(policy: str = CREATE_DENY) -> list[tuple[str, str]]:
    return [
        ("20260101000000_create.sql", "create table public.retention_config (key text primary key);\n"),
        ("20261108120000_retention_job.sql", "revoke all on public.retention_config from anon;\n"
                                            "grant select on public.retention_config to authenticated;\n" + policy),
        ("20270118121900_least_privilege.sql",
         "revoke insert, update, delete, truncate, references, trigger\n"
         "    on public.retention_config\n    from authenticated;\n"
         "revoke all on public.retention_config from anon;\n"
         "grant select on public.retention_config to authenticated;\n"),
    ]


class RepositoryStateTest(unittest.TestCase):
    def test_repository_history_is_select_only_for_authenticated(self):
        state, findings = gate.evaluate(gate.load_repository_files())
        self.assertEqual(findings, [])
        self.assertEqual(state["authenticated"], {"select"})


class RegressionDetectionTest(unittest.TestCase):
    def test_a_later_grant_of_a_write_privilege_is_a_finding(self):
        files = compliant()
        files.append(
            ("20270118122000_oops.sql", "grant update on public.retention_config to authenticated;")
        )
        _, findings = gate.evaluate(files)
        self.assertTrue(findings)
        self.assertTrue(any("write privileges must not return" in f for f in findings))

    def test_grant_all_is_a_finding(self):
        files = compliant()
        files.append(("20270118122000_oops.sql", "grant all on public.retention_config to authenticated;"))
        _, findings = gate.evaluate(files)
        self.assertTrue(any("write privileges must not return" in f for f in findings))

    def test_anon_gaining_anything_is_a_finding(self):
        files = compliant()
        files.append(("20270118122000_oops.sql", "grant select on public.retention_config to anon;"))
        _, findings = gate.evaluate(files)
        self.assertTrue(any("anon holds" in f for f in findings))

    def test_public_write_grant_is_a_finding(self):
        files = compliant()
        files.append(("20270118122000_oops.sql", "grant insert on public.retention_config to public;"))
        _, findings = gate.evaluate(files)
        self.assertTrue(any("PUBLIC holds" in f for f in findings))

    def test_revoking_from_service_role_is_a_finding(self):
        files = compliant()
        files.append(
            ("20270118122000_oops.sql", "revoke update on public.retention_config from service_role;")
        )
        _, findings = gate.evaluate(files)
        self.assertTrue(any("authorized server-side path" in f for f in findings))

    def test_dropping_the_deny_policy_is_a_finding(self):
        files = compliant()
        files.append(
            (
                "20270118122000_oops.sql",
                'drop policy "No direct writes to retention config" on public.retention_config;',
            )
        )
        _, findings = gate.evaluate(files)
        self.assertTrue(any("RLS control was removed" in f for f in findings))

    def test_losing_select_is_a_finding(self):
        files = compliant()
        files.append(("20270118122000_oops.sql", "revoke select on public.retention_config from authenticated;"))
        _, findings = gate.evaluate(files)
        self.assertTrue(any("missing ['select']" in f for f in findings))


class CommentHandlingTest(unittest.TestCase):
    def test_a_commented_grant_is_not_executable(self):
        files = compliant()
        files.append(
            (
                "20270118122000_comment.sql",
                "-- grant update on public.retention_config to authenticated;\n"
                "/* grant delete on public.retention_config to authenticated; */\n"
                "select 1;\n",
            )
        )
        _, findings = gate.evaluate(files)
        self.assertEqual(findings, [])

    def test_a_grant_inside_a_block_comment_is_ignored(self):
        text = gate.strip_comments("/* grant all on public.retention_config to anon; */ select 1;")
        self.assertEqual(gate.STATEMENT.findall(text), [])

    def test_a_comment_marker_inside_a_literal_is_data(self):
        text = gate.strip_comments("select '-- grant update on public.retention_config to anon';")
        self.assertIn("grant update", text)


class NonVacuityTest(unittest.TestCase):
    def test_baseline_without_the_fix_accumulates_write_privileges(self):
        # Supabase's platform default privileges are modelled here: write rights exist because a
        # grant exists. Stripping the least-privilege migration must therefore be visible.
        files = [f for f in compliant() if "least_privilege" not in f[0]]
        files[0] = (
            "20260101000000_create.sql",
            "create table public.retention_config (key text primary key);\n"
            "grant insert, update, delete on public.retention_config to authenticated;\n",
        )
        _, findings = gate.evaluate(files)
        self.assertTrue(any("write privileges must not return" in f for f in findings))

    def test_findings_are_reported_for_a_completely_open_table(self):
        files = [("20260101000000.sql", "grant all on public.retention_config to authenticated, anon;")]
        _, findings = gate.evaluate(files)
        self.assertGreaterEqual(len(findings), 2)


if __name__ == "__main__":
    unittest.main()
