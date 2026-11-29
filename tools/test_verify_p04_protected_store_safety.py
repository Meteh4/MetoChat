"""Mutation checks for the limited protected-store structural gate."""
import importlib.util
from pathlib import Path
import unittest

p = Path(__file__).with_name('p04-protected-store-safety-check.py')
spec = importlib.util.spec_from_file_location('store_gate', p)
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)


class StoreGateTest(unittest.TestCase):
    def setUp(self):
        self.fork = (gate.BASE / 'MlsForkSuspicionStore.kt').read_text()
        self.cadence = (gate.BASE / 'MlsSelfUpdateCadenceStore.kt').read_text()

    def test_baseline(self):
        self.assertEqual([], gate.findings(self.fork, self.cadence))

    def test_each_store_read_and_write_cancellation_is_guarded(self):
        for field in ('fork', 'cadence'):
            for indent in (8, 12):
                with self.subTest(store=field, indent=indent):
                    text = getattr(self, field)
                    original = f'catch (cancelled: CancellationException) {{\n{" " * indent}throw cancelled\n{" " * (indent - 4)}}} catch (_: Exception)'
                    self.assertIn(original, text)
                    mutated = text.replace(original, 'catch (_: Exception)', 1)
                    self.assertTrue(gate.findings(mutated if field == 'fork' else self.fork, mutated if field == 'cadence' else self.cadence))

    def test_retention_and_duplicate_guards_are_checked(self):
        for token in ('it.conversationId != conversationId && it.immediate && it.conversationId !in retained',
                      'decoded.conversations.map { it.conversationId }.toSet().size == decoded.conversations.size',
                      'decoded.forkIncidents.map { it.conversationId to it.epoch }.toSet().size == decoded.forkIncidents.size'):
            with self.subTest(guard=token):
                self.assertIn(token, self.cadence)
                self.assertTrue(gate.findings(self.fork, self.cadence.replace(token, 'true', 1)))

    def test_write_wipe_is_checked(self):
        for field in ('fork', 'cadence'):
            text = getattr(self, field)
            token = 'finally {\n            material.wipe()'
            self.assertIn(token, text)
            mutated = text.replace(token, 'finally {\n            Unit', 1)
            self.assertTrue(gate.findings(mutated if field == 'fork' else self.fork, mutated if field == 'cadence' else self.cadence))


if __name__ == '__main__':
    unittest.main()
