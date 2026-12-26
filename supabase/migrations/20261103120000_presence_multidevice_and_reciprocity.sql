-- Copyright MetoChat contributors.
-- Presence hardening: full pairwise reciprocity, multi-device leases, set-based fan-out,
-- active peer seeding, lease expiry metadata, and server clock calibration (ADR 0039 Phase 2).

-- ---------------------------------------------------------------------------
-- 1. Multi-device / multi-session presence lease table
-- ---------------------------------------------------------------------------

create table if not exists public.user_presence_leases (
    user_id uuid not null references public.profiles (id) on delete cascade,
    client_key text not null
        constraint user_presence_leases_client_key_check
        check (char_length(trim(client_key)) between 1 and 128),
    auth_session_id uuid,
    lease_expires_at timestamptz not null,
    updated_at timestamptz not null default now(),
    primary key (user_id, client_key)
);

create index if not exists user_presence_leases_user_expiry_idx
    on public.user_presence_leases (user_id, lease_expires_at desc);

create index if not exists user_presence_leases_session_idx
    on public.user_presence_leases (user_id, auth_session_id)
    where auth_session_id is not null;

drop trigger if exists user_presence_leases_set_updated_at on public.user_presence_leases;
create trigger user_presence_leases_set_updated_at
    before update on public.user_presence_leases
    for each row execute function public.set_updated_at();

alter table public.user_presence_leases enable row level security;

revoke all on public.user_presence_leases from public, anon, authenticated;

comment on table public.user_presence_leases is
    'Per-client/per-session active presence leases so locking one device never drops another open device offline (ADR 0039).';

-- Backfill any currently active single-row lease into `user_presence_leases`.
insert into public.user_presence_leases (user_id, client_key, lease_expires_at)
select up.user_id, 'legacy', up.lease_expires_at
  from public.user_presence up
 where up.is_online = true
   and up.lease_expires_at is not null
   and up.lease_expires_at > now()
on conflict (user_id, client_key) do update
set lease_expires_at = greatest(public.user_presence_leases.lease_expires_at, excluded.lease_expires_at);

-- ---------------------------------------------------------------------------
-- 2. Strict symmetric pairwise reciprocity (`can_view_presence`)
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

    -- 1. Bidirectional block hard wall overrides every visibility tier and friendship.
    if public.users_block_each_other(p_viewer_id, p_target_id) then
        return false;
    end if;

    -- 2. Full pairwise symmetry: viewer may see target iff BOTH viewer and target allow each other.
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

    if v_viewer_visibility = 'everyone' and v_target_visibility = 'everyone' then
        return true;
    end if;

    -- Either viewer or target selected 'friends': accepted friendship is required symmetrically.
    return exists (
        select 1
          from public.friendships f
         where f.status = 'accepted'
           and ((f.requester_id = p_viewer_id and f.addressee_id = p_target_id)
             or (f.requester_id = p_target_id and f.addressee_id = p_viewer_id))
    );
end;
$$;

-- Under symmetric reciprocity, non-'everyone' viewers only observe friends (delivered via
-- `get_my_online_peers` + `inbox:<uid>`), so global Presence traffic is restricted to `'everyone'`.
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
       ) = 'everyone';
$$;

-- ---------------------------------------------------------------------------
-- 3. Set-based single-query fan-out (eliminates N+1 per-candidate subqueries)
-- ---------------------------------------------------------------------------

create or replace function public.signal_presence_viewers(p_user_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_subject_visibility text;
    v_peer_id uuid;
begin
    if p_user_id is null then
        return;
    end if;

    select coalesce(up.visibility, 'everyone')
      into v_subject_visibility
      from (select 1) as seed
      left join public.user_presence up on up.user_id = p_user_id;

    -- Fast path: a 'nobody' user shares presence with zero peers.
    if v_subject_visibility = 'nobody' then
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
              join public.conversation_participants cp_peer
                on cp_peer.conversation_id = cp_self.conversation_id
               and cp_peer.user_id <> p_user_id
             where cp_self.user_id = p_user_id
        )
        select c.peer_id
          from candidates c
          left join public.user_presence up_peer
            on up_peer.user_id = c.peer_id
         where c.peer_id is not null
           and c.peer_id <> p_user_id
           and coalesce(up_peer.visibility, 'everyone') <> 'nobody'
           and not exists (
               select 1
                 from public.user_blocks b
                where b.unblocked_at is null
                  and ((b.blocker_id = c.peer_id and b.blocked_id = p_user_id)
                    or (b.blocker_id = p_user_id and b.blocked_id = c.peer_id))
           )
           and (
               (v_subject_visibility = 'everyone' and coalesce(up_peer.visibility, 'everyone') = 'everyone')
               or exists (
                   select 1
                     from public.friendships f_acc
                    where f_acc.status = 'accepted'
                      and ((f_acc.requester_id = c.peer_id and f_acc.addressee_id = p_user_id)
                        or (f_acc.requester_id = p_user_id and f_acc.addressee_id = c.peer_id))
               )
           )
    loop
        perform public.broadcast_signal(
            'inbox:' || v_peer_id::text,
            'presence_changed',
            jsonb_build_object('user_id', p_user_id)
        );
    end loop;
end;
$$;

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
-- 4. Per-session device revocation trigger refinement
-- ---------------------------------------------------------------------------

create or replace function public.handle_presence_on_device_revoked()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_now timestamptz := now();
    v_remaining_lease timestamptz;
    v_was_online boolean := false;
begin
    if new.revoked_at is not null and old.revoked_at is null then
        -- Remove leases bound to the revoked GoTrue session (or all leases if no session remains).
        delete from public.user_presence_leases l
         where l.user_id = new.user_id
           and (
               (new.auth_session_id is not null and l.auth_session_id = new.auth_session_id)
               or not exists (
                   select 1
                     from public.device_sessions ds
                    where ds.user_id = new.user_id
                      and ds.revoked_at is null
               )
           );

        delete from public.user_presence_leases l
         where l.user_id = new.user_id
           and l.lease_expires_at <= v_now;

        select max(l.lease_expires_at)
          into v_remaining_lease
          from public.user_presence_leases l
         where l.user_id = new.user_id
           and l.lease_expires_at > v_now;

        if v_remaining_lease is not null then
            update public.user_presence
               set is_online = true,
                   lease_expires_at = v_remaining_lease
             where user_id = new.user_id;
        else
            update public.user_presence
               set is_online = false,
                   last_seen_at = coalesce(last_seen_at, v_now),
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

-- ---------------------------------------------------------------------------
-- 5. Upgraded RPCs: multi-device leases, lease_expires_at, server_now, and online peer seeding
-- ---------------------------------------------------------------------------

drop function if exists public.heartbeat_presence(integer);
drop function if exists public.disconnect_presence();
drop function if exists public.get_my_presence_settings();
drop function if exists public.get_peer_presence(uuid[]);

create or replace function public.heartbeat_presence(
    p_ttl_seconds integer default 90,
    p_client_id text default 'default'
)
returns timestamptz
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_uid uuid := (select auth.uid());
    v_session_id uuid := public.current_auth_session_id();
    v_now timestamptz := now();
    v_ttl integer := greatest(30, least(coalesce(p_ttl_seconds, 90), 300));
    v_lease timestamptz := v_now + make_interval(secs => v_ttl);
    v_client_key text := left(coalesce(nullif(trim(p_client_id), ''), coalesce(v_session_id::text, 'default')), 128);
    v_max_lease timestamptz;
    v_was_online boolean := false;
begin
    if v_uid is null then
        raise exception 'Authentication required.' using errcode = 'MC401';
    end if;

    if v_session_id is not null and exists (
        select 1
          from public.device_sessions ds
         where ds.user_id = v_uid
           and ds.auth_session_id = v_session_id
           and ds.revoked_at is not null
    ) then
        raise exception 'device_session_ended' using errcode = 'MC028';
    end if;

    select coalesce(up.is_online and up.lease_expires_at > v_now, false)
      into v_was_online
      from (select 1) as seed
      left join public.user_presence up on up.user_id = v_uid;

    delete from public.user_presence_leases l
     where l.user_id = v_uid
       and l.lease_expires_at <= v_now;

    insert into public.user_presence_leases (
        user_id,
        client_key,
        auth_session_id,
        lease_expires_at
    )
    values (
        v_uid,
        v_client_key,
        v_session_id,
        v_lease
    )
    on conflict (user_id, client_key) do update
    set auth_session_id = coalesce(excluded.auth_session_id, public.user_presence_leases.auth_session_id),
        lease_expires_at = excluded.lease_expires_at;

    select greatest(v_lease, coalesce(max(l.lease_expires_at), v_lease))
      into v_max_lease
      from public.user_presence_leases l
     where l.user_id = v_uid
       and l.lease_expires_at > v_now;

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
        v_max_lease
    )
    on conflict (user_id) do update
    set is_online = true,
        last_seen_at = v_now,
        lease_expires_at = v_max_lease;

    if not v_was_online then
        perform public.signal_presence_viewers(v_uid);
    end if;

    return v_lease;
end;
$$;

create or replace function public.disconnect_presence(
    p_client_id text default null
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_uid uuid := (select auth.uid());
    v_session_id uuid := public.current_auth_session_id();
    v_now timestamptz := now();
    v_clean_client text := nullif(trim(coalesce(p_client_id, '')), '');
    v_remaining_lease timestamptz;
    v_was_online boolean := false;
begin
    if v_uid is null then
        return;
    end if;

    select coalesce(up.is_online and up.lease_expires_at > v_now, false)
      into v_was_online
      from (select 1) as seed
      left join public.user_presence up on up.user_id = v_uid;

    -- Remove expired leases plus ONLY the disconnecting client/session lease so other active devices stay online.
    delete from public.user_presence_leases l
     where l.user_id = v_uid
       and (
           l.lease_expires_at <= v_now
           or (v_clean_client is not null and l.client_key = left(v_clean_client, 128))
           or (v_clean_client is null and v_session_id is not null and l.auth_session_id = v_session_id)
           or (v_clean_client is null and v_session_id is null)
       );

    select max(l.lease_expires_at)
      into v_remaining_lease
      from public.user_presence_leases l
     where l.user_id = v_uid
       and l.lease_expires_at > v_now;

    if v_remaining_lease is not null then
        update public.user_presence
           set is_online = true,
               last_seen_at = v_now,
               lease_expires_at = v_remaining_lease
         where user_id = v_uid;
    else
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
    end if;
end;
$$;

create or replace function public.get_my_presence_settings()
returns table (
    visibility text,
    last_seen_at timestamptz,
    server_now timestamptz
)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_uid uuid := (select auth.uid());
    v_now timestamptz := now();
begin
    if v_uid is null then
        raise exception 'Authentication required.' using errcode = 'MC401';
    end if;

    return query
    select coalesce(up.visibility, 'everyone') as visibility,
           up.last_seen_at as last_seen_at,
           v_now as server_now
      from (select 1) as seed
      left join public.user_presence up on up.user_id = v_uid;
end;
$$;

create or replace function public.get_peer_presence(
    p_user_ids uuid[]
)
returns table (
    user_id uuid,
    is_online boolean,
    last_seen_at timestamptz,
    lease_expires_at timestamptz,
    server_now timestamptz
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
    ),
    evaluated as (
        select p.id as peer_id,
               public.can_view_presence(v_viewer_id, p.id) as allowed,
               up.is_online as raw_online,
               up.last_seen_at as raw_last_seen,
               up.lease_expires_at as raw_lease_expires
          from requested r
          join public.profiles p on p.id = r.target_id
          left join public.user_presence up on up.user_id = p.id
    )
    select e.peer_id as user_id,
           case
               when e.allowed then coalesce(e.raw_online and e.raw_lease_expires > v_now, false)
               else false
           end as is_online,
           case
               when e.allowed then e.raw_last_seen
               else null
           end as last_seen_at,
           case
               when e.allowed and coalesce(e.raw_online and e.raw_lease_expires > v_now, false)
                   then e.raw_lease_expires
               else null
           end as lease_expires_at,
           v_now as server_now
      from evaluated e;
end;
$$;

create or replace function public.get_my_online_peers()
returns table (
    user_id uuid,
    is_online boolean,
    last_seen_at timestamptz,
    lease_expires_at timestamptz,
    server_now timestamptz
)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_viewer_id uuid := (select auth.uid());
    v_viewer_visibility text;
    v_now timestamptz := now();
begin
    if v_viewer_id is null then
        raise exception 'Authentication required.' using errcode = 'MC401';
    end if;

    select coalesce(up.visibility, 'everyone')
      into v_viewer_visibility
      from (select 1) as seed
      left join public.user_presence up on up.user_id = v_viewer_id;

    if v_viewer_visibility = 'nobody' then
        return;
    end if;

    return query
    with candidates as (
        select case
                   when f.requester_id = v_viewer_id then f.addressee_id
                   else f.requester_id
               end as peer_id
          from public.friendships f
         where f.status = 'accepted'
           and (f.requester_id = v_viewer_id or f.addressee_id = v_viewer_id)
        union
        select cp_peer.user_id as peer_id
          from public.conversation_participants cp_self
          join public.conversation_participants cp_peer
            on cp_peer.conversation_id = cp_self.conversation_id
           and cp_peer.user_id <> v_viewer_id
         where cp_self.user_id = v_viewer_id
    )
    select up.user_id,
           true as is_online,
           up.last_seen_at,
           up.lease_expires_at,
           v_now as server_now
      from candidates c
      join public.user_presence up
        on up.user_id = c.peer_id
       and up.is_online = true
       and up.lease_expires_at > v_now
     where c.peer_id is not null
       and c.peer_id <> v_viewer_id
       and up.visibility <> 'nobody'
       and not exists (
           select 1
             from public.user_blocks b
            where b.unblocked_at is null
              and ((b.blocker_id = v_viewer_id and b.blocked_id = c.peer_id)
                or (b.blocker_id = c.peer_id and b.blocked_id = v_viewer_id))
       )
       and (
           (v_viewer_visibility = 'everyone' and up.visibility = 'everyone')
           or exists (
               select 1
                 from public.friendships f_acc
                where f_acc.status = 'accepted'
                  and ((f_acc.requester_id = v_viewer_id and f_acc.addressee_id = c.peer_id)
                    or (f_acc.requester_id = c.peer_id and f_acc.addressee_id = v_viewer_id))
           )
       );
end;
$$;

create or replace function public.reconcile_expired_user_presence()
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_now timestamptz := now();
    v_expired_ids uuid[];
    v_uid uuid;
begin
    delete from public.user_presence_leases l
     where l.lease_expires_at <= v_now;

    -- Refresh `lease_expires_at` for users who still hold another active device lease.
    update public.user_presence up
       set lease_expires_at = sub.max_lease
      from (
          select l.user_id, max(l.lease_expires_at) as max_lease
            from public.user_presence_leases l
           where l.lease_expires_at > v_now
           group by l.user_id
      ) sub
     where up.user_id = sub.user_id
       and up.lease_expires_at is distinct from sub.max_lease;

    with expired as (
        update public.user_presence up
           set is_online = false,
               lease_expires_at = null
         where up.is_online = true
           and not exists (
               select 1
                 from public.user_presence_leases l
                where l.user_id = up.user_id
                  and l.lease_expires_at > v_now
           )
        returning up.user_id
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
-- 6. Grants, security lockdown, and schema reload
-- ---------------------------------------------------------------------------

revoke execute on function public.can_view_presence(uuid, uuid) from public, anon, authenticated;
revoke execute on function public.can_receive_global_presence() from public, anon;
revoke execute on function public.signal_presence_viewers(uuid) from public, anon, authenticated;
revoke execute on function public.signal_presence_policy_change(uuid, uuid) from public, anon, authenticated;
revoke execute on function public.handle_presence_on_device_revoked() from public, anon, authenticated;
revoke execute on function public.reconcile_expired_user_presence() from public, anon, authenticated;

revoke execute on function public.heartbeat_presence(integer, text) from public, anon;
revoke execute on function public.disconnect_presence(text) from public, anon;
revoke execute on function public.get_my_presence_settings() from public, anon;
revoke execute on function public.get_peer_presence(uuid[]) from public, anon;
revoke execute on function public.get_my_online_peers() from public, anon;

grant execute on function public.can_receive_global_presence() to authenticated;
grant execute on function public.heartbeat_presence(integer, text) to authenticated;
grant execute on function public.disconnect_presence(text) to authenticated;
grant execute on function public.get_my_presence_settings() to authenticated;
grant execute on function public.get_peer_presence(uuid[]) to authenticated;
grant execute on function public.get_my_online_peers() to authenticated;

notify pgrst, 'reload schema';
