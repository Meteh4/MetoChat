-- Copyright MetoChat contributors.
-- Last-seen presence and visibility privacy (ADR 0039).
--
-- Keeps presence timestamps and visibility settings out of `public.profiles` (`SELECT using (true)`),
-- so no signed-in client can query raw peer timestamps over PostgREST. Every peer read goes through
-- `public.get_peer_presence(uuid[])` and `public.can_view_presence(uuid, uuid)`, which enforce:
--   1. Bidirectional block isolation (`public.users_block_each_other`) ahead of everything else.
--   2. Reciprocity (`visibility = 'nobody'` withholds others' online and last-seen state too).
--   3. Target audience (`'everyone'`, `'friends'`, `'nobody'`).
--   4. Finite server-side heartbeat leases (`lease_expires_at`) plus explicit disconnect.

-- ---------------------------------------------------------------------------
-- 1. Table, constraints, partial TTL index, backfill, and row-level security
-- ---------------------------------------------------------------------------

create table public.user_presence (
    user_id uuid primary key references public.profiles (id) on delete cascade,
    visibility text not null default 'everyone'
        constraint user_presence_visibility_check
        check (visibility in ('everyone', 'friends', 'nobody')),
    is_online boolean not null default false,
    last_seen_at timestamptz,
    lease_expires_at timestamptz,
    updated_at timestamptz not null default now(),
    constraint user_presence_lease_consistency_check
        check (not is_online or lease_expires_at is not null)
);

create index user_presence_active_lease_idx
    on public.user_presence (lease_expires_at)
    where is_online = true;

create trigger user_presence_set_updated_at
    before update on public.user_presence
    for each row execute function public.set_updated_at();

insert into public.user_presence (user_id, visibility, is_online, last_seen_at, lease_expires_at)
select p.id, 'everyone', false, null, null
from public.profiles p
on conflict (user_id) do nothing;

alter table public.user_presence enable row level security;

revoke all on public.user_presence from public, anon;
grant select on public.user_presence to authenticated;

create policy "Users can view their own presence settings"
    on public.user_presence for select
    to authenticated
    using (user_id = (select auth.uid()));

comment on table public.user_presence is
    'Per-user presence lease (`is_online`, `lease_expires_at`), `last_seen_at`, and audience visibility (ADR 0039).';
comment on column public.user_presence.visibility is
    'Audience allowed to view online status and last_seen_at: everyone, friends, or nobody.';
comment on column public.user_presence.is_online is
    'Whether the user actively holds a non-expired presence lease (`lease_expires_at > now()`).';
comment on column public.user_presence.last_seen_at is
    'Server timestamp of the latest confirmed foreground heartbeat or clean disconnect.';
comment on column public.user_presence.lease_expires_at is
    'Server timestamp when an unrenewed online session transitions to offline without client cooperation.';

-- Ensure newly created profiles receive a default row immediately as well.
create or replace function public.seed_user_presence_for_new_profile()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    insert into public.user_presence (user_id, visibility, is_online, last_seen_at, lease_expires_at)
    values (new.id, 'everyone', false, null, null)
    on conflict (user_id) do nothing;
    return new;
end;
$$;

create trigger profiles_seed_user_presence
    after insert on public.profiles
    for each row execute function public.seed_user_presence_for_new_profile();

-- ---------------------------------------------------------------------------
-- 2. Privacy & Realtime authorization helpers
-- ---------------------------------------------------------------------------

create or replace function public.can_view_presence(
    p_viewer_id uuid,
    p_target_id uuid
)
returns boolean
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_viewer_visibility text;
    v_target_visibility text;
begin
    if p_viewer_id is null or p_target_id is null then
        return false;
    end if;

    if p_viewer_id = p_target_id then
        return true;
    end if;

    -- Blocks supersede every visibility setting and every accepted friendship.
    if public.users_block_each_other(p_viewer_id, p_target_id) then
        return false;
    end if;

    -- Reciprocity: hiding presence from everyone also hides other people's presence.
    select coalesce(up.visibility, 'everyone')
      into v_viewer_visibility
      from (select 1) as seed
      left join public.user_presence up on up.user_id = p_viewer_id;

    if v_viewer_visibility = 'nobody' then
        return false;
    end if;

    select coalesce(up.visibility, 'everyone')
      into v_target_visibility
      from (select 1) as seed
      left join public.user_presence up on up.user_id = p_target_id;

    if v_target_visibility = 'nobody' then
        return false;
    end if;

    if v_target_visibility = 'everyone' then
        return true;
    end if;

    return exists (
        select 1
          from public.friendships f
         where f.status = 'accepted'
           and ((f.requester_id = p_viewer_id and f.addressee_id = p_target_id)
             or (f.requester_id = p_target_id and f.addressee_id = p_viewer_id))
    );
end;
$$;

create or replace function public.can_broadcast_global_presence()
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select (select auth.uid()) is not null
       and coalesce(
           (select up.visibility from public.user_presence up where up.user_id = (select auth.uid())),
           'everyone'
       ) = 'everyone';
$$;

create or replace function public.can_receive_global_presence()
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select (select auth.uid()) is not null
       and coalesce(
           (select up.visibility from public.user_presence up where up.user_id = (select auth.uid())),
           'everyone'
       ) <> 'nobody';
$$;

drop policy if exists "Signed-in users can receive online presence" on realtime.messages;
create policy "Signed-in users can receive online presence"
    on realtime.messages for select
    to authenticated
    using (
        (select realtime.topic()) = 'online-users'
        and extension = 'presence'
        and public.can_receive_global_presence()
    );

drop policy if exists "Signed-in users can share their online presence" on realtime.messages;
create policy "Signed-in users can share their online presence"
    on realtime.messages for insert
    to authenticated
    with check (
        (select realtime.topic()) = 'online-users'
        and extension = 'presence'
        and public.can_broadcast_global_presence()
    );

-- ---------------------------------------------------------------------------
-- 3. Side-channel-free Realtime `inbox:<user_id>` fan-out helpers
-- ---------------------------------------------------------------------------

-- Signals only candidate peers who are currently allowed to observe `p_user_id`, so blocked users,
-- non-friends under 'friends', and everyone under 'nobody' receive zero WebSocket frames on
-- foreground/background activity.
create or replace function public.signal_presence_viewers(p_user_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_peer_id uuid;
begin
    if p_user_id is null then
        return;
    end if;

    for v_peer_id in
        with candidates as (
            select case
                       when f.requester_id = p_user_id then f.addressee_id
                       else f.requester_id
                   end as peer_id
              from public.friendships f
             where f.status = 'accepted'
               and (f.requester_id = p_user_id or f.addressee_id = p_user_id)
            union
            select cp_peer.user_id as peer_id
              from public.conversation_participants cp_self
              join public.conversations c
                on c.id = cp_self.conversation_id
               and c.kind = 'direct'
              join public.conversation_participants cp_peer
                on cp_peer.conversation_id = cp_self.conversation_id
               and cp_peer.user_id <> p_user_id
             where cp_self.user_id = p_user_id
        )
        select c.peer_id
          from candidates c
         where c.peer_id is not null
           and c.peer_id <> p_user_id
           and public.can_view_presence(c.peer_id, p_user_id)
    loop
        perform public.broadcast_signal(
            'inbox:' || v_peer_id::text,
            'presence_changed',
            jsonb_build_object('user_id', p_user_id)
        );
    end loop;
end;
$$;

-- Signals own devices plus candidate peers when policy/relationship changes (visibility update,
-- block/unblock, or friendship change) so open screens immediately refresh authorized state.
create or replace function public.signal_presence_policy_change(
    p_user_id uuid,
    p_specific_peer_id uuid default null
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_peer_id uuid;
begin
    if p_user_id is null then
        return;
    end if;

    perform public.broadcast_signal(
        'inbox:' || p_user_id::text,
        'presence_changed',
        jsonb_build_object('user_id', p_user_id)
    );

    if p_specific_peer_id is not null and p_specific_peer_id <> p_user_id then
        perform public.broadcast_signal(
            'inbox:' || p_specific_peer_id::text,
            'presence_changed',
            jsonb_build_object('user_id', p_user_id)
        );
        perform public.broadcast_signal(
            'inbox:' || p_user_id::text,
            'presence_changed',
            jsonb_build_object('user_id', p_specific_peer_id)
        );
        return;
    end if;

    for v_peer_id in
        select f.addressee_id as peer_id
          from public.friendships f
         where f.status = 'accepted' and f.requester_id = p_user_id
        union
        select f.requester_id as peer_id
          from public.friendships f
         where f.status = 'accepted' and f.addressee_id = p_user_id
        union
        select cp_peer.user_id as peer_id
          from public.conversation_participants cp_self
          join public.conversations c
            on c.id = cp_self.conversation_id
           and c.kind = 'direct'
          join public.conversation_participants cp_peer
            on cp_peer.conversation_id = cp_self.conversation_id
           and cp_peer.user_id <> p_user_id
         where cp_self.user_id = p_user_id
    loop
        perform public.broadcast_signal(
            'inbox:' || v_peer_id::text,
            'presence_changed',
            jsonb_build_object('user_id', p_user_id)
        );
    end loop;
end;
$$;

-- ---------------------------------------------------------------------------
-- 4. Relationship & session lifecycle triggers
-- ---------------------------------------------------------------------------

create or replace function public.handle_presence_on_block_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    perform public.signal_presence_policy_change(new.blocker_id, new.blocked_id);
    return new;
end;
$$;

create trigger user_blocks_signal_presence
    after insert or update of unblocked_at on public.user_blocks
    for each row execute function public.handle_presence_on_block_change();

create or replace function public.handle_presence_on_friendship_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if tg_op = 'DELETE' then
        if old.status = 'accepted' then
            perform public.signal_presence_policy_change(old.requester_id, old.addressee_id);
        end if;
        return old;
    end if;

    if new.status = 'accepted' or (tg_op = 'UPDATE' and old.status = 'accepted') then
        perform public.signal_presence_policy_change(new.requester_id, new.addressee_id);
    end if;
    return new;
end;
$$;

create trigger friendships_signal_presence
    after insert or update of status or delete on public.friendships
    for each row execute function public.handle_presence_on_friendship_change();

create or replace function public.handle_presence_on_device_revoked()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_was_online boolean := false;
begin
    if new.revoked_at is not null and old.revoked_at is null then
        if not exists (
            select 1
              from public.device_sessions ds
             where ds.user_id = new.user_id
               and ds.revoked_at is null
        ) then
            update public.user_presence
               set is_online = false,
                   last_seen_at = coalesce(last_seen_at, now()),
                   lease_expires_at = null
             where user_id = new.user_id
               and is_online = true
            returning true into v_was_online;

            if coalesce(v_was_online, false) then
                perform public.signal_presence_viewers(new.user_id);
            end if;
        end if;
    end if;
    return new;
end;
$$;

create trigger device_sessions_revoke_presence
    after update of revoked_at on public.device_sessions
    for each row execute function public.handle_presence_on_device_revoked();

-- ---------------------------------------------------------------------------
-- 5. Client RPCs and TTL reconciliation
-- ---------------------------------------------------------------------------

create or replace function public.heartbeat_presence(
    p_ttl_seconds integer default 90
)
returns timestamptz
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_uid uuid := (select auth.uid());
    v_now timestamptz := now();
    v_ttl integer := greatest(30, least(coalesce(p_ttl_seconds, 90), 300));
    v_lease timestamptz := v_now + make_interval(secs => v_ttl);
    v_was_online boolean := false;
begin
    if v_uid is null then
        raise exception 'Authentication required.' using errcode = 'MC401';
    end if;

    if exists (
        select 1
          from public.device_sessions ds
         where ds.user_id = v_uid
           and ds.auth_session_id = public.current_auth_session_id()
           and ds.revoked_at is not null
    ) then
        raise exception 'device_session_ended' using errcode = 'MC028';
    end if;

    select coalesce(up.is_online and up.lease_expires_at > v_now, false)
      into v_was_online
      from (select 1) as seed
      left join public.user_presence up on up.user_id = v_uid;

    insert into public.user_presence (
        user_id,
        visibility,
        is_online,
        last_seen_at,
        lease_expires_at
    )
    values (
        v_uid,
        'everyone',
        true,
        v_now,
        v_lease
    )
    on conflict (user_id) do update
    set is_online = true,
        last_seen_at = v_now,
        lease_expires_at = v_lease;

    if not v_was_online then
        perform public.signal_presence_viewers(v_uid);
    end if;

    return v_lease;
end;
$$;

create or replace function public.disconnect_presence()
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_uid uuid := (select auth.uid());
    v_now timestamptz := now();
    v_was_online boolean := false;
begin
    if v_uid is null then
        return;
    end if;

    select coalesce(up.is_online and up.lease_expires_at > v_now, false)
      into v_was_online
      from (select 1) as seed
      left join public.user_presence up on up.user_id = v_uid;

    insert into public.user_presence (
        user_id,
        visibility,
        is_online,
        last_seen_at,
        lease_expires_at
    )
    values (
        v_uid,
        'everyone',
        false,
        v_now,
        null
    )
    on conflict (user_id) do update
    set is_online = false,
        last_seen_at = v_now,
        lease_expires_at = null;

    if v_was_online then
        perform public.signal_presence_viewers(v_uid);
    end if;
end;
$$;

create or replace function public.get_my_presence_settings()
returns table (
    visibility text,
    last_seen_at timestamptz
)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_uid uuid := (select auth.uid());
begin
    if v_uid is null then
        raise exception 'Authentication required.' using errcode = 'MC401';
    end if;

    return query
    select coalesce(up.visibility, 'everyone') as visibility,
           up.last_seen_at as last_seen_at
      from (select 1) as seed
      left join public.user_presence up on up.user_id = v_uid;
end;
$$;

create or replace function public.set_presence_visibility(
    p_visibility text
)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_uid uuid := (select auth.uid());
    v_normalized text := lower(trim(coalesce(p_visibility, '')));
    v_previous text;
begin
    if v_uid is null then
        raise exception 'Authentication required.' using errcode = 'MC401';
    end if;

    if exists (
        select 1
          from public.device_sessions ds
         where ds.user_id = v_uid
           and ds.auth_session_id = public.current_auth_session_id()
           and ds.revoked_at is not null
    ) then
        raise exception 'device_session_ended' using errcode = 'MC028';
    end if;

    if v_normalized not in ('everyone', 'friends', 'nobody') then
        raise exception 'Invalid presence visibility.' using errcode = 'MC030';
    end if;

    select coalesce(up.visibility, 'everyone')
      into v_previous
      from (select 1) as seed
      left join public.user_presence up on up.user_id = v_uid;

    insert into public.user_presence (
        user_id,
        visibility,
        is_online,
        last_seen_at,
        lease_expires_at
    )
    values (
        v_uid,
        v_normalized,
        false,
        null,
        null
    )
    on conflict (user_id) do update
    set visibility = v_normalized;

    if v_previous is distinct from v_normalized then
        perform public.signal_presence_policy_change(v_uid);
    end if;

    return v_normalized;
end;
$$;

create or replace function public.get_peer_presence(
    p_user_ids uuid[]
)
returns table (
    user_id uuid,
    is_online boolean,
    last_seen_at timestamptz
)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_viewer_id uuid := (select auth.uid());
    v_now timestamptz := now();
begin
    if v_viewer_id is null then
        raise exception 'Authentication required.' using errcode = 'MC401';
    end if;

    if p_user_ids is null or cardinality(p_user_ids) = 0 then
        return;
    end if;

    return query
    with requested as (
        select distinct u.uid as target_id
          from unnest(p_user_ids[1:500]) as u(uid)
         where u.uid is not null
    )
    select p.id as user_id,
           case
               when public.can_view_presence(v_viewer_id, p.id) then
                   coalesce(up.is_online and up.lease_expires_at > v_now, false)
               else
                   false
           end as is_online,
           case
               when public.can_view_presence(v_viewer_id, p.id) then
                   up.last_seen_at
               else
                   null
           end as last_seen_at
      from requested r
      join public.profiles p on p.id = r.target_id
      left join public.user_presence up on up.user_id = p.id;
end;
$$;

create or replace function public.reconcile_expired_user_presence()
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_expired_ids uuid[];
    v_uid uuid;
begin
    with expired as (
        update public.user_presence
           set is_online = false,
               lease_expires_at = null
         where is_online = true
           and (lease_expires_at is null or lease_expires_at <= now())
        returning user_id
    )
    select coalesce(array_agg(user_id), array[]::uuid[])
      into v_expired_ids
      from expired;

    foreach v_uid in array v_expired_ids loop
        perform public.signal_presence_viewers(v_uid);
    end loop;

    return coalesce(cardinality(v_expired_ids), 0);
end;
$$;

-- ---------------------------------------------------------------------------
-- 6. Periodic TTL reconciliation job (`pg_cron`, when available)
-- ---------------------------------------------------------------------------

do $$
begin
    if exists (select 1 from pg_extension where extname = 'pg_cron') then
        perform cron.unschedule(jobid)
          from cron.job
         where jobname = 'metochat-reconcile-user-presence';

        perform cron.schedule(
            'metochat-reconcile-user-presence',
            '* * * * *',
            'select public.reconcile_expired_user_presence()'
        );
    end if;
end;
$$;

-- ---------------------------------------------------------------------------
-- 7. Comments, privileges, and PostgREST schema reload
-- ---------------------------------------------------------------------------

comment on function public.can_view_presence(uuid, uuid) is
    'Returns whether viewer may see target online state and last_seen_at under block, reciprocity, and visibility rules (ADR 0039).';
comment on function public.heartbeat_presence(integer) is
    'Renews the signed-in user presence lease and stamps last_seen_at using server time (ADR 0039).';
comment on function public.disconnect_presence() is
    'Immediately clears the signed-in user online lease and stamps last_seen_at on foreground exit or sign-out (ADR 0039).';
comment on function public.get_my_presence_settings() is
    'Returns the signed-in user presence visibility setting and latest server last_seen_at (ADR 0039).';
comment on function public.set_presence_visibility(text) is
    'Updates who may view the signed-in user online status and last_seen_at: everyone, friends, or nobody (ADR 0039).';
comment on function public.get_peer_presence(uuid[]) is
    'Returns privacy- and block-filtered online status and last_seen_at for up to 500 peer user IDs (ADR 0039).';
comment on function public.reconcile_expired_user_presence() is
    'Marks expired presence leases offline and notifies authorized viewers over Realtime inbox broadcast (ADR 0039).';

revoke execute on function public.seed_user_presence_for_new_profile() from public, anon, authenticated;
revoke execute on function public.can_view_presence(uuid, uuid) from public, anon, authenticated;
revoke execute on function public.can_broadcast_global_presence() from public, anon;
revoke execute on function public.can_receive_global_presence() from public, anon;
revoke execute on function public.signal_presence_viewers(uuid) from public, anon, authenticated;
revoke execute on function public.signal_presence_policy_change(uuid, uuid) from public, anon, authenticated;
revoke execute on function public.handle_presence_on_block_change() from public, anon, authenticated;
revoke execute on function public.handle_presence_on_friendship_change() from public, anon, authenticated;
revoke execute on function public.handle_presence_on_device_revoked() from public, anon, authenticated;
revoke execute on function public.reconcile_expired_user_presence() from public, anon, authenticated;

revoke execute on function public.heartbeat_presence(integer) from public, anon;
revoke execute on function public.disconnect_presence() from public, anon;
revoke execute on function public.get_my_presence_settings() from public, anon;
revoke execute on function public.set_presence_visibility(text) from public, anon;
revoke execute on function public.get_peer_presence(uuid[]) from public, anon;

grant execute on function public.can_broadcast_global_presence() to authenticated;
grant execute on function public.can_receive_global_presence() to authenticated;
grant execute on function public.heartbeat_presence(integer) to authenticated;
grant execute on function public.disconnect_presence() to authenticated;
grant execute on function public.get_my_presence_settings() to authenticated;
grant execute on function public.set_presence_visibility(text) to authenticated;
grant execute on function public.get_peer_presence(uuid[]) to authenticated;

notify pgrst, 'reload schema';
