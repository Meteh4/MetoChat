# SQL static parse check — method, result, and limits

**Date:** 2026-11-09
**Scope:** all 80 files in `supabase/migrations/` — the 78 originally checked plus
`20270118120500_attachment_object_registry.sql` (P06-002) and
`20270118120600_attachment_object_references.sql` (P06-003), both added under the owner's narrow P06
implementation exception and re-swept with the same method on the same date.
**Related:** P00-098 (journal artifact), P00-099 (owner test-environment validation), P06-002
(additive attachment-object registry), ADR 0070 (proposed).
**This is a static syntax check. It is not execution, not validation, and not a deployment.**

---

## 1. Why this was done

The INC-002 journal migration was recorded as **UNVALIDATED — never parsed or executed**, because no
PostgreSQL server is available in the agent environment. A syntax error would waste the owner's test
cycle. PostgreSQL's actual grammar is available as a library (`libpg_query`), so the parse step can be
performed without a server.

## 2. Method

`pglast` v8.7 wraps `libpg_query`, which is generated from the real PostgreSQL grammar — not a
hand-written approximation. The version used reports PostgreSQL **18.6**; the live project runs
**17.11**, so this checks syntax against a newer grammar. Nothing in the checked files uses
18-only syntax, but the version difference is recorded rather than hidden.

Reproduce in a throwaway virtualenv (this adds **nothing** to the project's build):

```bash
python3 -m venv /tmp/pgcheck-venv
/tmp/pgcheck-venv/bin/pip install pglast

/tmp/pgcheck-venv/bin/python - <<'PY'
from pglast import parse_sql, parse_plpgsql
import glob
for p in sorted(glob.glob('supabase/migrations/*.sql')):
    sql = open(p, encoding='utf-8').read()
    parse_sql(sql)        # outer SQL; dollar-quoted bodies are opaque here
    parse_plpgsql(sql)    # separate parser for the function bodies
print('done')
PY
```

**Both passes are required.** `parse_sql` treats a `$$ … $$` function body as an opaque string, so a
syntax error inside plpgsql passes it silently. `parse_plpgsql` uses the separate plpgsql parser.

## 3. Result

| Pass | Result |
| --- | --- |
| `parse_sql`, all 80 files | **1211 statements, 0 failures** |
| `parse_plpgsql`, files containing function bodies | **61 parsed clean** |
| Files with no function body | 13 (not applicable) |
| `parse_plpgsql` reported errors | **6 — all proven false positives (§4)**, unchanged by the P06-002/P06-003 files |

Counts before the P06 files were added: 78 files / 1189 statements / 11 bodyless. P06-002 contributes 12
statements and P06-003 contributes 10; neither contains a function body and neither reports an error on
either pass.

The four files that matter most right now all parse clean on both passes:

- `20270118120300_retention_storage_safety_guard.sql` (deployed 2026-11-09)
- `20270118120400_storage_deletion_journal.sql` (**not deployed**)
- `20270118120500_attachment_object_registry.sql` (**not deployed**, P06-002 — additive registry only)
- `20270118120600_attachment_object_references.sql` (**not deployed**, P06-003 — additive reference table
  only, created empty)

## 4. The six reported errors are a parser limitation, not a defect

Six files report `record variable cannot be part of multiple-item INTO list`:

`20261122120000_group_message_acceptance`, `20261125120000_group_e2ee_details_and_edit`,
`20261126120000_group_e2ee_system_rows`, `20261128120000_group_polls`,
`20261130120000_message_security_write_guard`, `20270118120200_encrypted_message_replies`.

The pattern is a multi-item `INTO` whose first target is a **user-defined enum**, for example:

```sql
declare
    conversation_kind public.conversation_kind;   -- an enum, i.e. a scalar
    encryption_enabled boolean;
    current_epoch integer;
begin
    select c.kind, c.group_e2ee_enabled, c.group_sender_key_version
    into conversation_kind, encryption_enabled, current_epoch
    from public.conversations c …
```

`libpg_query` has **no catalog access**, so it cannot resolve `public.conversation_kind` to an enum.
It conservatively assumes a composite/record type, and a record genuinely may not appear in a
multi-item `INTO` — hence the error.

Minimal reproduction confirming the cause:

| Declaration | Parser result |
| --- | --- |
| `k public.conversation_kind;` | FAIL |
| `k conversation_kind;` (unqualified) | FAIL |
| `k text;` (built-in scalar) | **PASS** |

Only the type's *user-definedness* changes the outcome. Two independent facts confirm these are not
real defects: the minimal case above, and **all six migrations are applied and running on the live
project** — a genuine plpgsql syntax error would have failed `db push`.

**Do not "fix" these six files.** Changing working, deployed definitions to satisfy a parser artifact
would be a regression.

## 5. What this does NOT establish

A clean parse means the grammar accepts the text. It does **not** check:

- whether referenced tables, columns, types, or functions exist;
- privileges — in particular whether a trigger may be created on the platform-owned `storage.objects`;
- whether a trigger fires for client roles after `EXECUTE` is revoked;
- runtime behaviour, including the journal's fail-closed path;
- semantics against PostgreSQL 17 specifically, since the grammar used was 18.6.

Every one of those remains **P00-099**, an owner action in an isolated test environment. The journal
migration is still **not executed anywhere**. This check narrows the risk; it does not close the task.

The same limits apply unchanged to `20270118120500_attachment_object_registry.sql` (P06-002) and
`20270118120600_attachment_object_references.sql` (P06-003): a clean parse does not establish that the
constraints, indexes, foreign keys and grants behave as intended on PostgreSQL 17, and neither file has
been executed anywhere. Applying either is a separate owner action requiring its own explicit approval.
Note in particular that P06-003's `on delete restrict` foreign key targets a table that P06-002 creates,
so **the two files are order-dependent**: applying P06-003 without P06-002 fails on an unresolved
relation. A parser cannot see that, because it has no catalog.

## 5a. Companion gate: semantic anti-pattern ratchet

Parsing and pattern-checking are different jobs. `tools/verify-storage-erasure.py` (P00-103) needs no
third-party library and checks the thing a parser cannot: whether a function's *latest* definition
still deletes Storage rows with SQL. Run both:

```bash
python3 tools/verify-storage-erasure.py --list      # no dependency, no database
python3 -m unittest discover -s tools -p 'test_*.py'
```

It is a ratchet against the three known-unsafe erasure functions, not a certificate that erasure
works. Since P00-104 it also prohibits client/Edge PostgREST access to the `storage.objects` catalog,
which reaches the same bug without any SQL. See
`docs/security/incident-storage-erasure-failure.md` §4a–§4b.

## 6. Boundary

No CI job, runner, or build dependency was added. `pglast` lives in a throwaway virtualenv outside the
repository and is not referenced by any Gradle file. This document records a one-off static
inspection and how to repeat it manually.
