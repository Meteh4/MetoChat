# INC-002 interim deletion journal — review and deployment

**Tasks:** P00-097 (design decision) → P00-099 (test env) → P00-100 (production) → P00-101 (post-upgrade re-check).
**Artifact:** `supabase/migrations/20270118120400_storage_deletion_journal.sql`.
**Status:** written by the agent, **syntax-parsed but NEVER EXECUTED, and NOT deployed**. Both the SQL
and plpgsql passes of `libpg_query` accept it (`docs/qa/sql-static-parse-check.md`), which rules out a
syntax error but resolves no objects, privileges, or behaviour. §2 below is still required.

---

## 0. What this is, and what it is not

The three remaining unsafe functions (`delete_account`, `reconcile_user_data_export_jobs`,
`purge_expired_link_previews`) delete `storage.objects` rows by SQL. Per Supabase's documentation that
orphans the bytes rather than removing them, **and** it destroys the authoritative record of which
paths existed. `delete_account` also removes the referencing rows, so afterwards nothing in SQL can
enumerate the orphaned objects or attribute them to an owner.

The journal captures each object's identity as its row is deleted, so the later P06 worker can find
the bytes and delete them through the Storage API.

**It does not fix erasure.** Account deletion still does not erase bytes. SR-21 stays unmet until
P06-036…P06-042. Do not describe this as an erasure fix.

## 1. P00-097 — decided 2026-11-09 (accepted); recorded for the deployer

Both trade-offs were **accepted** on 2026-11-09 under the owner's standing delegation (ADR 0081 §6).
They are restated here because whoever deploys must understand what they are enabling:

| Trade-off | If accepted | If rejected |
| --- | --- | --- |
| **Fail-closed journal.** A failed journal insert aborts the object delete. | A journal outage blocks account deletion until repaired, but no object becomes unindexable. | Keep an exception handler instead, and accept that journal failures silently produce unindexable orphans. |
| **Trigger on a platform-owned table.** `storage.objects` belongs to `supabase_storage_admin`. | Captures every deletion path, including ones not yet audited. | A Supabase Storage upgrade may drop it silently; P00-101 becomes a recurring obligation. |

**Blast radius, stated plainly:** because the trigger is row-level on `storage.objects`, a journal
failure blocks **every** Storage deletion — including ordinary user-initiated media removal through
the Storage API — not only account deletion. If that is unacceptable in operation, stop and reverse
the decision before deploying rather than weakening the trigger silently.

## 2. P00-099 — validate in an isolated test environment

Apply only to a **test** project:

```bash
supabase link --project-ref <test-project-ref>
supabase migration list --linked
supabase db push
```

Syntax is already checked, so a parse failure here would mean a tooling/version difference rather
than a typo. Concentrate on the three runtime uncertainties the migration header names.

**(a) Was the trigger actually created?**

```sql
select tgname, pg_get_triggerdef(t.oid) as definition
from pg_trigger t
join pg_class c on c.oid = t.tgrelid
join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'storage' and c.relname = 'objects' and not t.tgisinternal;
```

Expected: `journal_objects_delete` alongside `protect_objects_delete`.

**(b) Does it fire, and does it record the right actor?** Upload a synthetic object through the
Storage API or dashboard, then delete it **through the Storage API** and inspect:

```sql
select bucket_id, object_name, deleted_by_role, size_bytes, physical_state, deleted_at
from public.storage_deletion_journal
order by deleted_at desc
limit 5;
```

Expected: a row for the synthetic path, `physical_state = 'unknown'`, and a `deleted_by_role` that
identifies the acting role rather than a constant `postgres`. If every row says the same definer
role, the actor capture is wrong and must be reported.

**(c) Is it genuinely fail-closed?** In the **test** project only, force a journal failure and confirm
the delete is aborted:

```sql
-- TEST ENVIRONMENT ONLY. Breaks the journal deliberately; revert immediately afterwards.
alter table public.storage_deletion_journal
    add constraint journal_tmp_block check (false);

-- Attempt a Storage API delete of another synthetic object now.
-- Expected: the delete FAILS and the object remains present.

alter table public.storage_deletion_journal
    drop constraint journal_tmp_block;
```

If the delete succeeds while the journal is broken, the containment is not fail-closed and P00-099
must be reported **FAIL**.

**(d) Confirm no client access:**

```sql
select has_table_privilege('authenticated', 'public.storage_deletion_journal', 'SELECT') as auth_can_read,
       has_table_privilege('anon', 'public.storage_deletion_journal', 'SELECT')          as anon_can_read;
```

Expected: both `false`.

## 3. P00-100 — production

Only after P00-099 passes. Apply the same reviewed file, then repeat check (b) against one controlled
synthetic object. Record the migration version and the observed journal row.

## 4. P00-101 — after every Storage platform upgrade

```sql
select count(*) as journal_trigger_present
from pg_trigger t
join pg_class c on c.oid = t.tgrelid
join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'storage' and c.relname = 'objects'
  and t.tgname = 'journal_objects_delete';
```

Expected: `1`. **`0` is a containment outage**, not a passing state — re-apply the trigger portion and
record the gap window, because deletions during that window were not journalled.

## 5. Draining the journal

Nothing drains it yet. `physical_state = 'unknown'` means "bytes may still exist". Only the P06
Storage API worker may advance that column, and only on a per-object confirmed result (P06-024…028).
Do not bulk-update it to `confirmed` to make a report look clean.

To see the backlog:

```sql
select bucket_id, physical_state, count(*)
from public.storage_deletion_journal
group by bucket_id, physical_state
order by bucket_id, physical_state;
```

## 6. Boundary

This runbook authorises no production change on its own. P00-097 is decided, but **P00-099 test-environment
validation is still a hard prerequisite** — the migration has never been parsed or executed. The journal
deletes nothing, restores nothing, and does not make any erasure claim true. Historical deletions
that happened before it was deployed are **not** covered — those still need the S3-protocol
inventory in `docs/qa/storage-orphan-reconciliation-runbook.md` (P00-092).
