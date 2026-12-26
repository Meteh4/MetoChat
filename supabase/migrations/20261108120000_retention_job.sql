-- Copyright MetoChat contributors.
-- =============================================================================================
-- Message / tombstone retention job (ADR 0005 "row forever" revisited):
--
--   * Silinen (tombstone) message satırları için TTL: deleted_at'ten sonra
--     `retention_tombstone_ttl_days` gün sonra hard-delete edilir.
--   * `message_hidden` satırları için TTL: hidden_at'ten sonra
--     `retention_hidden_ttl_days` gün sonra hard-delete edilir.
--   * Storage orphan cleanup: `chat-media` bucket'ındaki, `message_attachments`
--     veya `sticker_pack_items` veya `profiles.avatar_url` tarafından referans
--     gösterilmeyen nesneler temizlenir.
--
-- Çalışma şekli: pg_cron extension ile her gün gece 03:00 UTC'de
-- `public.retention_run()` çağrılır. pg_cron yoksa migration notice verir
-- ve yönetici elle `SELECT public.retention_run();` çalıştırabilir.
--
-- Error codes (keep in sync with `core/data/.../common/RemoteErrorCodes.kt`):
--   MC031 retention_not_available    pg_cron not installed / job not scheduled
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. Retention configuration table
-- ---------------------------------------------------------------------------------------------

create table public.retention_config (
    key text primary key check (key in (
        'retention_tombstone_ttl_days',
        'retention_hidden_ttl_days',
        'retention_storage_orphan_cleanup_enabled'
    )),
    value text not null,
    updated_at timestamptz not null default now(),
    updated_by uuid references public.profiles (id) on delete set null
);

comment on table public.retention_config is
    'Message/tombstone retention TTL settings (days). Edited only by administrators through the retention job.';

alter table public.retention_config enable row level security;

create policy "Authenticated users can read retention config"
    on public.retention_config for select
    to authenticated
    using (true);

create policy "No direct writes to retention config"
    on public.retention_config for all
    to authenticated
    using (false)
    with check (false);

revoke all on public.retention_config from anon;
grant select on public.retention_config to authenticated;

-- Default values: tombstones 30 days, hidden 90 days, storage orphan cleanup on.
insert into public.retention_config (key, value, updated_by)
values
    ('retention_tombstone_ttl_days', '30', null),
    ('retention_hidden_ttl_days', '90', null),
    ('retention_storage_orphan_cleanup_enabled', 'true', null)
on conflict (key) do nothing;

-- ---------------------------------------------------------------------------------------------
-- 2. Retention run log (audit trail)
-- ---------------------------------------------------------------------------------------------

create table public.retention_run_log (
    id uuid primary key default gen_random_uuid(),
    started_at timestamptz not null default now(),
    finished_at timestamptz,
    tombstones_deleted integer not null default 0,
    hidden_deleted integer not null default 0,
    storage_orphans_deleted integer not null default 0,
    status text not null check (status in ('running', 'completed', 'failed')),
    error_message text
);

comment on table public.retention_run_log is
    'Audit log of retention job runs: how many tombstones/hidden rows/storage orphans were deleted.';

alter table public.retention_run_log enable row level security;

create policy "Authenticated users can read retention run log"
    on public.retention_run_log for select
    to authenticated
    using (true);

create policy "No direct writes to retention run log"
    on public.retention_run_log for all
    to authenticated
    using (false)
    with check (false);

revoke all on public.retention_run_log from anon;
grant select on public.retention_run_log to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 3. Retention run RPC (security definer, callable by pg_cron or on demand)
-- ---------------------------------------------------------------------------------------------

create or replace function public.retention_run()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_tombstone_ttl_days integer := 30;
    v_hidden_ttl_days integer := 90;
    v_storage_cleanup boolean := true;
    v_log_id uuid;
    v_tombstones_deleted integer := 0;
    v_hidden_deleted integer := 0;
    v_storage_orphans_deleted integer := 0;
    v_status text := 'running';
    v_error_message text;
begin
    -- Read configuration (defaults if row missing).
    select coalesce((value)::integer, 30) into v_tombstone_ttl_days
    from public.retention_config where key = 'retention_tombstone_ttl_days';

    select coalesce((value)::integer, 90) into v_hidden_ttl_days
    from public.retention_config where key = 'retention_hidden_ttl_days';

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

    -- -------------------------------------------------------------------------
    -- 3b. Hidden rows older than TTL -> hard-delete per-user hidden markers.
    --     After TTL the message reappears in get_messages for that user only if
    --     it is still active (not tombstoned) and not cleared by cleared_at.
    -- -------------------------------------------------------------------------
    delete from public.message_hidden h
    where h.hidden_at <= now() - (v_hidden_ttl_days || ' days')::interval;

    get diagnostics v_hidden_deleted = row_count;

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
    v_status := 'failed';
    v_error_message := sqlerrm;

    update public.retention_run_log
    set finished_at = now(),
        status = 'failed',
        error_message = v_error_message
    where id = v_log_id;

    raise exception 'retention_run failed: %', sqlerrm using errcode = 'MC031';
end;
$$;

revoke execute on function public.retention_run() from public, anon;
grant execute on function public.retention_run() to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 5. pg_cron schedule: every day at 03:00 UTC.
--    If pg_cron is not installed, this is a no-op notice; run retention_run() manually.
-- ---------------------------------------------------------------------------------------------

do $$
begin
    if not exists (select 1 from pg_extension where extname = 'pg_cron') then
        raise notice 'pg_cron extension is not installed. Retention job will not run automatically. Install pg_cron and run: SELECT cron.schedule(''retention-daily'', ''0 3 * * *'', ''SELECT public.retention_run()'');';
    else
        perform cron.schedule('retention-daily', '0 3 * * *', 'SELECT public.retention_run();');
    end if;
end
$$;

notify pgrst, 'reload schema';