#!/usr/bin/env python3
"""Structural checks of a local preflight, not proof of race-free receive or recovery."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / 'core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt'


def findings(text: str) -> list[str]:
    errors = []
    try:
        join = text.split('suspend fun joinAcceptedEvent(', 1)[1].split('private suspend fun joinAcceptedEventInternal(', 1)[0]
        sync = text.split('override suspend fun synchronizeAcceptedEvents(conversationId: String): Boolean {', 1)[1].split('private suspend fun attemptImmediateSelfUpdate(', 1)[0]
        post = text.split('private suspend fun incomingPostflight(', 1)[1].split('/** Narrow just-before-submit preflight', 1)[0]
    except IndexError:
        return ['missing required method section']
    for name, section in [('join', join), ('catch-up', sync)]:
        attempt = section.find('attemptImmediateSelfUpdate(')
        prior = section.find('incomingPostflight(')
        after = section.find('return incomingPostflight(', attempt + 1)
        if attempt < 0 or prior < 0 or prior > attempt or after < attempt:
            errors.append(f'{name}: missing pre/postflight around immediate update')
        if 'suspendRunCatching { incomingIdentityMatches(ownerId, deviceId) }.getOrNull()' not in section:
            errors.append(f'{name}: missing initial identity check')
    if 'withLifecycleLock {' not in post or 'sameIdentity && forkVerdictIsClear(accountId, deviceId, conversationId)' not in post:
        errors.append('postflight: missing same-instance locked identity/verdict/quarantine check')
    return errors


def main() -> int:
    errors = findings(SOURCE.read_text())
    for error in errors:
        print('FAIL:', error)
    if errors:
        return 1
    print('PASS: incoming immediate-update postflight source guards (same-instance only)')
    return 0


if __name__ == '__main__':
    sys.exit(main())
