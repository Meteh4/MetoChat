-- Copyright MetoChat contributors.
-- Signed-in device sessions: the list of devices an account is signed in on, and remote sign-out
-- (ADR 0038).
--
-- Design notes:
-- * Supabase Auth (GoTrue) keeps the authoritative list in `auth.sessions`, one row per signed-in
--   device, and its JWT carries the `session_id` claim. That schema is not reachable from the
--   client, so `public.device_sessions` mirrors it with what only the app knows: a stable
--   installation id, a device name, the platform, and the OS/app versions. The name is nullable:
--   a session the app never registered on (or one that predates this migration) has none, and the
--   client shows its own localized neutral label rather than a noun invented here.
-- * The list is read from BOTH sources. Rows in `auth.sessions` without a mirror row are backfilled
--   on read (a device that signed in before this migration, or an OAuth session created in a
--   browser), so a stolen device is listed even if it never runs this version of the app; such a
--   row carries a platform inferred from the user agent and no name.
-- * Revoking a device revokes the whole refresh-token family of its GoTrue session
--   (`refresh_tokens` by `session_id`, GoTrue's `RevokeTokenFamily`) and deletes the session row
--   (`auth.sessions` by `id`, which is where GoTrue's own logout ends). Already-issued access
--   tokens (one hour, see `supabase/config.toml`) cannot be recalled by any client-side design:
--   PostgREST and Storage check them statically, so they stay valid until they expire; GoTrue and
--   this feature's RPCs reject them at once because the `session_id` claim no longer resolves.
-- * Every RPC re-checks the caller's own session against `auth.sessions`. A device that was signed
--   out remotely therefore discovers it on the next call (`MC028`) instead of showing a list it
--   must not trust.
-- * Nothing here is cached on the device: a security screen shows the server's answer, and shows
--   the failure when it has none (PROJECT_RULES R-OFF-10, online-only actions).
-- * Device names are written by the app and sanitized here (length and control characters), never
--   by trusting the platform to be well behaved.
-- * Rows of one account only. `auth_session_id` is unique; an account switch on the same
--   installation creates a new GoTrue session and therefore a new row.
-- * New error codes (keep in sync with `core/data/.../common/RemoteErrorCodes.kt`):
--     MC028 device_session_ended       (no session_id claim, or the session no longer exists)
--     MC029 device_session_not_found   (revoking a row that is not a live session of the caller)
--
-- Realtime: a change broadcasts `device_sessions_changed` on the user's private `inbox:<user_id>`
-- topic, so the other signed-in devices refresh their list immediately.

-- ---------------------------------------------------------------------------------------------
-- 1. The mirror table
-- ---------------------------------------------------------------------------------------------

create table public.device_sessions (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references public.profiles (id) on delete cascade,
    -- `auth.sessions.id` of the device. Unique: one GoTrue session belongs to one device.
    auth_session_id uuid not null,
    -- Stable id of the installation (generated once by the app and kept in device preferences).
    -- Null for a session backfilled from `auth.sessions`, which has not reported one yet.
    device_id text check (device_id is null or char_length(device_id) between 8 and 128),
    -- Name the installation reported. Null until it reports one (a session backfilled from
    -- `auth.sessions`, or a pre-migration session): the app shows a localized neutral label
    -- instead, so no user-facing English noun is ever stored here.
    device_name text check (device_name is null or char_length(device_name) between 1 and 80),
    -- 'unknown' covers a session backfilled from `auth.sessions` before its device reported in.
    platform text not null check (platform in ('android', 'ios', 'desktop', 'unknown')),
    os_version text check (os_version is null or char_length(os_version) <= 80),
    app_version text check (app_version is null or char_length(app_version) <= 40),
    created_at timestamptz not null default now(),
    last_seen_at timestamptz not null default now(),
    revoked_at timestamptz,
    revoked_reason text check (revoked_reason in ('user_revoked', 'signed_out', 'session_expired')),
    constraint device_sessions_auth_session_key unique (auth_session_id)
);

comment on table public.device_sessions is
    'Devices the signed-in account is (or was) signed in on. Written by the app through RPCs; the '
    'authoritative session itself lives in auth.sessions (ADR 0038).';

create index device_sessions_user_id_live_idx
    on public.device_sessions (user_id, last_seen_at desc)
    where revoked_at is null;

create index device_sessions_user_id_revoked_idx
    on public.device_sessions (user_id, revoked_at)
    where revoked_at is not null;

alter table public.device_sessions enable row level security;

revoke all on public.device_sessions from public, anon;
grant select on public.device_sessions to authenticated;

-- The screen reads the list through `list_device_sessions()` (which reconciles it first); the
-- policy exists so the row is readable for the owner and for the DSAR export worker.
create policy "Users can read their own device sessions"
    on public.device_sessions for select
    to authenticated
    using (user_id = (select auth.uid()));

-- There are deliberately no insert/update/delete policies: writes go through the RPCs below, so a
-- client can neither forge a device name for somebody else nor un-revoke a session.

-- ---------------------------------------------------------------------------------------------
-- 2. Helpers
-- ---------------------------------------------------------------------------------------------

-- GoTrue's access token carries the session it was issued for. `null` when the claim is absent or
-- malformed (a service-role token, or an environment with the claim disabled).
create or replace function public.current_auth_session_id()
returns uuid
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    raw text := coalesce(auth.jwt() ->> 'session_id', '');
begin
    if raw !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' then
        return null;
    end if;
    return raw::uuid;
end;
$$;

revoke execute on function public.current_auth_session_id() from public, anon, authenticated;

-- The live session of the caller. Raises MC028 when the token names no session, or names one that
-- has already been revoked — a device signed out elsewhere must not keep a list it cannot trust.
create or replace function public.require_auth_session()
returns uuid
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.current_auth_session_id();
    live boolean;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if session_id is null then
        raise exception 'device_session_ended' using errcode = 'MC028';
    end if;

    select exists (
        select 1
        from auth.sessions s
        where s.id = session_id
          and s.user_id = me
          and (s.not_after is null or s.not_after > now())
    ) into live;

    if not live then
        raise exception 'device_session_ended' using errcode = 'MC028';
    end if;
    return session_id;
end;
$$;

revoke execute on function public.require_auth_session() from public, anon, authenticated;

-- Fleet hygiene: rows whose GoTrue session is gone are closed, and closed rows are forgotten after
-- 30 days. Runs inside the list/register calls, so no scheduled job is needed.
create or replace function public.reconcile_device_sessions()
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
begin
    if me is null then
        return;
    end if;

    update public.device_sessions d
    set revoked_at = now(),
        revoked_reason = 'session_expired'
    where d.user_id = me
      and d.revoked_at is null
      and not exists (
          select 1
          from auth.sessions s
          where s.id = d.auth_session_id
            and s.user_id = me
            and (s.not_after is null or s.not_after > now())
      );

    delete from public.device_sessions d
    where d.user_id = me
      and d.revoked_at is not null
      and d.revoked_at < now() - interval '30 days';
end;
$$;

revoke execute on function public.reconcile_device_sessions() from public, anon, authenticated;

create or replace function public.backfilled_device_platform(p_user_agent text)
returns text
language plpgsql
immutable
set search_path = ''
as $$
declare
    agent text := lower(coalesce(p_user_agent, ''));
begin
    if agent like '%android%' then
        return 'android';
    elseif agent like '%iphone%' or agent like '%ipad%' or agent like '%ios%' then
        return 'ios';
    end if;
    return 'unknown';
end;
$$;

revoke execute on function public.backfilled_device_platform(text) from public, anon, authenticated;

-- Broadcast helper: private topic, so only the owner's devices receive it.
create or replace function public.handle_device_session_changed()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    perform public.broadcast_signal(
        'inbox:' || new.user_id::text,
        'device_sessions_changed',
        jsonb_build_object(
            'device_session_id', new.id,
            'revoked', new.revoked_at is not null
        )
    );
    return new;
end;
$$;

revoke execute on function public.handle_device_session_changed() from public, anon, authenticated;

-- Two triggers, not one: a row-level WHEN clause may not reference OLD on INSERT, and an
-- `update of ...` trigger fires whenever a listed column appears in the SET list — which the
-- registration upsert always does. The UPDATE one therefore also compares the values, so a
-- heartbeat-only write or a repeat registration with identical details broadcasts nothing.
create trigger device_sessions_after_insert
    after insert
    on public.device_sessions
    for each row
    execute function public.handle_device_session_changed();

create trigger device_sessions_after_update
    after update of device_name, platform, os_version, app_version, revoked_at
    on public.device_sessions
    for each row
    when (
        (old.device_name, old.platform, old.os_version, old.app_version, old.revoked_at)
        is distinct from
        (new.device_name, new.platform, new.os_version, new.app_version, new.revoked_at)
    )
    execute function public.handle_device_session_changed();

-- ---------------------------------------------------------------------------------------------
-- 3. Registration, heartbeat and listing
-- ---------------------------------------------------------------------------------------------

-- Called after sign-in (and when the installation's details change). Upserts the mirror row of the
-- caller's own GoTrue session and marks it seen.
create or replace function public.register_device_session(
    p_device_id text,
    p_device_name text,
    p_platform text,
    p_os_version text default null,
    p_app_version text default null
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    normalized_device_id text := nullif(btrim(coalesce(p_device_id, '')), '');
    normalized_name text := regexp_replace(btrim(coalesce(p_device_name, '')), '[[:cntrl:]]', '', 'g');
    normalized_platform text := lower(btrim(coalesce(p_platform, '')));
    normalized_os text := nullif(left(regexp_replace(btrim(coalesce(p_os_version, '')), '[[:cntrl:]]', '', 'g'), 80), '');
    normalized_app text := nullif(left(regexp_replace(btrim(coalesce(p_app_version, '')), '[[:cntrl:]]', '', 'g'), 40), '');
    written_rows integer;
begin
    if normalized_platform not in ('android', 'ios', 'desktop') then
        normalized_platform := 'unknown';
    end if;
    -- A name the app did not send stays NULL; the screen shows a localized neutral label.
    normalized_name := left(nullif(normalized_name, ''), 80);
    if normalized_device_id is not null and char_length(normalized_device_id) > 128 then
        normalized_device_id := left(normalized_device_id, 128);
    elseif normalized_device_id is not null and char_length(normalized_device_id) < 8 then
        -- A short string is not an installation id; the row is still a real session, just unnamed.
        normalized_device_id := null;
    end if;

    perform public.reconcile_device_sessions();

    -- The session row itself is read so `created_at` is the sign-in time, not the first launch of
    -- this version of the app. `require_auth_session()` above already proved the row exists.
    insert into public.device_sessions as d (
        user_id,
        auth_session_id,
        device_id,
        device_name,
        platform,
        os_version,
        app_version,
        created_at,
        last_seen_at
    )
    select
        me,
        s.id,
        normalized_device_id,
        normalized_name,
        normalized_platform,
        normalized_os,
        normalized_app,
        s.created_at,
        now()
    from auth.sessions s
    where s.id = session_id
      and s.user_id = me
    on conflict on constraint device_sessions_auth_session_key do update
        set device_id = excluded.device_id,
            device_name = excluded.device_name,
            platform = excluded.platform,
            os_version = excluded.os_version,
            app_version = excluded.app_version,
            last_seen_at = now(),
            revoked_at = null,
            revoked_reason = null
        where d.user_id = excluded.user_id;

    -- The insert selects from `auth.sessions`; if that row disappeared between
    -- `require_auth_session()` and here, nothing was written. The client must not believe it
    -- registered, so it is told the session ended instead of silently keeping a half state.
    get diagnostics written_rows = row_count;
    if written_rows = 0 then
        raise exception 'device_session_ended' using errcode = 'MC028';
    end if;
end;
$$;

comment on function public.register_device_session(text, text, text, text, text) is
    'Upserts the calling installation in public.device_sessions for its own GoTrue session (ADR 0038).';

-- Heartbeat: keeps `last_seen_at` honest without a write per request. Throttled server-side.
create or replace function public.touch_device_session()
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
begin
    update public.device_sessions d
    set last_seen_at = now()
    where d.user_id = me
      and d.auth_session_id = session_id
      and d.revoked_at is null
      and d.last_seen_at < now() - interval '60 seconds';
end;
$$;

-- The screen's single read: reconcile, backfill sessions the app has not reported yet, then return
-- every live device of the caller with `is_current` for the one holding this token.
create or replace function public.list_device_sessions()
returns table (
    id uuid,
    device_name text,
    platform text,
    os_version text,
    app_version text,
    created_at timestamptz,
    last_seen_at timestamptz,
    is_current boolean
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
begin
    perform public.reconcile_device_sessions();

    -- Everything GoTrue knows about and this table does not: a device that signed in before this
    -- migration, or a browser session. Listed (and revocable) from the first open of the screen.
    insert into public.device_sessions (
        user_id,
        auth_session_id,
        device_id,
        device_name,
        platform,
        created_at,
        last_seen_at
    )
    select
        me,
        s.id,
        null,
        null,
        public.backfilled_device_platform(s.user_agent),
        s.created_at,
        coalesce(s.refreshed_at, s.updated_at, s.created_at)
    from auth.sessions s
    where s.user_id = me
      and (s.not_after is null or s.not_after > now())
      and not exists (
          select 1 from public.device_sessions d where d.auth_session_id = s.id
      )
    on conflict on constraint device_sessions_auth_session_key do nothing;

    -- Opening the screen is activity of the current device.
    update public.device_sessions d
    set last_seen_at = now()
    where d.user_id = me
      and d.auth_session_id = session_id
      and d.revoked_at is null
      and d.last_seen_at < now() - interval '30 seconds';

    return query
    select
        d.id,
        d.device_name,
        d.platform,
        d.os_version,
        d.app_version,
        d.created_at,
        d.last_seen_at,
        d.auth_session_id = session_id
    from public.device_sessions d
    where d.user_id = me
      and d.revoked_at is null
    order by (d.auth_session_id = session_id) desc, d.last_seen_at desc, d.created_at desc;
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- 4. Remote sign-out
-- ---------------------------------------------------------------------------------------------

-- Revokes one device: the whole refresh-token family of its GoTrue session, the session itself, and
-- the mirror row. Also usable for the current device (the app then clears its local session).
create or replace function public.revoke_device_session(p_device_session_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    target public.device_sessions%rowtype;
begin
    perform public.require_auth_session();

    select *
    into target
    from public.device_sessions d
    where d.id = p_device_session_id
      and d.user_id = me
      and d.revoked_at is null
    for update;

    if not found then
        raise exception 'device_session_not_found' using errcode = 'MC029';
    end if;

    -- The refresh family first, then the session it belongs to: no token of it can be rotated.
    update auth.refresh_tokens rt
    set revoked = true,
        updated_at = now()
    where rt.session_id = target.auth_session_id
      and rt.user_id = me
      and rt.revoked = false;

    delete from auth.sessions s
    where s.id = target.auth_session_id
      and s.user_id = me;

    update public.device_sessions d
    set revoked_at = now(),
        revoked_reason = 'user_revoked'
    where d.id = target.id;
end;
$$;

comment on function public.revoke_device_session(uuid) is
    'Signs one device out by revoking its refresh-token family and deleting its GoTrue session '
    '(ADR 0038).';

-- "Sign out all other devices": one tap for the lost-phone case. Returns how many were ended.
--
-- It works on `auth.sessions` itself, not on the mirror rows, so a device that has never opened
-- the list (or a browser session) is ended too: the point of this action is that nothing but this
-- device survives it.
create or replace function public.revoke_other_device_sessions()
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    current_session_id uuid := public.require_auth_session();
    revoked_count integer := 0;
begin
    perform public.reconcile_device_sessions();

    -- Tokens, then sessions, for every session but this one.
    update auth.refresh_tokens rt
    set revoked = true,
        updated_at = now()
    where rt.user_id = me
      and rt.revoked = false
      and rt.session_id is distinct from current_session_id;

    with ended as (
        delete from auth.sessions s
        where s.user_id = me
          and s.id <> current_session_id
        returning 1
    )
    select count(*) into revoked_count from ended;

    update public.device_sessions d
    set revoked_at = now(),
        revoked_reason = 'user_revoked'
    where d.user_id = me
      and d.revoked_at is null
      and d.auth_session_id <> current_session_id;

    return revoked_count;
end;
$$;

comment on function public.revoke_other_device_sessions() is
    'Signs every other device of the caller out, keeping the current one (ADR 0038).';

-- ---------------------------------------------------------------------------------------------
-- 5. Function permissions
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.register_device_session(text, text, text, text, text) from public, anon;
revoke execute on function public.touch_device_session() from public, anon;
revoke execute on function public.list_device_sessions() from public, anon;
revoke execute on function public.revoke_device_session(uuid) from public, anon;
revoke execute on function public.revoke_other_device_sessions() from public, anon;

grant execute on function public.register_device_session(text, text, text, text, text) to authenticated;
grant execute on function public.touch_device_session() to authenticated;
grant execute on function public.list_device_sessions() to authenticated;
grant execute on function public.revoke_device_session(uuid) to authenticated;
grant execute on function public.revoke_other_device_sessions() to authenticated;

-- Account deletion (ADR 0036/0037) removes the rows through `profiles ... on delete cascade`.
-- Their GoTrue sessions are deleted with `auth.users` by the auth schema's own cascade.

-- ---------------------------------------------------------------------------------------------
-- 6. Retention (best effort)
-- ---------------------------------------------------------------------------------------------
--
-- `reconcile_device_sessions()` already forgets closed rows older than 30 days, but only for the
-- account that happens to call it. An account that never comes back would keep its tombstones
-- forever, so a daily sweep does the rest when the project has `pg_cron` (Supabase ships it).
-- Without the extension nothing breaks: the per-caller purge is the fallback, and this block
-- leaves a notice instead of failing the migration.

do $retention$
begin
    if exists (select 1 from pg_extension where extname = 'pg_cron') then
        if not exists (select 1 from cron.job where jobname = 'purge_revoked_device_sessions') then
            perform cron.schedule(
                'purge_revoked_device_sessions',
                '30 4 * * *',
                $job$delete from public.device_sessions where revoked_at < now() - interval '30 days'$job$
            );
        end if;
    else
        raise notice 'pg_cron is not enabled; revoked device sessions are purged when their owner next opens Devices.';
    end if;
exception when others then
    raise notice 'Could not schedule the device-session retention job: %', sqlerrm;
end;
$retention$;

notify pgrst, 'reload schema';
