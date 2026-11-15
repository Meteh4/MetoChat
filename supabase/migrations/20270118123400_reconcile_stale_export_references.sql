-- P06-038, history half — an export that expired BEFORE the cleanup existed still holds its reference, so its registry row can
-- never move and the object it names can never be reconciled.
--
-- FOUND LIVE, 2026-11-11, by sweeping the registry for internal consistency rather than for a named bug. One `dsar_export`
-- registry row says `lifecycle_state = 'uploaded'` while `physical_state = 'missing'` and the `dsar-exports` bucket is empty. Its
-- export job is `status = 'expired'`, `expires_at` 2026-10-23: the archive was removed by the old direct-SQL path, which recorded
-- nothing. It is NOT a deletion candidate either, because `attachment_deletion_candidates()` requires *no reference row* and this
-- object still has one — `reference_class = 'dsar_export_job'`, created by the backfill.
--
-- WHY 20270118122200 DOES NOT COVER IT. That function marks `ready` jobs as expired and releases the references of the jobs it
-- JUST expired (`newly_expired`). A job that was already `expired` when it was deployed never enters that set, so its reference is
-- permanent and the row stays falsely `uploaded` forever. Same class of residue as INC-002: a forward fix cannot reach backwards
-- by itself, and the backlog has to be walked once.
--
-- WHAT THIS DOES — one read-and-release pass, additive, idempotent:
--   * finds references whose export job is `expired` or `failed` (an archive nobody may download and nobody is waiting for);
--   * releases them through `drop_object_references`, the same helper the deployed cleanup uses, so the release path keeps one
--     implementation and one meaning;
--   * reports what it actually touched and what remains.
--
-- WHAT IT DELIBERATELY DOES NOT DO: no `deletion_eligible` transition, no queue entry, no Storage call, and no touch on a live
-- job. Once the row is unreferenced, `attachment_deletion_candidates()` sees it and the existing machinery decides the rest.
-- Writing lifecycle state here as well would create a second writer of state, which is the mistake ADR 0070 spent several boxes
-- avoiding.
--
-- ORDERING NOTE. The reference has to go before the queue is consulted, for the reason 20270118122200 already gives:
-- `claim_queued_attachment_deletions` skips rows that still have a reference and reports `skipped_referenced`, so a referenced
-- archive would sit in the queue looking like a worker bug.

create or replace function public.reconcile_stale_export_references()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_job      record;
    v_jobs     integer := 0;
    v_released integer := 0;
    v_paths    text[]  := '{}';
begin
    for v_job in
        select distinct r.reference_id, o.object_path
          from public.attachment_object_references r
          join public.dsar_export_jobs j
            on r.reference_class = 'dsar_export_job'
           and j.id::text = r.reference_id
          join public.attachment_objects o
            on o.id = r.object_id
         where j.status in ('expired', 'failed')
         order by o.object_path
    loop
        v_released := v_released + public.drop_object_references('dsar_export_job', v_job.reference_id);
        v_jobs := v_jobs + 1;
        v_paths := v_paths || v_job.object_path;
    end loop;

    return jsonb_build_object(
        'jobs_reconciled', v_jobs,
        'references_released', v_released,
        'paths', to_jsonb(v_paths),
        'remaining_stale_references', (
            select count(*)
              from public.attachment_object_references r
              join public.dsar_export_jobs j
                on r.reference_class = 'dsar_export_job'
               and j.id::text = r.reference_id
             where j.status in ('expired', 'failed')
        )
    );
end;
$$;

comment on function public.reconcile_stale_export_references() is
    'P06-038 backlog pass: releases references held by export jobs that are already expired or failed, so a registry row left '
    'falsely uploaded by the pre-20270118122200 direct-SQL cleanup becomes an ordinary deletion candidate. Idempotent; releases '
    'only — no eligibility transition, no queue entry, no Storage call; service_role only. Run once after deploy, harmless to run '
    'again.';

revoke execute on function public.reconcile_stale_export_references() from public, anon, authenticated;
grant execute on function public.reconcile_stale_export_references() to service_role;
