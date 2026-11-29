#!/usr/bin/env python3
"""Structural regression guards only; not proof of Kotlin semantics or durable CAS."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parent.parent
BASE = ROOT / 'core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee'


def findings(fork: str, cadence: str) -> list[str]:
    errors = []
    for name, text, read in [('fork', fork, 'readRow'), ('cadence', cadence, 'read')]:
        try:
            reader = text.split(f'private suspend fun {read}(', 1)[1].split('private suspend fun write(', 1)[0]
            writer = text.split('private suspend fun write(', 1)[1].split('private fun ', 1)[0]
        except IndexError:
            errors.append(f'{name}: missing read/write sections')
            continue
        cancellation = 'catch (cancelled: CancellationException) {\n        throw cancelled\n    } catch (_: Exception)'
        write_cancellation = 'catch (cancelled: CancellationException) {\n            throw cancelled\n        } catch (_: Exception)'
        if cancellation not in reader:
            errors.append(f'{name}: read cancellation is not propagated')
        if write_cancellation not in writer or 'finally {\n            material.wipe()' not in writer:
            errors.append(f'{name}: write cancellation/wipe guard missing')
    guards = [
        'decoded.conversations.map { it.conversationId }.toSet().size == decoded.conversations.size',
        'decoded.forkIncidents.map { it.conversationId to it.epoch }.toSet().size == decoded.forkIncidents.size',
        'it.conversationId != conversationId && it.immediate && it.conversationId !in retained',
    ]
    for guard in guards:
        if guard not in cadence:
            errors.append(f'cadence: missing guard {guard}')
    return errors


def main() -> int:
    errors = findings((BASE / 'MlsForkSuspicionStore.kt').read_text(), (BASE / 'MlsSelfUpdateCadenceStore.kt').read_text())
    for error in errors:
        print('FAIL:', error)
    if errors:
        return 1
    print('PASS: protected-store cancellation, bounded immediate retention and duplicate-record structural guards')
    return 0


if __name__ == '__main__':
    sys.exit(main())
