-- Copyright MetoChat contributors.
-- Per-user delete-for-me markers have no TTL while their message exists.
-- This migration replaces the retention function without editing an already-applied
-- migration. It must follow 20261110120000_restrict_retention_job.sql so the
-- pg_cron owner remains the only caller.
-- A marker deleted by an earlier job cannot be recovered from the remaining
-- tables: review retention_run_log.hidden_deleted before claiming historical
-- delete-for-me actions are still hidden.

-- Remove the obsolete policy knob rather than leaving a writable, ignored TTL.
delete from public.retention_config where key = 'retention_hidden_ttl_days';

alter table public.retention_config drop constraint retention_config_key_check;
alter table public.retention_config add constraint retention_config_key_check
    check (key in ('retention_tombstone_ttl_days', 'retention_storage_orphan_cleanup_enabled'));

comment on table public.retention_config is
    'Tombstone TTL and storage orphan cleanup settings; live per-user hidden markers have no TTL.';
comment on table public.retention_run_log is
    'Retention job history. hidden_deleted is a legacy counter; new runs report zero.';
comment on column public.retention_run_log.hidden_deleted is
    'Legacy expiry count; new runs set it to zero while older audit rows retain their values.';

-- The existing (user_id, hidden_at) index is still used by get_message_changes.
-- Add the reverse lookup so deleting a message efficiently cascades its markers.
create index message_hidden_message_id_idx on public.message_hidden (message_id);

-- Preserve the existing JSON response shape and job log schema for older clients.
create or replace function public.retention_run()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_tombstone_ttl_days integer := 30;
    v_storage_cleanup boolean := true;
    v_log_id uuid;
    v_tombstones_deleted integer := 0;
    v_hidden_deleted integer := 0;  -- Legacy RPC/audit field; zero for new runs.
    v_storage_orphans_deleted integer := 0;
    v_error_message text;
begin
    -- Read configuration (defaults if row missing).
    select coalesce((value)::integer, 30) into v_tombstone_ttl_days
    from public.retention_config where key = 'retention_tombstone_ttl_days';

    select coalesce(value = 'true', true) into v_storage_cleanup
    from public.retention_config where key = 'retention_storage_orphan_cleanup_enabled';

    -- Audit row.
    insert into public.retention_run_log (started_at, status)
    values (now(), 'running')
    returning id into v_log_id;

    -- -------------------------------------------------------------------------
    -- 3a. Tombstones older than TTL -> hard-delete the message row entirely.
    --     `get_message_changes()` already emits message_tombstones as removed_ids,
    --     so peer devices evict them on next sync. Hard-delete here is safe.
    -- -------------------------------------------------------------------------
    delete from public.messages m
    using public.message_tombstones t
    where m.id = t.message_id
      and t.deleted_at <= now() - (v_tombstone_ttl_days || ' days')::interval;

    get diagnostics v_tombstones_deleted = row_count;

    delete from public.message_tombstones t
    where t.deleted_at <= now() - (v_tombstone_ttl_days || ' days')::interval;

    -- Keep delete-for-me markers for the lifetime of their messages. Their
    -- message_id/user_id foreign keys cascade when a message or account is
    -- actually deleted; deleting a live marker would restore the message in
    -- get_messages, search, previews, sync, and data export.

    -- -------------------------------------------------------------------------
    -- 3c. Storage orphan cleanup: chat-media objects without an attachment row.
    --     Requires storage.allow_delete_query = true (set inside transaction).
    -- -------------------------------------------------------------------------
    if v_storage_cleanup then
        perform set_config('storage.allow_delete_query', 'true', true);

        delete from storage.objects o
        where o.bucket_id = 'chat-media'
          and not exists (
              select 1
              from public.message_attachments a
              where a.storage_path = o.name
                 or a.thumbnail_path = o.name
          )
          and not exists (
              select 1
              from public.sticker_pack_items s
              where s.storage_path = o.name
          );

        get diagnostics v_storage_orphans_deleted = row_count;
    end if;

    -- -------------------------------------------------------------------------
    -- 4. Update audit row.
    -- -------------------------------------------------------------------------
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

-- CREATE OR REPLACE retains privileges on existing functions, but explicitly
-- preserve the owner-only access enforced by the previous security migration.
revoke execute on function public.retention_run() from public, anon, authenticated;

notify pgrst, 'reload schema';
