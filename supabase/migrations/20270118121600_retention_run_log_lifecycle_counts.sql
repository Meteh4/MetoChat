-- =============================================================================================
-- Copyright MetoChat contributors.
-- P06-033 [IMPL]: Update retention run logs to distinguish queued, physically deleted, failed, and
--                 skipped counts.
-- Roadmap acceptance: "the UI no longer reports a SQL row count as physical-object deletion success."
-- Design authority: docs/adr/0070-attachment-registry-and-storage-lifecycle.md steps 3-5 (mark under
--                 a transaction; a worker leases queued work and captures each object's API outcome
--                 individually; retry idempotently with a dead-letter/owner-visible failure state and
--                 "redacted dry-run counts").
-- Depends on: 20261108120000 (the `retention_run_log` table, its RLS and its grants),
--                 20270118120300 (the containment that made `storage_orphans_deleted` permanently 0),
--                 20270118121500 (P06-023's marking step and its jsonb counters, deployed at ledger 89
--                 and proven by probe K / AUDIT-100).
--
-- WHY THIS BOX EXISTS. `retention_run_log.storage_orphans_deleted` was born as the row count of a
--   direct `delete from storage.objects` (20261108120000 step 3c). A SQL row count says a catalog row
--   disappeared; it does NOT say an object was physically erased, and the column name reads as if it
--   did. That is precisely the conflation this box must end. The sweep itself was removed by
--   20270118120300, so the column has been permanently 0 since then — but a permanently-zero column
--   with a misleading name is still a trap for the next reader, the next UI and the next worker.
--
-- WHAT THIS FILE DOES (additive only):
--   1. Adds SEVEN columns to `public.retention_run_log` that separate the states the box names —
--      marking enabled, marked eligible, examined, skipped, queued for a worker, physically deleted,
--      deletion failed — each with a comment stating what it may and may not mean.
--   2. Re-comments the legacy `storage_orphans_deleted` column as what it actually is: a historical
--      SQL row count from a removed sweep, permanently 0, and NEVER a physical-deletion count.
--   3. Replaces `public.retention_run()` so the marking counters it already computed in P06-023 are
--      PERSISTED on the run row instead of being returned into jsonb that pg_cron discards. The
--      queued / physically-deleted / failed columns are written as explicit zeros with the reason
--      inline, because no queue, lease or worker exists yet.
--
-- Every ALTER is `add column … not null default <constant>`, which PostgreSQL 11+ records in the
-- catalog without rewriting the table, so the existing 18 audit rows are untouched and keep their
-- historical values (all seven new columns read as 0/false for them — correctly, because no run
-- before this one marked anything).
--
-- WHAT THIS FILE DOES *NOT* DO — each item is another box:
--   * NO physical deletion, NO Storage API call, NO write to `storage.objects`, NO delete of any row.
--     `attachments_physically_deleted` is created and written as **0**; only a confirmed Storage API
--     result may ever write a non-zero value there, and that is P06-024. Nothing in this file can
--     make that column non-zero.
--   * NO queue, NO lease, NO claim and NO `deletion_queued` transition (P06-024/P06-029).
--     `attachments_queued_for_worker` is created and written as **0** for the same reason.
--   * NO retry/backoff/dead-letter logic (P06-027); `attachments_deletion_failed` is a column, not a
--     mechanism, and stays 0.
--   * NO change to marking policy. The knob `retention_attachment_marking_enabled` stays exactly as
--     P06-023 shipped it — `'false'` — and this file does not open it. It also implements no
--     grace/expiry (still an open ADR 0070 decision) and no `object_generation` match (P06-024).
--   * NO change to the `status` CHECK ('running','completed','failed') and NO new status value; a
--     per-object failure state belongs to the registry (`deletion_failed`) and P06-027, not to a run.
--   * NO owner-visible dry-run report (P06-031), NO reconciliation of missing bytes (P06-034), NO
--     orphan inventory (P06-035), NO partial-bulk-delete handling (P06-025), NO confirmation-before-
--     deregistration (P06-026).
--   * It does NOT open the P00 safety guard: `retention_storage_reference_model_verified` and
--     `retention_storage_orphan_cleanup_enabled` both stay `'false'`. SR-21 stays unmet, INC-002 stays
--     open, ADR 0070 stays Proposed, and M06 does not move.
--
-- PRIVACY / DISCLOSURE. `retention_run_log` is `grant select … to authenticated` (20261108120000), so
--   every logged-in account can read it. All seven new columns are **aggregate integers or one
--   boolean**; none stores content, a bucket, an object path, an object id, an owner id or an error
--   detail beyond the existing `error_message`. This file therefore widens no disclosure: it adds
--   counts of the same kind the table already exposed. That is deliberate — a per-object audit trail
--   would belong in the registry and the journal, not in a table any account can read.
--
-- ACCEPTANCE MAPPING ("the UI no longer reports a SQL row count as physical-object deletion
-- success"). Verified against the repository as it stands, not assumed:
--   * The only retention surface in any client is `ProfileRetentionSheet`, which renders three static
--     explanatory tiles and **no counts at all**; its strings already say unused-file cleanup "is
--     paused while the safer reference-checked storage lifecycle is being introduced".
--   * `ObserveRetentionRunsUseCase` (the audit-trail reader) is registered in `DomainModule` but
--     called by **no** feature or app code, and `RunRetentionJobUseCase` is fail-closed on the client
--     (`RetentionStorageContainment.isClosed = true`), so no UI can even invoke `retention_run()`.
--   * What was still false, and is fixed by this box plus its client half: the log could not
--     distinguish the states at all, so any future UI would have had only `storage_orphans_deleted` —
--     a SQL row count — to report; and the domain KDoc still claimed retention "sweeps Storage orphan
--     objects in the `chat-media` bucket", which has not been true since 20270118120300. After this
--     box a UI has an explicit `attachments_physically_deleted` (documented as Storage-API-confirmed
--     only) that is distinct from every SQL row count, and the legacy column is documented as legacy.
--   * Client half (same commit): the DTO, mapper, domain model and the repository's explicit column
--     list carry the new fields; the false KDoc is corrected. **This sandbox has no JDK, so the Kotlin
--     half is NOT compiled or unit-tested here** — it needs an owner-run build as evidence, and this
--     box must not be closed on a parse or on the SQL half alone.
--
-- VERIFICATION: applying this file is an owner action (`supabase db push` against
--   wflcfgmqwymgqnuuxwqc per docs/qa/p06-isolated-verification-runbook.md §2); the agent deploys
--   nothing. Acceptance is verified by probe L (runbook §6h), designed and PRE-REGISTERED but NOT run
--   here: L2 invokes `retention_run()` once, which appends one audit row, so it needs its own explicit
--   owner approval. Live BASE-L before deploy (read-only, 2026-11-10): ledger 89 head
--   `20270118121500`; `retention_run_log` **18** rows and **8** columns; config 4 keys with the
--   marking knob `'false'`; guard `'true'`; registry 23 all `uploaded`; eligible 0; queued 0; refs 23;
--   predicate 0; catalog 37; journal 24; messages 370; tombstones 0.
--
-- NOTE FOR DEPLOYMENT: the Stage A scripts (tools/apply-dev-stage-a.sh,
--   tools/setup-dev-environment.sh) are RETIRED / N/A by owner decision 2026-11-10 (the second dev
--   project was deleted; both refuse to run), so their EXPECTED_TOTAL is historical and is
--   deliberately NOT bumped here. The deploy path is `supabase db push` per runbook §2 (owner-run).
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. The distinguishing columns. Aggregate counts only: no content, path, id or owner.
-- ---------------------------------------------------------------------------------------------

alter table public.retention_run_log
    add column if not exists attachments_marking_enabled boolean not null default false,
    add column if not exists attachments_marked_eligible integer not null default 0,
    add column if not exists attachments_marking_examined integer not null default 0,
    add column if not exists attachments_marking_skipped integer not null default 0,
    add column if not exists attachments_queued_for_worker integer not null default 0,
    add column if not exists attachments_physically_deleted integer not null default 0,
    add column if not exists attachments_deletion_failed integer not null default 0;

comment on column public.retention_run_log.attachments_marking_enabled is
    'Whether retention_config.retention_attachment_marking_enabled was exactly ''true'' when this run '
    'called the P06-023 marking step. False means the run marked nothing by construction, which is the '
    'shipped state; a false row is not a failure and not evidence that marking is broken.';

comment on column public.retention_run_log.attachments_marked_eligible is
    'Registry rows this run transitioned uploaded -> deletion_eligible. A MARK IS NOT AN ERASURE: the '
    'object''s bytes are untouched and it stays readable. Non-zero here never implies anything was '
    'queued, deleted or confirmed gone.';

comment on column public.retention_run_log.attachments_marking_examined is
    'Candidate rows the marking step examined, bounded by its batch limit. Examined is not marked: a '
    'row can be examined and then skipped for a reference or a state change.';

comment on column public.retention_run_log.attachments_marking_skipped is
    'Candidates examined but NOT marked, summed over the marking step''s three skip reasons: a '
    'reference committed before the lock was taken, the state or class changed under the lock, or the '
    'row vanished. Skipping is the fail-safe direction, so a high count here is not a defect.';

comment on column public.retention_run_log.attachments_queued_for_worker is
    'Objects handed to a deletion worker during this run. ALWAYS 0 as of P06-033: no queue, lease, '
    'claim token or worker exists (P06-024/P06-029), and nothing may write a non-zero value here '
    'until one does. A SQL row count must never be written here.';

comment on column public.retention_run_log.attachments_physically_deleted is
    'Objects whose erasure was CONFIRMED BY THE SUPABASE STORAGE API during this run. ALWAYS 0 as of '
    'P06-033 (no worker exists). This is the only column that may ever mean physical erasure, and it '
    'may only be written from an individual, unambiguous, authorized API success (ADR 0070 step 4). A '
    'SQL row count -- including any count of rows removed from storage.objects -- is NOT physical '
    'deletion and must never be written here.';

comment on column public.retention_run_log.attachments_deletion_failed is
    'Per-object deletion attempts that failed, were ambiguous, partial or unauthorized during this '
    'run. ALWAYS 0 as of P06-033; the retry/backoff/dead-letter mechanism is P06-027. A run-level '
    'status of ''failed'' is a different thing and is recorded in `status`/`error_message`.';

-- The legacy columns get comments too. The point of this box is that no reader has to guess which
-- number means what, and "the new columns are documented while the old ones are not" would leave the
-- most misleading column of all — a row count named like a deletion — undocumented.
comment on column public.retention_run_log.id is
    'Audit row identity. Run-level, not object-level: there is one row per retention invocation.';

comment on column public.retention_run_log.started_at is
    'When the run began. Set by the run itself; historical rows are never rewritten.';

comment on column public.retention_run_log.finished_at is
    'When the run finished. NULL while status is ''running'', and also NULL for a run that died before '
    'its handler could write it.';

comment on column public.retention_run_log.tombstones_deleted is
    'SQL ROW COUNT of message_tombstones rows removed past the TTL. Unlike the storage counters this '
    'one IS a real relational deletion — the messages named by those tombstones are deleted in the '
    'same run — but it says nothing whatever about attachment bytes.';

comment on column public.retention_run_log.hidden_deleted is
    'LEGACY, permanently 0. Counted per-user hidden markers removed by TTL; 20261129120000 made those '
    'markers live as long as their message, so nothing is counted here any more. Kept because '
    'historical rows may be non-zero and that history must not be rewritten.';

comment on column public.retention_run_log.status is
    'Outcome of the RUN: running, completed or failed. A run-level failure is not a per-object '
    'deletion failure; per-object outcomes belong in attachments_deletion_failed (P06-027).';

comment on column public.retention_run_log.error_message is
    'SQLERRM of a failed run. Server error text only: never message content, a bucket, an object path '
    'or an object id, which matters because every authenticated account can SELECT this table.';

-- The legacy column keeps its name and its history: 18 existing rows are an audit trail and renaming
-- or dropping it would rewrite recorded evidence. What changes is that its meaning is now written down.
comment on column public.retention_run_log.storage_orphans_deleted is
    'LEGACY, permanently 0. Historically the row count of a direct `delete from storage.objects` sweep '
    '(20261108120000 step 3c), which 20270118120300 removed as unsafe containment. It is a SQL ROW '
    'COUNT and was never evidence of physical erasure: a catalog row can disappear while bytes '
    'survive, which is exactly the INC-002 failure. Do not report it as deletion success, do not '
    'populate it again, and use attachments_physically_deleted for confirmed erasure instead.';

comment on table public.retention_run_log is
    'Audit log of retention job runs. Since P06-033 it distinguishes the lifecycle states instead of '
    'implying them: tombstone rows deleted (a SQL row count), legacy storage_orphans_deleted '
    '(permanently 0, a SQL row count, NOT erasure), and the attachment lifecycle counters -- marking '
    'enabled, marked eligible, examined, skipped, queued for a worker, physically deleted (Storage API '
    'confirmed only) and deletion failed. Aggregate counts only: no content, bucket, path, object id '
    'or owner id, because every authenticated account can SELECT this table. As of P06-033 the queued, '
    'physically-deleted and failed counters are always 0: no worker exists (P06-024/P06-029), so no '
    'run can yet erase anything.';

-- ---------------------------------------------------------------------------------------------
-- 2. Retention persists the counters it already computed. Everything else about retention_run() is
--    preserved verbatim from 20270118121500 (which preserved 20270118120300's containment): the
--    tombstone TTL cleanup, the absent Storage orphan sweep, the MC031 failure path and owner-only
--    EXECUTE. The only change is the run-log UPDATE, plus the variables that feed it.
-- ---------------------------------------------------------------------------------------------

create or replace function public.retention_run()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_tombstone_ttl_days integer := 30;
    v_log_id uuid;
    v_tombstones_deleted integer := 0;
    v_hidden_deleted integer := 0;  -- Legacy RPC/audit field; zero for new runs.
    v_storage_orphans_deleted integer := 0;
    v_marking jsonb;
    v_marking_enabled boolean := false;
    v_marked integer := 0;
    v_examined integer := 0;
    v_skipped integer := 0;
    v_error_message text;
begin
    select coalesce((value)::integer, 30) into v_tombstone_ttl_days
    from public.retention_config where key = 'retention_tombstone_ttl_days';

    insert into public.retention_run_log (started_at, status)
    values (now(), 'running')
    returning id into v_log_id;

    -- Tombstone TTL cleanup remains safe: sync clients receive removed_ids before hard deletion.
    delete from public.messages m
    using public.message_tombstones t
    where m.id = t.message_id
      and t.deleted_at <= now() - (v_tombstone_ttl_days || ' days')::interval;

    get diagnostics v_tombstones_deleted = row_count;

    delete from public.message_tombstones t
    where t.deleted_at <= now() - (v_tombstone_ttl_days || ' days')::interval;

    -- Per-user hidden markers have no TTL while their message exists.
    -- Storage orphan sweep is intentionally absent. No storage.objects DELETE is executed here.
    -- The closed `retention_storage_reference_model_verified` flag is not a permission to use the
    -- old direct-SQL path; P06 must replace this function before physical cleanup resumes.

    -- P06-023: mark deletion candidates INSIDE this transaction, so the marking commits or rolls back
    -- with the run that decided it (ADR 0070: capture/queue and the relational transition commit
    -- together or neither does). This marks registry state only. It deletes no Storage metadata, calls
    -- no Storage API and hands nothing to a worker; with the knob closed it marks nothing at all.
    v_marking := public.mark_attachment_deletion_candidates();

    -- P06-033: persist what the marking step reported, instead of returning it into jsonb that pg_cron
    -- discards. Every counter is read defensively: a missing or malformed key degrades to 0/false
    -- rather than failing a run that already did its TTL work.
    v_marking_enabled := coalesce((v_marking->>'marking_enabled')::boolean, false);
    v_marked          := coalesce((v_marking->>'marked')::integer, 0);
    v_examined        := coalesce((v_marking->>'examined')::integer, 0);
    v_skipped         := coalesce((v_marking->>'skipped_referenced')::integer, 0)
                       + coalesce((v_marking->>'skipped_state_changed')::integer, 0)
                       + coalesce((v_marking->>'skipped_missing')::integer, 0);

    update public.retention_run_log
    set finished_at = now(),
        tombstones_deleted = v_tombstones_deleted,
        hidden_deleted = v_hidden_deleted,
        -- Legacy SQL row count, permanently 0 since the 20270118120300 containment. Kept so the 18
        -- historical rows stay comparable; it is NOT a physical-deletion count and never becomes one.
        storage_orphans_deleted = v_storage_orphans_deleted,
        attachments_marking_enabled = v_marking_enabled,
        attachments_marked_eligible = v_marked,
        attachments_marking_examined = v_examined,
        attachments_marking_skipped = v_skipped,
        -- Hard zeros, not omissions. No queue, lease or worker exists (P06-024/P06-029), so this run
        -- queued nothing, erased nothing and failed nothing. In particular the marking step's own
        -- `rows_deleted` counter is NOT mapped here: it counts registry rows, and a registry row count
        -- is not a physically deleted object. Writing one into attachments_physically_deleted is the
        -- exact conflation P06-033 exists to prevent.
        attachments_queued_for_worker = 0,
        attachments_physically_deleted = 0,
        attachments_deletion_failed = 0,
        status = 'completed'
    where id = v_log_id;

    return jsonb_build_object(
        'tombstones_deleted', v_tombstones_deleted,
        'hidden_deleted', v_hidden_deleted,
        'storage_orphans_deleted', v_storage_orphans_deleted,
        'storage_cleanup_contained', true,
        'attachment_marking', v_marking,
        'attachments_queued_for_worker', 0,
        'attachments_physically_deleted', 0,
        'attachments_deletion_failed', 0,
        'status', 'completed'
    );

exception when others then
    v_error_message := sqlerrm;

    update public.retention_run_log
    set finished_at = now(),
        status = 'failed',
        error_message = v_error_message
    where id = v_log_id;

    raise exception 'retention_run failed: %', sqlerrm using errcode = 'MC031';
end;
$$;

comment on function public.retention_run() is
    'Daily retention job (pg_cron, 03:00 UTC) and owner-callable RPC. Preserves the P00-032 '
    'containment: tombstone TTL cleanup, no Storage orphan sweep, no storage.objects DELETE, and the '
    'closed reference-model flag. P06-023 added the registry marking step inside the same transaction; '
    'P06-033 persists that step''s counters on the run row and records queued / physically-deleted / '
    'failed as explicit zeros, because no worker exists yet. It still erases nothing: a completed run '
    'with non-zero attachments_marked_eligible means registry rows were MARKED, not that any object was '
    'deleted, and INC-002/SR-21 remain unmet until P06-024/P06-029 and the owner enablement steps.';

-- Preserve owner-only execution from 20261110120000_restrict_retention_job.sql / 20270118120300.
revoke execute on function public.retention_run() from public, anon, authenticated;

notify pgrst, 'reload schema';
