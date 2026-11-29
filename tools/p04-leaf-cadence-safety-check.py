#!/usr/bin/env python3
"""Structural regression checks; not Kotlin execution or a completeness/atomicity proof."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent.parent
BASE = ROOT / 'core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee'
COPY = ROOT / 'feature/profile/impl/src/commonMain/composeResources/values/strings.xml'


def findings(leaf: str, cadence: str, copy: str) -> list[str]:
    errors = []
    required = {
        'bounded ledger hint': 'mayBeTruncated = read.dto.conversations.size >= MAX_TRACKED_CONVERSATIONS',
        'duplicate ledger validation': 'conversations.map { it.conversationId }.toSet().size == conversations.size',
        'row read validation': 'decoded.ownerId == owner && decoded.deviceId == deviceId && decoded.isValid()',
        'reach validation': 'decoded.ownerId != owner || !decoded.isValid()',
        'nonnegative counters': 'it.processedMessages in 0..MAX_COUNT && it.refusedMessages in 0..MAX_COUNT',
    }
    for label, token in required.items():
        if token not in leaf:
            errors.append(f'leaf: missing {label}')
    sections = [('write', 'metadata.put(', 12), ('observation', 'metadata.observeByPrefix(', 8), ('read', 'metadata.get(', 8)]
    for label, start, indent in sections:
        if start not in leaf:
            errors.append(f'leaf: missing {label}')
            continue
        section = leaf.split(start, 1)[1].split('catch (_: Exception)', 1)[0]
        token = f'catch (cancelled: CancellationException) {{\n{" " * indent}    throw cancelled'
        if token not in section:
            errors.append(f'leaf: {label} does not propagate cancellation')
    cadence_tokens = {
        'unavailable schedule snapshot': 'val scheduled = schedules.schedules(deviceId) ?: return@withLock',
        'snapshot use': 'val state = scheduleByConversation[conversationId]',
        'partial immediate result': '!record.mayBeTruncated && record.conversations.none { it.joinedEpoch <= 0L }',
        'partial recovery refusal': 'ledger.record == null || ledger.record.mayBeTruncated ||',
        'unknown join recovery refusal': 'ledger.record.conversations.any { it.joinedEpoch <= 0L }',
    }
    for label, token in cadence_tokens.items():
        if token not in cadence:
            errors.append(f'cadence: missing {label}')
    try:
        strings = {item.attrib.get('name'): ''.join(item.itertext()) for item in ET.fromstring(copy).findall('string')}
        for key in ('profile_devices_security_self_update_hint', 'profile_devices_security_self_update_queued',
                    'profile_devices_mls_recovery_body', 'profile_devices_mls_recovery_none',
                    'profile_devices_mls_recovery_empty'):
            if 'local list may omit groups' not in strings.get(key, '').lower():
                errors.append(f'copy: {key} omits the incomplete-list caveat')
    except ET.ParseError:
        errors.append('copy: invalid XML')
    return errors


def main() -> int:
    errors = findings((BASE / 'MlsLeafProcessingStore.kt').read_text(), (BASE / 'MlsSelfUpdateCadenceCoordinator.kt').read_text(), COPY.read_text())
    for error in errors:
        print('FAIL:', error)
    if errors:
        return 1
    print('PASS: leaf validation/cancellation and bounded-candidate cadence structural checks')
    return 0


if __name__ == '__main__':
    sys.exit(main())
