"""Offline guard tests; no Supabase CLI, credentials or database is used."""

import importlib.util
from pathlib import Path
import unittest
from unittest.mock import patch

SCRIPT = Path(__file__).with_name("deploy-mls-recovery-migrations.py")
spec = importlib.util.spec_from_file_location("mls_recovery_deploy", SCRIPT)
assert spec is not None and spec.loader is not None
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class RecoveryMigrationGuardTest(unittest.TestCase):
    def plan(self, pending=(), **changes):
        plan = {
            "target": {"kind": "linked", "project_ref": module.PROJECT_REF, "environment": "production"},
            "dryRun": True,
            "upToDate": not pending,
            "migrations": list(pending),
            "seeds": [],
            "roles": [],
        }
        plan.update(changes)
        return plan

    def test_exact_suffix_or_already_applied_only(self):
        for index in range(len(module.MIGRATIONS)):
            pending = module.MIGRATIONS[index:]
            self.assertEqual(pending, module.verify_plan(self.plan(pending), dry_run=True))
        self.assertEqual((), module.verify_plan(self.plan(), dry_run=True))

    def test_wrong_target_or_unexpected_writes_fail_closed(self):
        cases = [
            self.plan(module.MIGRATIONS, target={"kind": "local"}),
            self.plan(module.MIGRATIONS, target={"kind": "linked", "project_ref": "other-project"}),
            self.plan(module.MIGRATIONS, migrations=list(reversed(module.MIGRATIONS))),
            self.plan(module.MIGRATIONS, migrations=["20270118120000_extra.sql"]),
            self.plan(module.MIGRATIONS, migrations=[module.MIGRATIONS[0], module.MIGRATIONS[2]]),
            self.plan(module.MIGRATIONS, seeds=["supabase/seed.sql"]),
            self.plan(module.MIGRATIONS, roles=["supabase/roles.sql"]),
            self.plan(module.MIGRATIONS, upToDate=True),
            self.plan(module.MIGRATIONS, dryRun=False),
            self.plan(module.MIGRATIONS, migrations=None),
        ]
        for case in cases:
            with self.subTest(case=case), self.assertRaises(module.Refused):
                module.verify_plan(case, dry_run=True)

    def test_explicit_target_no_vault_and_no_mutation_in_preflight(self):
        completed = type("Result", (), {"returncode": 0, "stdout": "{}"})()
        with patch.object(module.subprocess, "run", return_value=completed) as invoke:
            module.cli_push(dry_run=True)
        command = invoke.call_args.args[0]
        self.assertIn("--remote=" + module.PROJECT_REF, command)
        self.assertIn("--skip-vault", command)
        self.assertIn("--dry-run", command)
        self.assertNotIn("--yes", command)

    def test_apply_only_after_approved_dry_run_and_checks_result(self):
        pending = module.MIGRATIONS[1:]
        cli = [self.plan(pending), self.plan(pending, dryRun=False), self.plan()]
        with patch.object(module.shutil, "which", return_value="supabase"), patch.object(
            module, "ensure_supported_cli",
        ), patch.object(module, "cli_push", side_effect=cli) as invoke:
            with patch("sys.argv", [str(SCRIPT), "--apply"]):
                self.assertEqual(0, module.main())
        self.assertEqual([True, False, True],
                         [entry.kwargs["dry_run"] for entry in invoke.call_args_list])

    def test_unexpected_migration_never_reaches_apply(self):
        with patch.object(module.shutil, "which", return_value="supabase"), patch.object(
            module, "ensure_supported_cli",
        ), patch.object(module, "cli_push", return_value=self.plan(["20270118120000_extra.sql"])) as invoke:
            with patch("sys.argv", [str(SCRIPT), "--apply"]):
                with self.assertRaises(module.Refused):
                    module.main()
        self.assertEqual(1, invoke.call_count)

    def test_old_cli_fails_before_any_remote_call(self):
        version = type("Result", (), {"returncode": 0, "stdout": "2.67.1"})()
        with patch.object(module.shutil, "which", return_value="supabase"), patch.object(
            module.subprocess, "run", return_value=version,
        ) as invoke:
            with patch("sys.argv", [str(SCRIPT), "--apply"]):
                with self.assertRaisesRegex(module.Refused, "CLI 2.67.1"):
                    module.main()
        self.assertEqual(["supabase", "--version"], invoke.call_args.args[0])
        self.assertEqual(1, invoke.call_count)

    def test_v3_cli_version_accepted(self):
        version = type("Result", (), {"returncode": 0, "stdout": "supabase 3.0.0"})()
        with patch.object(module.subprocess, "run", return_value=version):
            module.ensure_supported_cli()

    def test_cli_failure_reports_safe_stage_without_leaking_secrets(self):
        completed = type("Result", (), {
            "returncode": 1, "stdout": "",
            "stderr": "unknown flag: --skip-vault for postgresql://user:SECRET@database.example",
        })()
        with patch.object(module.subprocess, "run", return_value=completed):
            with self.assertRaises(module.Refused) as caught:
                module.cli_push(dry_run=True)
            self.assertIn("preflight", str(caught.exception))
            self.assertIn("No writes", str(caught.exception))
            self.assertNotIn("SECRET", str(caught.exception))
            with self.assertRaises(module.Refused) as caught:
                module.cli_push(dry_run=False, stage="apply")
            self.assertIn("apply may have succeeded", str(caught.exception))
            self.assertNotIn("SECRET", str(caught.exception))


if __name__ == "__main__":
    unittest.main()
