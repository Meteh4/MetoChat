-- Copyright MetoChat contributors.
-- P00-032 containment: fail-closed Storage orphan sweep.
--
-- The previous retention function inferred Storage orphan status from a partial reference set
-- (`message_attachments` and `sticker_pack_items`) and then attempted a direct SQL delete from
-- `storage.objects`. Sealed message media and conversation group photos are not fully represented
-- by that predicate. Direct SQL deletion is also not the supported physical Storage lifecycle path.
--
-- This migration is containment, NOT the P06 lifecycle fix:
--   * it preserves tombstone TTL cleanup;
--   * it preserves per-user hidden markers for the lifetime of their messages;
--   * it disables the Storage orphan sweep unconditionally;
--   * it records a closed reference-model verification flag for the later P06 cutover;
--   * it does not delete, queue, or reconcile physical Storage objects.
--
-- P06 must replace this function with a registry-backed queue and Storage API deletion worker
-- before any Storage orphan sweep is re-enabled. Applying this file is a separate owner action.

alter table public.retention_config
    drop constraint if exists retention_config_key_check;

alter table public.retention_config
    add constraint retention_config_key_check
    check (key in (
        'retention_tombstone_ttl_days',
        'retention_storage_orphan_cleanup_enabled',
        'retention_storage_reference_model_verified'
    ));

insert into public.retention_config (key, value, updated_by)
values ('retention_storage_reference_model_verified', 'false', null)
on conflict (key) do update
    set value = 'false',
        updated_at = now(),
        updated_by = null;

-- Containment closes the legacy sweep knob as well. P06 may reopen it only after the verified
-- reference model, Storage API worker, and owner manual acceptance are all in place.
update public.retention_config
set value = 'false',
    updated_at = now(),
    updated_by = null
where key = 'retention_storage_orphan_cleanup_enabled';

comment on table public.retention_config is
    'Retention settings. Storage orphan cleanup is contained until the P06 reference model and Storage API lifecycle are verified.';

comment on constraint retention_config_key_check on public.retention_config is
    'Allowed retention keys, including the closed Storage reference-model verification gate.';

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

    update public.retention_run_log
    set finished_at = now(),
        tombstones_deleted = v_tombstones_deleted,
        hidden_deleted = v_hidden_deleted,
        storage_orphans_deleted = v_storage_orphans_deleted,
        status = 'completed'
    where id = v_log_id;

    return jsonb_build_object(
        'tombstones_deleted', v_tombstones_deleted,
        'hidden_deleted', v_hidden_deleted,
        'storage_orphans_deleted', v_storage_orphans_deleted,
        'storage_cleanup_contained', true,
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

-- Preserve owner-only execution from 20261110120000_restrict_retention_job.sql.
revoke execute on function public.retention_run() from public, anon, authenticated;

notify pgrst, 'reload schema';
