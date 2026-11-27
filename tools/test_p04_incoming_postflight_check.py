import importlib.util
from pathlib import Path
import unittest

p = Path(__file__).with_name('p04-incoming-postflight-check.py')
spec = importlib.util.spec_from_file_location('incoming_guard', p)
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)


class IncomingPostflightCheckTest(unittest.TestCase):
    def setUp(self):
        self.text = gate.SOURCE.read_text()

    def test_baseline(self):
        self.assertEqual([], gate.findings(self.text))

    def test_each_caller_must_recheck_after_the_immediate_update(self):
        token = 'return incomingPostflight(ownerId, deviceId, conversationId)'
        self.assertEqual(2, self.text.count(token))
        for occurrence in (0, 1):
            start = -1
            for _ in range(occurrence + 1):
                start = self.text.index(token, start + 1)
            mutated = self.text[:start] + 'return true' + self.text[start + len(token):]
            self.assertTrue(gate.findings(mutated))

    def test_initial_identity_and_shared_verdict_checks_are_required(self):
        tokens = ('suspendRunCatching { incomingIdentityMatches(ownerId, deviceId) }.getOrNull()',
                  'sameIdentity && forkVerdictIsClear(accountId, deviceId, conversationId)')
        for token in tokens:
            self.assertIn(token, self.text)
            self.assertTrue(gate.findings(self.text.replace(token, 'true', 1)))

    def test_preflight_is_not_optional(self):
        for token in ('if (!incomingPostflight(ownerId, deviceId, conversationId)) return false',
                      'if (!synchronized || !incomingPostflight(ownerId, deviceId, conversationId)) return false'):
            self.assertIn(token, self.text)
            self.assertTrue(gate.findings(self.text.replace(token, 'if (false) return false', 1)))


if __name__ == '__main__':
    unittest.main()
