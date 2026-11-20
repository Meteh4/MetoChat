# `test_verify_ledger_truncate_guard` — 11 of 12 tests fail when the file is imported

**Recorded:** 2026-11-17. **Status:** **pre-existing**, not caused by the P04-024/029/033 work.
**Gate itself:** `tools/verify-ledger-truncate-guard.py` **passes** on the real tree.

## What is broken

```
python3 -m unittest tools.test_verify_ledger_truncate_guard
Ran 12 tests in 16.405s
FAILED (failures=11)
```

Eleven of twelve cases fail, and every failure message describes a real defect in a table:

```
T1 public.mls_device_key_history has no TRUNCATE trigger...
T2 ['service_role'] still hold TRUNCATE on public.mls_device_key_history...
T5 a TRUNCATE trigger on public.mls_device_key_history calls ...
T6 ['service_role'] still hold DELETE on public.mls_device_key_history...
H1 anon holds ['delete', 'insert', 'references', 'trigger', 'update'] ...
H2 no trigger on public.mls_device_key_history fires on UPDATE...
H3 no SELECT policy remains for authenticated...
```

**None of those defects exists.** The real migrations carry the trigger, revoke TRUNCATE from
`service_role`, and grant only `select` to `authenticated`
(`20270118124000_mls_device_key_history.sql:151`). The gate reads the same files and passes.

## Why it is not this session's work

Verified by stashing every change and re-running on clean `09346a1`:

| tree | result |
|---|---|
| clean `09346a1` | `FAILED (failures=11)` |
| with the P04-024/029/033 work | `FAILED (failures=11)` |

Identical. The count and the messages do not change.

## What the failure looks like from the inside

`test_T1_missing_truncate_trigger` in isolation **passes**:

```
python3 -m unittest tools.test_verify_ledger_truncate_guard.LedgerTruncateCases.test_T1_missing_truncate_trigger
Ran 1 test in 1.395s
OK
```

Run the whole class and it fails. That is the shape of **cross-test pollution**, not a wrong
assertion: the file monkey-patches the gate's module-level `fail` function

```python
recorded: list[str] = []
_original_fail = guard.fail

def _record(message: str) -> None:
    recorded.append(message)
    _original_fail(message)

guard.fail = _record
```

`run()` clears `recorded` before each case and captures `SystemExit`. What it does not control is
the gate module's **own** module-level state and the order in which `append_migration` /
`edit_file` fixtures compose. Each fixture builds a fresh temp tree from `copy_root()`, so the
files themselves are isolated — which points at the patch and the collected list rather than at
the tree.

The precise defect was **not** diagnosed here. Doing so is a task of its own, and guessing at a
fix would be worse than recording the state.

## Why this matters more than a normal red test

`tools/verify-ledger-truncate-guard.py` **passes**, so every gate sweep stays green while
one of its test files is 11/12 red. Anything that treats "gates green" as "the suite is
healthy" is fooled by this. That is the same class of problem as a gate that cannot see the
thing it guards: the green signal is real but incomplete.

## What a reader should do

- **Do not** trust `Ran N tests ... OK` from a partial run that skipped this file.
- **Do** run the whole discover, which reports `FAILED (failures=11)` and names them.
- **Do not** "fix" the migrations: the messages are fabricated by the broken harness. Editing
  a migration to satisfy them would weaken a live control.
- **Do** treat `docs/qa/static-verification-baseline.md`'s test-count claims as covering
  *passing* tests only until this is repaired.
