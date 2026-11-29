"""Mutation tests for a narrow source-shape check, not executable Kotlin tests."""
import importlib.util
from pathlib import Path
import unittest

p = Path(__file__).with_name('p04-leaf-cadence-safety-check.py')
spec = importlib.util.spec_from_file_location('leaf_cadence_gate', p)
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)


class LeafCadenceSafetyTest(unittest.TestCase):
    def setUp(self):
        self.leaf = (gate.BASE / 'MlsLeafProcessingStore.kt').read_text()
        self.cadence = (gate.BASE / 'MlsSelfUpdateCadenceCoordinator.kt').read_text()
        self.copy = gate.COPY.read_text()

    def test_baseline(self):
        self.assertEqual([], gate.findings(self.leaf, self.cadence, self.copy))

    def test_ledger_guards_are_measured(self):
        tokens = ('mayBeTruncated = read.dto.conversations.size >= MAX_TRACKED_CONVERSATIONS',
                  'conversations.map { it.conversationId }.toSet().size == conversations.size',
                  'decoded.ownerId == owner && decoded.deviceId == deviceId && decoded.isValid()',
                  'decoded.ownerId != owner || !decoded.isValid()',
                  'it.processedMessages in 0..MAX_COUNT && it.refusedMessages in 0..MAX_COUNT')
        for token in tokens:
            with self.subTest(token=token):
                self.assertIn(token, self.leaf)
                self.assertTrue(gate.findings(self.leaf.replace(token, 'true', 1), self.cadence, self.copy))

    def test_cancellation_guard_at_each_io_point(self):
        for start in ('metadata.put(', 'metadata.observeByPrefix(', 'metadata.get('):
            with self.subTest(start=start):
                before, after = self.leaf.split(start, 1)
                original = 'catch (cancelled: CancellationException)'
                self.assertIn(original, after)
                self.assertTrue(gate.findings(before + start + after.replace(original, 'catch (_: Exception)', 1), self.cadence, self.copy))

    def test_candidate_scan_and_unavailable_snapshot_guards(self):
        for token in ('val scheduled = schedules.schedules(deviceId) ?: return@withLock',
                      'val state = scheduleByConversation[conversationId]',
                      '!record.mayBeTruncated && record.conversations.none { it.joinedEpoch <= 0L }',
                      'ledger.record == null || ledger.record.mayBeTruncated ||',
                      'ledger.record.conversations.any { it.joinedEpoch <= 0L }'):
            with self.subTest(token=token):
                self.assertIn(token, self.cadence)
                self.assertTrue(gate.findings(self.leaf, self.cadence.replace(token, 'true', 1), self.copy))

    def test_copy_caveat_is_held_per_message(self):
        for key in ('profile_devices_security_self_update_hint', 'profile_devices_security_self_update_queued',
                    'profile_devices_mls_recovery_body', 'profile_devices_mls_recovery_none',
                    'profile_devices_mls_recovery_empty'):
            import re
            pattern = rf'(<string name="{key}">)(.*?)(</string>)'
            match = re.search(pattern, self.copy)
            self.assertIsNotNone(match)
            changed = match.group(2).replace('The local list may omit groups', 'Everything is covered')
            self.assertNotEqual(changed, match.group(2))
            mutated = self.copy[:match.start(2)] + changed + self.copy[match.end(2):]
            self.assertTrue(gate.findings(self.leaf, self.cadence, mutated))


if __name__ == '__main__':
    unittest.main()
