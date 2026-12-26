-- Copyright MetoChat contributors.
-- P06-038: DSAR/export cleanup must not bypass the physical-object lifecycle, and its results must
-- be recorded rather than assumed.
--
-- PROBLEM. `reconcile_user_data_export_jobs` expired ready export jobs and then erased their archives by
-- deleting rows from `storage.objects` after lifting `storage.protect_delete` with
-- `storage.allow_delete_query`. Drift note §D6 records exactly that in this function — "1 `storage.objects`
-- DELETE, 1 `allow_delete_query` bypass" — and names P06-038 as the retiring task. The bytes were never
-- removed; the catalog row was, which orphaned them and destroyed the only record of their identity.
-- An export archive is the most sensitive object this system holds: it is a full account data dump with a
-- 24-hour lifetime. Failing to erase it, while deleting the row that proved it existed, is the worst of
-- both worlds.
--
-- PROVENANCE, CHECKED BEFORE REWRITING. The deployed definition was compared to the repository by content
-- before a line changed: live `pg_get_functiondef` is 1243 bytes / md5 `8e619fd43d4a4d6b46b210418e6ff0d4`,
-- and live `prosrc` is 1045 bytes / `815dfbd71d318630022ebb53a7454fbb`. Normalised (line comments stripped,
-- whitespace collapsed) the live body is **883** bytes / md5 **`1e16b33a515e11b3b0adb3b49b4972f1`**, which
-- is exactly the normalised form of the 20261031120000 definition — and the live body carries **0** line
-- comments, so the deployed text is this file's body with its comments removed. Nothing below adopts
-- unreviewed deployed code.
--
-- WHAT THIS FILE DOES — one replacement inside one function, and nothing else:
--   * removes the `allow_delete_query` bypass and the `delete from storage.objects` it enabled;
--   * releases the expired job's reference through `drop_object_references` (explicitly, so a closed
--     `attachment_reference_guard_enabled` cannot leave the archive referenced forever);
--   * queues the matching registry rows as `deletion_eligible`, which is the state
--     `claim_queued_attachment_deletions` leases and `record_attachment_deletion_outcome` completes.
--     That is where "records physical deletion results" is satisfied: `physical_state` and
--     `physical_checked_at` are written by that same RPC for DSAR archives as for chat media, instead of
--     the outcome existing only in a worker's response body.
--
-- WHAT IT DOES NOT DO:
--   * It erases nothing. Until the owner opens `retention_attachment_worker_enabled` and schedules the
--     P06-024 worker, expired archives keep their bytes. They are now findable, queued and attributable
--     instead of orphaned and unnameable, but they are NOT gone, and GDPR Art. 5(1)(e) is therefore
--     *pending* rather than satisfied. That must be stated to anyone reading this as an erasure fix.
--   * It does not delete registry rows, journal rows or `dsar_export_jobs` rows. The job keeps its
--     `storage_path`, so the archive's origin stays auditable while the registry carries its identity.
--   * It does not touch the stale-job failure branch (pending/processing older than 15 minutes), which is
--     byte-identical to the previous definition and asserted as such by the accompanying test.
--   * It does not backfill unregistered archives: expired paths with no registry row are counted and
--     announced, never deleted.
--
-- THE ACCEPTANCE STILL NEEDS PRODUCTION: the box closes when the deployed function shows no
-- `storage.objects` write and no bypass, and when an expiry has been observed to queue and to record.

create or replace function public.reconcile_user_data_export_jobs(
    p_user_id uuid default null
) returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_expired_paths text[];
    v_job           record;
    v_queued        integer := 0;
    v_unregistered  integer := 0;
begin
    -- Mark any ready jobs whose 24-hour window has elapsed as expired, across all accounts so
    -- dormant users' archives are also removed (GDPR Art. 5(1)(e)).
    with newly_expired as (
        update public.dsar_export_jobs j
        set status = 'expired'
        where j.status = 'ready'
          and j.expires_at is not null
          and j.expires_at <= now()
        returning j.storage_path
    )
    select coalesce(array_agg(distinct storage_path) filter (where storage_path is not null), '{}'::text[])
    into v_expired_paths
    from newly_expired;

    if cardinality(v_expired_paths) > 0 then
        -- P06-038: this is what used to run here, and it is why the box exists.
        --
        --     perform set_config('storage.allow_delete_query', 'true', true);
        --     delete from storage.objects o
        --     where o.bucket_id = 'dsar-exports' and o.name = any (v_expired_paths);
        --
        -- Supabase documents that deleting a catalog row does not remove the bytes: it orphans them
        -- and destroys the only SQL record of the object's name, size, version and owner. The comment
        -- in 20270118121000:519-521 recorded the consequence honestly — after an expiry the job row
        -- "still points at an object that may already be gone", and registering that made the loss
        -- visible instead of silent. That comment describes the world before this migration; it is
        -- left untouched because migrations are immutable, but it is no longer true. Nothing below
        -- deletes bytes, and nothing needs to pretend an object might be gone.
        --
        -- Instead: release the job's reference, then hand the archive to the queue. The reference has
        -- to go first — `claim_queued_attachment_deletions` skips any row that still has a reference,
        -- and would do so silently apart from a `skipped_referenced` counter, so an archive left
        -- referenced would sit in the queue forever and look like a worker bug.
        --
        -- The release goes through `drop_object_references` rather than relying on the capture
        -- trigger: that trigger returns early when `attachment_reference_guard_enabled` is not
        -- 'true', and an expiry sweep that silently kept its references whenever a gate was closed
        -- would be exactly the kind of conditional failure this audit keeps finding.
        for v_job in
            select j.id
            from public.dsar_export_jobs j
            where j.status = 'expired'
              and j.storage_path = any (v_expired_paths)
        loop
            perform public.drop_object_references('dsar_export_job', v_job.id::text);
        end loop;

        -- Queue only archives the registry actually knows. A row that is already queued, failed or
        -- confirmed is left alone: re-queuing a confirmed deletion would erase the record that the
        -- bytes were observed gone.
        update public.attachment_objects o
           set lifecycle_state  = 'deletion_eligible',
               state_changed_at = now()
         where o.bucket_id = 'dsar-exports'
           and o.object_class = 'dsar_export'
           and o.object_path = any (v_expired_paths)
           and o.lifecycle_state = 'uploaded'
           and o.deletion_confirmed_at is null;

        get diagnostics v_queued = row_count;

        -- Expired paths with no registry row are NOT deleted. Nothing in SQL may erase bytes that no
        -- registry row accounts for; that is the whole lesson of INC-001/INC-002. They are counted
        -- and announced instead, because a sweep that quietly cleaned up nothing would report success.
        select count(*)
          into v_unregistered
          from unnest(v_expired_paths) as p(path)
         where not exists (
             select 1
             from public.attachment_objects o
             where o.bucket_id = 'dsar-exports'
               and o.object_path = p.path
         );

        if v_unregistered > 0 then
            raise warning
                'reconcile_user_data_export_jobs: % expired archive(s) have no registry row and were NOT deleted (P06-038)',
                v_unregistered;
        end if;

        -- v_queued is deliberately not logged here: the durable record of what happened to each object
        -- is the registry row itself, and the physical outcome is written later by
        -- `record_attachment_deletion_outcome`. A counter in a transient warning would be a second,
        -- weaker copy of the same fact.
        perform v_queued;
    end if;

    -- Fail stale pending/processing jobs older than 15 minutes so a crashed worker never deadlocks
    -- a user from requesting a fresh export.
    update public.dsar_export_jobs j
    set status = 'failed',
        error_code = coalesce(j.error_code, 'worker_timeout'),
        completed_at = coalesce(j.completed_at, now())
    where (p_user_id is null or j.user_id = p_user_id)
      and j.status in ('pending', 'processing')
      and j.requested_at <= now() - interval '15 minutes';
end;
$$;
