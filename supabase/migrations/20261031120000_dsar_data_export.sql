-- Copyright MetoChat contributors.
-- =============================================================================================
-- DSAR data export (right of access & data portability, ADR 0037):
--
--   1. `public.dsar_export_jobs`: asynchronous per-user export job state machine (`pending` ->
--      `processing` -> `ready` / `expired` / `failed`) with delivery method (`in_app` or `email`),
--      24-hour archive TTL (`expires_at`), and `SELECT`-only RLS for the authenticated owner.
--   2. `dsar-exports` private Storage bucket (100 MiB max, `application/zip` / `application/json`)
--      with an RLS policy permitting downloads only while the matching job is `ready` and not yet
--      expired.
--   3. Realtime broadcast trigger (`handle_dsar_export_job_changed`) emitting `data_export_changed`
--      on the user's private `inbox:<user_id>` topic whenever a job is created or changes state.
--   4. `public.dispatch_data_export_job(p_job_id)`: best-effort `pg_net` webhook dispatcher to the
--      `export-user-data` Edge Function.
--   5. `public.get_latest_data_export_job()` and `public.request_data_export(p_delivery_method)`:
--      `security definer` RPCs enforcing atomic concurrency locking, stale-job cleanup, expired
--      archive Storage purge, and the 24-hour per-user export rate limit.
--   6. `public.delete_account(p_email, p_code)`: updated to purge `dsar-exports` objects and
--      `dsar_export_jobs` rows during right-to-be-forgotten erasure (ADR 0036).
--
-- Error codes (keep in sync with `core/data/.../common/RemoteErrorCodes.kt`):
--   MC401 not_authenticated                    caller is not signed in
--   MC024 dsar_export_rate_limited             a data export was already requested within 24 hours
--   MC025 dsar_export_in_progress              an export job is already pending or processing
--   MC026 dsar_export_expired                  the requested export archive has expired
--   MC027 dsar_export_invalid_delivery_method  delivery method is neither 'in_app' nor 'email'
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. Asynchronous DSAR export jobs table & RLS
-- ---------------------------------------------------------------------------------------------

create table public.dsar_export_jobs (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references public.profiles (id) on delete cascade,
    delivery_method text not null check (delivery_method in ('in_app', 'email')),
    status text not null check (status in ('pending', 'processing', 'ready', 'expired', 'failed')),
    storage_path text,
    file_name text,
    size_bytes bigint check (size_bytes is null or size_bytes >= 0),
    error_code text,
    requested_at timestamptz not null default now(),
    completed_at timestamptz,
    expires_at timestamptz,
    email_sent_at timestamptz
);

comment on table public.dsar_export_jobs is
    'Asynchronous DSAR data export jobs per user (ADR 0037). Mutated only via security-definer RPCs and the export-user-data Edge Function.';

create index dsar_export_jobs_user_requested_idx
    on public.dsar_export_jobs (user_id, requested_at desc, id desc);

create unique index dsar_export_jobs_one_active_per_user_idx
    on public.dsar_export_jobs (user_id)
    where status in ('pending', 'processing');

create index dsar_export_jobs_active_expires_idx
    on public.dsar_export_jobs (status, expires_at, requested_at)
    where status in ('pending', 'processing', 'ready');

alter table public.dsar_export_jobs enable row level security;

revoke all on public.dsar_export_jobs from public, anon;
grant select on public.dsar_export_jobs to authenticated;

create policy "Users can read their own data export jobs"
    on public.dsar_export_jobs for select
    to authenticated
    using (user_id = (select auth.uid()));

-- ---------------------------------------------------------------------------------------------
-- 2. Private `dsar-exports` Storage bucket & time-bounded download RLS
-- ---------------------------------------------------------------------------------------------

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
    'dsar-exports',
    'dsar-exports',
    false,
    104857600,
    array['application/zip', 'application/json']
)
on conflict (id) do update
    set public = excluded.public,
        file_size_limit = excluded.file_size_limit,
        allowed_mime_types = excluded.allowed_mime_types;

create policy "Users can download their own data exports"
    on storage.objects for select
    to authenticated
    using (
        bucket_id = 'dsar-exports'
        and (storage.foldername(name))[1] = (select auth.uid())::text
        and exists (
            select 1
            from public.dsar_export_jobs j
            where j.user_id = (select auth.uid())
              and j.storage_path = storage.objects.name
              and j.status = 'ready'
              and (j.expires_at is null or j.expires_at > now())
        )
    );

-- ---------------------------------------------------------------------------------------------
-- 3. Realtime broadcast trigger on `inbox:<user_id>`
-- ---------------------------------------------------------------------------------------------

create or replace function public.handle_dsar_export_job_changed()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if tg_op = 'INSERT' or old.status is distinct from new.status or old.email_sent_at is distinct from new.email_sent_at then
        perform public.broadcast_signal(
            'inbox:' || new.user_id::text,
            'data_export_changed',
            jsonb_build_object(
                'job_id', new.id,
                'status', new.status
            )
        );
    end if;
    return new;
end;
$$;

revoke execute on function public.handle_dsar_export_job_changed() from public, anon, authenticated;

create trigger dsar_export_jobs_after_change
    after insert or update on public.dsar_export_jobs
    for each row
    execute function public.handle_dsar_export_job_changed();

-- ---------------------------------------------------------------------------------------------
-- 4. Best-effort `pg_net` webhook dispatch to `export-user-data`
-- ---------------------------------------------------------------------------------------------

create or replace function public.dispatch_data_export_job(p_job_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    endpoint text;
    push_endpoint text;
    secret text;
begin
    select decrypted_secret into endpoint
    from vault.decrypted_secrets
    where name = 'data_export_worker_url';

    if endpoint is null then
        select decrypted_secret into push_endpoint
        from vault.decrypted_secrets
        where name = 'notification_push_url';

        if push_endpoint is not null then
            endpoint := regexp_replace(push_endpoint, '/send-push/?$', '/export-user-data');
        end if;
    end if;

    select decrypted_secret into secret
    from vault.decrypted_secrets
    where name = 'notification_push_secret';

    if endpoint is null or secret is null then
        raise warning
            'dsar: data_export_worker_url / notification_push_secret are missing in Vault; '
            'relying on client worker trigger for job %',
            p_job_id;
        return;
    end if;

    perform net.http_post(
        url := endpoint,
        headers := jsonb_build_object(
            'Content-Type', 'application/json',
            'x-metochat-push-secret', secret
        ),
        body := jsonb_build_object(
            'job_id', p_job_id
        ),
        timeout_milliseconds := 5000
    );
exception when others then
    -- Never fail the RPC that recorded the export request; the client also nudges the worker.
    raise warning 'dispatch_data_export_job(%) failed: %', p_job_id, sqlerrm;
end;
$$;

revoke execute on function public.dispatch_data_export_job(uuid) from public, anon, authenticated;

-- ---------------------------------------------------------------------------------------------
-- 5. Housekeeping & JSON formatting helpers
-- ---------------------------------------------------------------------------------------------

create or replace function public.reconcile_user_data_export_jobs(p_user_id uuid default null)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_expired_paths text[];
begin
    -- Mark any ready jobs whose 24-hour window has elapsed as expired and purge their archives
    -- across all accounts so dormant users' archives are also removed (GDPR Art. 5(1)(e)).
    with newly_expired as (
        update public.dsar_export_jobs j
        set status = 'expired'
        where j.status = 'ready'
          and j.expires_at is not null
          and j.expires_at <= now()
        returning j.storage_path
    )
    select coalesce(array_agg(storage_path) filter (where storage_path is not null), '{}'::text[])
    into v_expired_paths
    from newly_expired;

    if cardinality(v_expired_paths) > 0 then
        perform set_config('storage.allow_delete_query', 'true', true);
        delete from storage.objects o
        where o.bucket_id = 'dsar-exports'
          and o.name = any (v_expired_paths);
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

revoke execute on function public.reconcile_user_data_export_jobs(uuid) from public, anon, authenticated;
grant execute on function public.reconcile_user_data_export_jobs(uuid) to service_role;

create or replace function public.format_dsar_export_job(
    p_job public.dsar_export_jobs,
    p_next_allowed_at timestamptz
)
returns jsonb
language sql
immutable
set search_path = ''
as $$
    select jsonb_build_object(
        'id', p_job.id,
        'user_id', p_job.user_id,
        'delivery_method', p_job.delivery_method,
        'status', p_job.status,
        'storage_path', p_job.storage_path,
        'file_name', p_job.file_name,
        'size_bytes', p_job.size_bytes,
        'error_code', p_job.error_code,
        'requested_at', p_job.requested_at,
        'completed_at', p_job.completed_at,
        'expires_at', p_job.expires_at,
        'email_sent_at', p_job.email_sent_at,
        'next_allowed_request_at', p_next_allowed_at
    );
$$;

revoke execute on function public.format_dsar_export_job(public.dsar_export_jobs, timestamptz) from public, anon, authenticated;

-- ---------------------------------------------------------------------------------------------
-- 6. Client RPCs: `get_latest_data_export_job` and `request_data_export`
-- ---------------------------------------------------------------------------------------------

create or replace function public.get_latest_data_export_job()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    v_latest public.dsar_export_jobs;
    v_last_quota_request timestamptz;
    v_next_allowed_at timestamptz;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    perform public.reconcile_user_data_export_jobs(me);

    select j.*
    into v_latest
    from public.dsar_export_jobs j
    where j.user_id = me
    order by j.requested_at desc, j.id desc
    limit 1;

    if not found then
        return null;
    end if;

    select max(j.requested_at)
    into v_last_quota_request
    from public.dsar_export_jobs j
    where j.user_id = me
      and j.status in ('pending', 'processing', 'ready', 'expired')
      and j.requested_at > now() - interval '24 hours';

    if v_last_quota_request is not null then
        v_next_allowed_at := v_last_quota_request + interval '24 hours';
    end if;

    return public.format_dsar_export_job(v_latest, v_next_allowed_at);
end;
$$;

comment on function public.get_latest_data_export_job() is
    'Returns the signed-in user''s most recent DSAR data export job (and next allowed request time), reconciling expired or timed-out jobs first (ADR 0037).';

revoke execute on function public.get_latest_data_export_job() from public, anon;
grant execute on function public.get_latest_data_export_job() to authenticated;

create or replace function public.request_data_export(
    p_delivery_method text default 'in_app'
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    v_method text := lower(btrim(coalesce(p_delivery_method, '')));
    v_job public.dsar_export_jobs;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    if v_method not in ('in_app', 'email') then
        raise exception 'dsar_export_invalid_delivery_method' using errcode = 'MC027';
    end if;

    -- Serialize concurrent export requests for this account.
    perform 1
    from public.profiles p
    where p.id = me
    for update;

    if not found then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    perform public.reconcile_user_data_export_jobs(me);

    if exists (
        select 1
        from public.dsar_export_jobs j
        where j.user_id = me
          and j.status in ('pending', 'processing')
    ) then
        raise exception 'dsar_export_in_progress' using errcode = 'MC025';
    end if;

    if exists (
        select 1
        from public.dsar_export_jobs j
        where j.user_id = me
          and j.status in ('pending', 'processing', 'ready', 'expired')
          and j.requested_at > now() - interval '24 hours'
    ) then
        raise exception 'dsar_export_rate_limited' using errcode = 'MC024';
    end if;

    insert into public.dsar_export_jobs (
        user_id,
        delivery_method,
        status,
        requested_at
    )
    values (
        me,
        v_method,
        'pending',
        now()
    )
    returning * into v_job;

    perform public.dispatch_data_export_job(v_job.id);

    return public.format_dsar_export_job(v_job, v_job.requested_at + interval '24 hours');
end;
$$;

comment on function public.request_data_export(text) is
    'Enqueues an asynchronous DSAR data export job for the signed-in user, enforcing a 1-per-24-hours rate limit (MC024) and single-active-job guard (MC025) (ADR 0037).';

revoke execute on function public.request_data_export(text) from public, anon;
grant execute on function public.request_data_export(text) to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 7. Update `delete_account` (ADR 0036) to purge `dsar-exports` and `dsar_export_jobs`
-- ---------------------------------------------------------------------------------------------

create or replace function public.delete_account(
    p_email text,
    p_code text
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    v_email text := lower(btrim(coalesce(p_email, '')));
    v_code text := regexp_replace(coalesce(p_code, ''), '[[:space:]]+', '', 'g');
    v_user_email text;
    v_reauth_token text;
    v_reauth_sent_at timestamptz;
    v_token_hash text;
    v_username text;
    v_display_label text;
    v_deleted_conversations uuid[] := '{}'::uuid[];
    v_surviving_groups uuid[] := '{}'::uuid[];
    v_affected_conversations uuid[] := '{}'::uuid[];
    v_conv record;
    v_conv_id uuid;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    select lower(btrim(coalesce(u.email, ''))), u.reauthentication_token, u.reauthentication_sent_at
    into v_user_email, v_reauth_token, v_reauth_sent_at
    from auth.users u
    where u.id = me
    for update;

    if not found then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    if v_email = '' or v_user_email = '' or v_email <> v_user_email then
        raise exception 'account_deletion_email_mismatch' using errcode = 'MC022';
    end if;

    if v_code !~ '^[0-9]{6,10}$' then
        raise exception 'account_deletion_invalid_code' using errcode = 'MC023';
    end if;

    v_token_hash := encode(
        extensions.digest(convert_to(v_user_email || v_code, 'UTF8'), 'sha224'),
        'hex'
    );

    if not (
        (
            coalesce(v_reauth_token, '') <> ''
            and v_reauth_token = v_token_hash
            and v_reauth_sent_at is not null
            and v_reauth_sent_at >= now() - interval '15 minutes'
        )
        or exists (
            select 1
            from auth.one_time_tokens ott
            where ott.user_id = me
              and ott.token_type = 'reauthentication_token'::auth.one_time_token_type
              and ott.token_hash = v_token_hash
              and ott.created_at >= now() - interval '15 minutes'
        )
    ) then
        raise exception 'account_deletion_invalid_code' using errcode = 'MC023';
    end if;

    select p.username, coalesce(nullif(btrim(p.display_name), ''), '@' || p.username)
    into v_username, v_display_label
    from public.profiles p
    where p.id = me;

    -- Lock every conversation the user participates in (deterministic order avoids deadlocks).
    for v_conv in
        select c.id, c.kind
        from public.conversations c
        where exists (
            select 1
            from public.conversation_participants cp
            where cp.conversation_id = c.id
              and cp.user_id = me
        )
        order by c.id
        for update
    loop
        if v_conv.kind = 'direct' or not exists (
            select 1
            from public.conversation_participants cp
            where cp.conversation_id = v_conv.id
              and cp.user_id <> me
        ) then
            v_deleted_conversations := array_append(v_deleted_conversations, v_conv.id);
            perform public.signal_conversation_participants(v_conv.id);
            perform public.broadcast_signal(
                'conversation:' || v_conv.id,
                'messages_changed',
                jsonb_build_object('conversation_id', v_conv.id)
            );
        else
            v_surviving_groups := array_append(v_surviving_groups, v_conv.id);
        end if;
    end loop;

    -- Collect all surviving conversations whose messages, reactions, or poll votes change.
    select coalesce(array_agg(distinct sub.conversation_id), '{}'::uuid[])
    into v_affected_conversations
    from (
        select unnest(v_surviving_groups) as conversation_id
        union
        select m.conversation_id
        from public.messages m
        where m.conversation_id <> all (v_deleted_conversations)
          and (
              m.sender_id = me
              or public.is_system_event_for_user(m.kind, m.body, me, v_username, v_display_label)
          )
        union
        select m.conversation_id
        from public.message_reactions r
        join public.messages m on m.id = r.message_id
        where r.user_id = me
          and m.conversation_id <> all (v_deleted_conversations)
        union
        select m.conversation_id
        from public.message_poll_votes v
        join public.messages m on m.id = v.message_id
        where v.user_id = me
          and m.conversation_id <> all (v_deleted_conversations)
    ) sub;

    -- Leave surviving group conversations and promote the longest-standing member if no admin remains.
    foreach v_conv_id in array v_surviving_groups
    loop
        delete from public.conversation_participants cp
        where cp.conversation_id = v_conv_id
          and cp.user_id = me;

        if exists (
            select 1
            from public.conversation_participants cp
            where cp.conversation_id = v_conv_id
        ) and not exists (
            select 1
            from public.conversation_participants cp
            where cp.conversation_id = v_conv_id
              and cp.role = 'admin'
        ) then
            update public.conversation_participants
            set role = 'admin'
            where conversation_id = v_conv_id
              and user_id = (
                  select cp.user_id
                  from public.conversation_participants cp
                  where cp.conversation_id = v_conv_id
                  order by cp.joined_at asc, cp.user_id asc
                  limit 1
              );
        end if;
    end loop;

    -- Clear group photo references that point into the deleting user's Storage folder.
    update public.conversations c
    set group_photo_path = null
    where c.kind = 'group'
      and c.group_photo_path is not null
      and c.id <> all (v_deleted_conversations)
      and (storage.foldername(c.group_photo_path))[2] = me::text;

    -- Allow direct deletion from `storage.objects` within this transaction (`storage.protect_delete`).
    perform set_config('storage.allow_delete_query', 'true', true);

    delete from storage.objects o
    where o.bucket_id in ('avatars', 'sticker-library', 'dsar-exports')
      and (
          o.owner = me
          or o.owner_id = me::text
          or (storage.foldername(o.name))[1] = me::text
      );

    delete from storage.objects o
    where o.bucket_id = 'chat-media'
      and (
          o.owner = me
          or o.owner_id = me::text
          or (storage.foldername(o.name))[2] = me::text
          or (storage.foldername(o.name))[1] = any (
              select d::text from unnest(v_deleted_conversations) as d
          )
          or exists (
              select 1
              from public.message_attachments a
              join public.messages m on m.id = a.message_id
              where m.sender_id = me
                and (a.storage_path = o.name or a.thumbnail_path = o.name)
          )
      );

    -- Record PII-free sync tombstones for messages removed from surviving conversations.
    insert into public.message_tombstones (message_id, conversation_id, deleted_at)
    select m.id, m.conversation_id, now()
    from public.messages m
    where m.conversation_id <> all (v_deleted_conversations)
      and (
          m.sender_id = me
          or public.is_system_event_for_user(m.kind, m.body, me, v_username, v_display_label)
      )
    on conflict (message_id) do update
        set deleted_at = excluded.deleted_at;

    -- Scrub reply quotes on surviving messages that quoted any message being removed.
    update public.messages quoting
    set reply_to_id = null,
        updated_at = now()
    where quoting.reply_to_id is not null
      and quoting.conversation_id <> all (v_deleted_conversations)
      and exists (
          select 1
          from public.messages target
          where target.id = quoting.reply_to_id
            and (
                target.sender_id = me
                or public.is_system_event_for_user(target.kind, target.body, me, v_username, v_display_label)
            )
      );

    -- Bump `updated_at` on surviving messages where the user reacted or voted in a poll.
    update public.messages m
    set updated_at = now()
    where m.conversation_id <> all (v_deleted_conversations)
      and m.sender_id <> me
      and (
          exists (
              select 1
              from public.message_reactions r
              where r.message_id = m.id
                and r.user_id = me
          )
          or exists (
              select 1
              from public.message_poll_votes v
              where v.message_id = m.id
                and v.user_id = me
          )
      );

    delete from public.message_reactions where user_id = me;
    delete from public.message_poll_votes where user_id = me;
    delete from public.message_stars where user_id = me;
    delete from public.message_hidden where user_id = me;

    -- Hard-delete the user's messages and membership system events naming the user.
    delete from public.messages m
    where m.sender_id = me
       or public.is_system_event_for_user(m.kind, m.body, me, v_username, v_display_label);

    -- Delete direct conversations and now-empty group conversations in full.
    if cardinality(v_deleted_conversations) > 0 then
        delete from public.conversations c
        where c.id = any (v_deleted_conversations);
    end if;

    -- Refresh `last_message_at` and signal surviving affected conversations.
    foreach v_conv_id in array v_affected_conversations
    loop
        if exists (select 1 from public.conversations c where c.id = v_conv_id) then
            update public.conversations c
            set last_message_at = (
                select max(m.created_at)
                from public.messages m
                where m.conversation_id = c.id
            )
            where c.id = v_conv_id;

            perform public.broadcast_signal(
                'conversation:' || v_conv_id,
                'messages_changed',
                jsonb_build_object('conversation_id', v_conv_id)
            );
            perform public.signal_conversation_participants(v_conv_id);
        end if;
    end loop;

    -- Emit Realtime UPDATE events before hard-deleting relationship rows so connected peers'
    -- RLS-filtered Postgres Changes subscriptions (`friendshipChanges`, `blockChanges`) fire
    -- immediately and evict the deleted user from local caches (`20261025120000_user_relationships.sql`).
    update public.user_blocks
    set unblocked_at = now()
    where (blocker_id = me or blocked_id = me)
      and unblocked_at is null;

    update public.friendships
    set status = 'declined',
        responded_at = now()
    where (requester_id = me or addressee_id = me)
      and status <> 'declined';

    -- Erase DSAR exports, push tokens, preferences, sticker backups, reports, blocks, friendships, profile, and auth user.
    delete from public.dsar_export_jobs where user_id = me;
    delete from public.device_tokens where user_id = me;
    delete from public.notification_preferences where user_id = me;
    delete from public.sticker_pack_items where user_id = me;
    delete from public.sticker_packs where user_id = me;
    delete from public.user_reports where reporter_id = me or reported_id = me;
    delete from public.user_blocks where blocker_id = me or blocked_id = me;
    delete from public.friendships where requester_id = me or addressee_id = me;
    delete from public.conversation_participants where user_id = me;
    delete from public.profiles where id = me;
    delete from auth.users where id = me;
end;
$$;

comment on function public.delete_account(text, text) is
    'Permanently deletes the signed-in user''s account and all associated data (including DSAR exports) after verifying their email and reauthentication OTP code (ADR 0036, ADR 0037).';

revoke execute on function public.delete_account(text, text) from public, anon;
grant execute on function public.delete_account(text, text) to authenticated;

notify pgrst, 'reload schema';
