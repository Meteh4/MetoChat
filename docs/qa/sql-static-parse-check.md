# SQL static parse check — method, result, and limits

**Date:** 2026-11-09
**Scope:** all 84 files in `supabase/migrations/` — the 78 originally checked plus
`20270118120500_attachment_object_registry.sql` (P06-002),
`20270118120600_attachment_object_references.sql` (P06-003),
`20270118120700_attachment_reference_capture.sql` (P06-009),
`20270118120800_attachment_registry_backfill.sql` (P06-004),
`20270118120900_group_photo_registration.sql` (P06-005) and
`20270118121000_remaining_media_class_registration.sql` (P06-006), all added under the owner's narrow P06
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
| `parse_sql`, all 84 files | **1303 statements, 0 failures** |
| `parse_plpgsql`, files containing function bodies | **65 parsed clean** |
| Files with no function body | 13 (not applicable) |
| `parse_plpgsql` reported errors | **6 — all proven false positives (§4)**, unchanged by the P06 files |

Counts before the P06 files were added: 78 files / 1189 statements / 11 bodyless. P06-002 contributes 12
statements and P06-003 contributes 10, neither with a function body; P06-009 contributes 28 statements
**with five plpgsql bodies**, so it is the first P06 file the plpgsql pass actually exercises — all five
bodies parse clean. P06-004 contributes 15 statements with **one plpgsql body** (the batched backfill)
plus one `language sql` body (the read-only status function), and both parse clean. P06-005 contributes
13 statements with **two plpgsql bodies** (the capture trigger function and the group-photo backfill) plus
one `language sql` body (the read-only status report), and all three parse clean. P06-006 contributes 36
statements with **seven plpgsql bodies** (the URL discriminator, five capture trigger functions and the
per-class backfill) plus one `language sql` body (the read-only status report), and all eight parse clean.

The eight files that matter most right now all parse clean on both passes:

- `20270118120300_retention_storage_safety_guard.sql` (deployed 2026-11-09)
- `20270118120400_storage_deletion_journal.sql` (**not deployed**)
- `20270118120500_attachment_object_registry.sql` (**not deployed**, P06-002 — additive registry only)
- `20270118120600_attachment_object_references.sql` (**not deployed**, P06-003 — additive reference table
  only, created empty)
- `20270118120700_attachment_reference_capture.sql` (**not deployed**, P06-009 — capture primitives plus a
  deferred guard trigger, gated closed)
- `20270118120800_attachment_registry_backfill.sql` (**not deployed**, P06-004 — two additive columns plus
  a backfill function that the file never calls; **no backfill has ever been run**)
- `20270118120900_group_photo_registration.sql` (**not deployed**, P06-005 — one capture trigger on
  `conversations` gated by the same closed switch, plus a backfill the file never calls; **no group photo
  has ever been registered anywhere**)
- `20270118121000_remaining_media_class_registration.sql` (**not deployed**, P06-006 — five capture triggers
  on `profiles`, `sticker_pack_items`, `dsar_export_jobs`, `link_preview_cache` and `messages`, all gated by
  the same closed switch, plus a per-class backfill the file never calls; **no avatar, sticker, export or
  link preview has ever been registered anywhere**)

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

The same limits apply unchanged to `20270118120500_attachment_object_registry.sql` (P06-002),
`20270118120600_attachment_object_references.sql` (P06-003),
`20270118120700_attachment_reference_capture.sql` (P06-009),
`20270118120800_attachment_registry_backfill.sql` (P06-004),
`20270118120900_group_photo_registration.sql` (P06-005) and
`20270118121000_remaining_media_class_registration.sql` (P06-006): a clean parse does not establish that the
constraints, indexes, foreign keys, triggers and grants behave as intended on PostgreSQL 17, and none of
the six has been executed anywhere. Applying any of them is a separate owner action requiring its own
explicit approval, and **running** any of the three backfills (P06-004, P06-005, P06-006) is a further one —
each is a data write, not a schema change, and no procedure in this repository performs any of them.

**The six P06 files are order-dependent, and a parser is structurally unable to see it.** P06-003's
`on delete restrict` foreign key targets the table P06-002 creates, P06-009's functions and triggers
reference both of those tables, P06-004 **alters** P06-002's table while **inserting into** P06-003's, and
P06-005 needs all four at once — both tables, two of P06-009's primitives (`attach_object_reference`,
`drop_object_references`), its gate table and P06-004's `physical_state` column — and P06-006 needs exactly
the same four, so applying a subset fails on unresolved relations, functions or columns. `libpg_query` has no catalog, which is the same
limitation that produces the six false positives in §4 — there it causes a false failure, here it would
cause a false confidence. P06-009 additionally depends on runtime semantics no parser can check: that a
`DEFERRABLE INITIALLY DEFERRED` constraint trigger fires at commit and rolls the whole transaction back,
that revoking `EXECUTE` on a trigger function does not stop the trigger firing for client-role writes, and
that `on conflict on constraint <name>` resolves the named constraint. All three are listed in that file's
header as assumptions requiring an isolated environment.

P06-004 depends on the last of those too — both of its inserts use
`on conflict on constraint attachment_object_references_key` and `… attachment_objects_bucket_path_key`,
and an unresolvable constraint name fails only at execution. Beyond that, its parse-invisible risk is not
syntax but **selection**: whether the four-way left-join predicate really enumerates every attachment row
whose object, reference, thumbnail object or thumbnail reference is missing, and whether the batch cursor
(`order by message_id, position limit`) makes progress rather than re-selecting the same rows forever. A
parser can confirm the query is well-formed and nothing else; the two functions' returned JSON summaries
exist precisely so an operator can observe `rows_still_incomplete` falling to zero in a real environment.

P06-006 inherits every one of those risks across five triggers instead of one, and adds four of its own that
no parser can see: that a `SECURITY DEFINER` trigger may call a **user-defined** helper
(`attachment_path_from_public_url`) and P06-009's primitives with `search_path = ''`; that its five AFTER
triggers fire at all for rows written by *other* `SECURITY DEFINER` functions, which is how
`dsar_export_jobs.storage_path` and `messages.link_preview` are written in production; that the URL
discriminator's prefix marker matches the public URL shape this deployment actually produces (the client
fixtures record a `?v=2` cache-busting suffix, so query stripping is a real requirement); and that the
message-side backfill predicate — which has **no index to use**, since a partial index on the hottest table
would need `CREATE INDEX CONCURRENTLY` and that cannot run inside a migration transaction — completes in
acceptable time rather than locking or timing out. Its selection risk is the same shape as P06-004's and
P06-005's, per class, and `remaining_media_class_backfill_status()` exists so each is observed rather than
believed — including the two counts that prove the discriminator works: avatars and message previews whose
URL is **external** and therefore correctly absent from the registry.

P06-005 inherits both of P06-009's unresolved constraint-name risks and adds three a parser cannot see:
that a `SECURITY DEFINER` **trigger** function with `set search_path = ''` may read `storage.objects` and
call `storage.foldername` (the RPC `set_group_photo` does both, but it is a different function and this is a
trigger), that the two P06-009 primitives are callable from inside that trigger although `EXECUTE` was
revoked from every client role (the definer owns them, so it should be — and P00-099 is the standing
reminder that privilege behaviour on this platform is observed, not assumed), and that an `AFTER` trigger on
`conversations` fires at all for rows updated by `delete_account` and the DSAR export, which are themselves
`SECURITY DEFINER`. Its selection risk mirrors P06-004's: whether the two-way left-join predicate really
enumerates every conversation whose object or reference is missing. `group_photo_backfill_status()` exists
so that is observed rather than believed.

## 5a. Companion gate: semantic anti-pattern ratchet

Parsing and pattern-checking are different jobs. `tools/verify-storage-erasure.py` (P00-103) needs no
third-party library and checks the thing a parser cannot: whether a function's *latest* definition
still deletes Storage rows with SQL. Run both:

The first command needs **no third-party dependency and no database**; the second runs the tools' unit
tests. The block has no comments on purpose: interactive zsh treats a pasted `#` as an argument, not a
comment, so the command aborts (see AUDIT-080).

```bash
python3 tools/verify-storage-erasure.py --list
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
