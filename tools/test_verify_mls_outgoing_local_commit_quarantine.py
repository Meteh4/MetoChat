"""Mutation tests for the instance-local outgoing uncertainty checks."""
import importlib.util
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("gate", ROOT / "tools/p04-outgoing-local-commit-check.py")
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)


class GuardTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        for name in [gate.SENDER, gate.REPOSITORY]:
            path = self.root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text((ROOT / name).read_text())

    def mutate(self, path, old, new):
        path = self.root / path
        text = path.read_text()
        self.assertEqual(text.count(old), 1)
        path.write_text(text.replace(old, new))
        self.assertTrue(gate.check(self.root))

    def test_tree(self):
        self.assertEqual([], gate.check(self.root))

    def test_arm(self):
        self.mutate(gate.SENDER, "uncertainOutgoingCommit = true", "uncertainOutgoingCommit = false")

    def test_discard(self):
        self.mutate(gate.SENDER, "candidateNeedsDiscard = false\n            val commitResult", "candidateNeedsDiscard = true\n            val commitResult")

    def test_prepare_block(self):
        self.mutate(gate.SENDER, "return@withLock MlsOutgoingCommitResult.LocalCommitUnknown", "return@withLock MlsOutgoingCommitResult.Refused")

    def test_pending_handoff(self):
        self.mutate(gate.SENDER, "pending[clientMessageId] = waiting\n                        uncertainOutgoingCommit = false", "uncertainOutgoingCommit = false\n                        pending[clientMessageId] = waiting")

    def test_non_applied(self):
        self.mutate(gate.SENDER, "is MlsAtomicCommitResult.Replayed -> {", "is MlsAtomicCommitResult.Replayed -> {\n                        discardCandidate(candidate.operationId)")

    def test_submit(self):
        self.mutate(gate.SENDER, "if (uncertainOutgoingCommit) {\n            throw MessagePreparationException", "if (false) {\n            throw MessagePreparationException")

    def test_delivery_admission(self):
        self.mutate(gate.REPOSITORY, "if (mlsOutgoing?.isLocalCommitUncertain() == true) return", "if (false) return")

    def test_no_stale_precommit_write(self):
        self.mutate(gate.REPOSITORY, "if (!useMls) persist(store, clientId)", "persist(store, clientId)")

    def test_repository(self):
        self.mutate(gate.REPOSITORY, "MlsOutgoingCommitResult.LocalCommitUnknown -> {", "MlsOutgoingCommitResult.LocalCommitUnknown -> {\n                            fail(store, clientId, MessageError.EncryptionFailed)")


if __name__ == "__main__":
    unittest.main()
