-- P03-020: expired KeyPackages are pruned, in a bounded batch, by the job that already runs daily.
--
-- MEASURED GAP. Nothing in this repository deleted a row from `public.mls_key_packages`
-- (`grep -r "delete from public.mls_key_packages" supabase/` -> no hits; the retention job deletes only
-- `messages`, `message_hidden` and `message_tombstones`). So 20270118130000 made an aged package
-- unofferable but left the row forever, and a *consumed* single-use package also stayed forever: every
-- Add leaves permanent residue, which is exactly what the mailbox ceiling in 20270118130100 has to
-- count around.
--
-- ONE PREDICATE, USED TWICE. A row is pruned exactly when `expires_at + interval '1 hour' < now()`.
-- `get_mls_key_packages` and `claim_mls_key_package` offer/accept exactly while
-- `expires_at + interval '1 hour' > now()`. The two are complements at the same boundary, which is the
-- proof P03-020 asks for: rotation and pruning cannot invalidate an in-flight Add. The same rule also
-- retires claimed rows once their lifetime ends, so the double-claim guard (a row that exists with
-- `claimed_at`) survives for as long as the mailbox could have offered that package and no longer.
--
-- The DELETE lives in its own function rather than inline, because `retention_run()` is the most
-- hardened body in this schema (containment flag, MC031 failure path, run-log counters). Its body below
-- is reproduced from 20270118121600 verbatim except four insertions -- one variable, one call, one
-- run-log column, one jsonb key -- so scheduling, privileges and the failure path are inherited, not
-- duplicated. The run-log column is additive and defaults to 0, keeping historical rows comparable.

create or replace function public.prune_mls_key_packages(p_batch_size integer default 2000)
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_batch integer;
    v_deleted integer := 0;
begin
    -- Clamped, never rejected: a scheduled job must not fail over a bad argument after it has already
    -- done its TTL work.
    v_batch := least(greatest(coalesce(p_batch_size, 2000), 1), 10000);
    delete from public.mls_key_packages p
    where p.id in (
        select q.id
        from public.mls_key_packages q
        where q.expires_at + interval '1 hour' < now()
        order by q.expires_at
        limit v_batch
    );
    get diagnostics v_deleted = row_count;
    return v_deleted;
end;
$$;

comment on function public.prune_mls_key_packages(integer) is
    'Deletes at most p_batch_size KeyPackage rows whose lifetime has passed the point the mailbox stops '
    'offering them, oldest first. Idempotent, owner-only, and it touches no Storage object.';
revoke execute on function public.prune_mls_key_packages(integer) from public, anon, authenticated;

alter table public.retention_run_log
    add column if not exists key_packages_pruned integer not null default 0;

comment on column public.retention_run_log.key_packages_pruned is
    'Rows removed from public.mls_key_packages by this run: KeyPackages past the lifetime the mailbox '
    'enforces, bounded by p_batch_size. A count of credential rows only -- never an attachment, never a '
    'Storage object, and not evidence that any user content was erased.';

create or replace function public.retention_run()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_tombstone_ttl_days integer := 30;
    v_key_packages_pruned integer := 0;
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

    -- P03-020: retire KeyPackages the mailbox can no longer offer. The predicate below is the exact
    -- complement of the offer/claim filter added by 20270118130000, so there is no instant at which a
    -- package is deleted while still claimable; this only stops claimed and expired rows from
    -- accumulating forever.
    v_key_packages_pruned := public.prune_mls_key_packages();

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
        key_packages_pruned = v_key_packages_pruned,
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
        'key_packages_pruned', v_key_packages_pruned,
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
    'deleted, and INC-002/SR-21 remain unmet until P06-024/P06-029 and the owner enablement steps. P03-020 adds one non-Storage cleanup: `public.prune_mls_key_packages()` retires `mls_key_packages` rows already invisible to the mailbox (its predicate is the complement of the offer/claim filter, so it can never remove a package a claim could still accept). That deletes no Storage object, calls no Storage API, and does not weaken the containment above: a run with non-zero `key_packages_pruned` has erased no attachment.';

-- Preserve owner-only execution from 20261110120000_restrict_retention_job.sql / 20270118120300.
revoke execute on function public.retention_run() from public, anon, authenticated;

notify pgrst, 'reload schema';
