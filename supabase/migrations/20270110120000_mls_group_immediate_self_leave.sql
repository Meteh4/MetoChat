-- A member's own server access must end when THEY leave, not when another installation
-- eventually opens the app. Keep the historical MLS epoch frozen until a remaining member
-- authors the real, signed Remove Commit. No zero-leaf Commit, server-made MLS wire, legacy
-- message, or local-only hide substitutes for that remaining-member rekey.
create table public.mls_group_immediate_leaves (
    conversation_id uuid not null,
    member_id uuid not null,
    from_epoch bigint not null check (from_epoch > 0),
    from_revision integer not null check (from_revision > 0),
    from_roster jsonb not null check (jsonb_typeof(from_roster) = 'array'),
    left_at timestamptz not null default now(),
    primary key (conversation_id, member_id),
    foreign key (conversation_id, member_id) references
        public.mls_group_leave_requests(conversation_id, requester_id) on delete cascade
);
alter table public.mls_group_immediate_leaves enable row level security;
revoke all on table public.mls_group_immediate_leaves from public, anon, authenticated;

-- This is intentionally separate from an admin's one-target removal intent: several people
-- may leave before anyone else opens the app. ONE native Commit removes every departed account.
create table public.mls_group_immediate_removal_intents (
    conversation_id uuid not null references public.conversations(id) on delete cascade,
    from_epoch bigint not null check (from_epoch > 0),
    commit_id uuid not null,
    author_id uuid not null,
    author_device_id text not null,
    departed_ids jsonb not null check (jsonb_typeof(departed_ids) = 'array' and
        jsonb_array_length(departed_ids) between 1 and 255),
    from_revision integer not null check (from_revision > 0),
    to_revision integer not null check (to_revision > from_revision),
    from_roster jsonb not null,
    to_roster jsonb not null,
    created_at timestamptz not null default now(),
    primary key (conversation_id, from_epoch),
    unique (conversation_id, commit_id)
);
alter table public.mls_group_immediate_removal_intents enable row level security;
revoke all on table public.mls_group_immediate_removal_intents from public, anon, authenticated;

-- Replace the old user-facing request, but retain it only for the already-reviewed active
-- singleton terminal shutdown. Its multi-person pending path is no longer used by the client.
alter function public.request_mls_group_leave(text,uuid)
    rename to request_mls_group_leave_before_immediate;
revoke execute on function public.request_mls_group_leave_before_immediate(text,uuid)
    from public, anon, authenticated;

create function public.request_mls_group_leave(
    p_sender_device_id text, p_conversation_id uuid
) returns text language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    signer text;
    state public.mls_conversation_sessions%rowtype;
    revision integer;
    participant_count integer;
    exited_count integer;
    successor uuid;
    old_role text;
    actual_members jsonb;
    expected_members jsonb;
begin
    if p_sender_device_id is null or p_sender_device_id !~ '^[A-Za-z0-9_-]{8,128}$' or
        p_conversation_id is null
    then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select d.signature_key into signer from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into revision from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group' and c.mls_from_creation for update;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for update;
    if not found or not state.enabled or state.epoch < 1 then
        raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    if exists (select 1 from public.mls_group_immediate_leaves l
        where l.conversation_id = p_conversation_id and l.member_id = me
          and l.from_epoch <= state.epoch and
          not exists (select 1 from public.conversation_participants cp
              where cp.conversation_id = p_conversation_id and cp.user_id = me))
    then return 'left'; end if;
    select cp.role into old_role from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if not found then
        -- An older queued request already removed this account server-side. The signed
        -- successor may still be waiting for ACKs, but this member's access has ended.
        if exists (select 1 from public.mls_group_leave_requests r
            join public.mls_group_removal_intents i on i.conversation_id = r.conversation_id
                and i.target_id = r.requester_id
            where r.conversation_id = p_conversation_id and r.requester_id = me)
        then return 'left'; end if;
        return public.request_mls_group_leave_before_immediate(
            p_sender_device_id, p_conversation_id);
    end if;
    if not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
        'device_id', p_sender_device_id, 'signature_key', signer))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    select count(*)::integer into participant_count from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id;
    select count(*)::integer into exited_count from public.mls_group_immediate_leaves l
    where l.conversation_id = p_conversation_id and l.from_epoch = state.epoch;
    if participant_count = 1 then
        if revision = state.membership_revision and exited_count = 0 and
            public.current_mls_wire_roster(p_conversation_id) = state.roster and
            not exists (select 1 from public.mls_epoch_commits e
                where e.conversation_id = p_conversation_id and e.from_epoch = state.epoch
                  and e.activated_at is null) and
            not exists (select 1 from public.mls_group_removal_intents i
                where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch) and
            not exists (select 1 from public.mls_group_addition_intents i
                where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch) and
            not exists (select 1 from public.mls_group_immediate_removal_intents i
                where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch)
        then return public.request_mls_group_leave_before_immediate(
            p_sender_device_id, p_conversation_id); end if;
        -- An already reserved/published Commit cannot make the LAST account wait. When no
        -- other server participant remains, close this account too; the abandoned historical
        -- MLS transition cannot authorize ANY future wire or require a recipient ACK.
        if revision < state.membership_revision or revision >= 2147483647 or
            not public.current_mls_wire_roster(p_conversation_id) @>
                jsonb_build_array(jsonb_build_object('user_id', me,
                    'device_id', p_sender_device_id, 'signature_key', signer))
        then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
        insert into public.mls_group_leave_requests(conversation_id, requester_id)
        values (p_conversation_id, me) on conflict (conversation_id, requester_id) do nothing;
        insert into public.mls_group_terminal_leaves(conversation_id, last_member_id,
            epoch, membership_revision, roster)
        values (p_conversation_id, me, state.epoch, state.membership_revision, state.roster);
        perform pg_catalog.set_config('metochat.mls_group_mutation',
            p_conversation_id::text || ':' || me::text, true);
        delete from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me;
        if not found or (select c.group_sender_key_version from public.conversations c
            where c.id = p_conversation_id) is distinct from revision + 1 or
            exists (select 1 from public.conversation_participants cp
                where cp.conversation_id = p_conversation_id)
        then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
        return 'left';
    end if;
    -- Serialize all membership changes on the conversation. No active/partially published
    -- Commit can be invalidated by an immediate exit; that rare epoch conflict must retry.
    if revision is distinct from state.membership_revision + exited_count or
        state.membership_revision >= 2147483647 - exited_count or
        exists (select 1 from public.mls_epoch_commits e
            where e.conversation_id = p_conversation_id and e.from_epoch = state.epoch
              and e.activated_at is null) or
        exists (select 1 from public.mls_group_removal_intents i
            where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch) or
        exists (select 1 from public.mls_group_addition_intents i
            where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch) or
        exists (select 1 from public.mls_group_immediate_removal_intents i
            where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch) or
        exists (select 1 from public.mls_group_immediate_leaves l
            where l.conversation_id = p_conversation_id and
                (l.from_epoch = state.epoch and
                    (l.from_revision <> state.membership_revision or l.from_roster <> state.roster) or
                 l.from_epoch > state.epoch))
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    -- Directory changes for retained devices can be folded into the peer's later signed
    -- Commit. But no new account, departed account, or altered current signer is consent.
    select coalesce(jsonb_agg(user_id order by user_id), '[]'::jsonb) into expected_members
    from (select distinct (leaf ->> 'user_id')::uuid as user_id
        from jsonb_array_elements(state.roster) leaf
        where not exists (select 1 from public.mls_group_immediate_leaves l
            where l.conversation_id = p_conversation_id and l.from_epoch = state.epoch
              and l.member_id::text = leaf ->> 'user_id')) members;
    select coalesce(jsonb_agg(cp.user_id order by cp.user_id), '[]'::jsonb) into actual_members
    from public.conversation_participants cp where cp.conversation_id = p_conversation_id;
    if actual_members <> expected_members or
        not public.current_mls_wire_roster(p_conversation_id) @>
            jsonb_build_array(jsonb_build_object('user_id', me,
                'device_id', p_sender_device_id, 'signature_key', signer))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    insert into public.mls_group_leave_requests(conversation_id, requester_id)
    values (p_conversation_id, me) on conflict (conversation_id, requester_id) do nothing;
    insert into public.mls_group_immediate_leaves(
        conversation_id, member_id, from_epoch, from_revision, from_roster)
    values (p_conversation_id, me, state.epoch, state.membership_revision, state.roster);
    if old_role = 'admin' and not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id <> me and cp.role = 'admin'
    ) then
        select cp.user_id into successor from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id <> me
        order by cp.joined_at, cp.user_id limit 1 for update;
        if successor is null then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
        perform pg_catalog.set_config('metochat.mls_group_role',
            p_conversation_id::text || ':' || successor::text || ':admin', true);
        update public.conversation_participants cp set role = 'admin'
        where cp.conversation_id = p_conversation_id and cp.user_id = successor;
    end if;
    perform pg_catalog.set_config('metochat.mls_group_mutation',
        p_conversation_id::text || ':' || me::text, true);
    delete from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if not found or (select c.group_sender_key_version from public.conversations c
        where c.id = p_conversation_id) is distinct from revision + 1 or
        (select count(*) from public.conversation_participants cp
            where cp.conversation_id = p_conversation_id) <> participant_count - 1
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    return 'left';
end;
$$;
revoke execute on function public.request_mls_group_leave(text,uuid) from public, anon, authenticated;
grant execute on function public.request_mls_group_leave(text,uuid) to authenticated;

-- A background tick must never turn an unconsented member into an immediate exit.
create or replace function public.finish_existing_mls_group_leave(
    p_sender_device_id text, p_conversation_id uuid
) returns text language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
begin
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    perform 1 from public.conversations c where c.id = p_conversation_id
        and c.kind = 'group' and c.mls_from_creation for update;
    if not found or not exists (select 1 from public.mls_group_leave_requests r
        where r.conversation_id = p_conversation_id and r.requester_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    return public.request_mls_group_leave(p_sender_device_id, p_conversation_id);
end;
$$;

-- Status never asks another member for approval, and opening a sheet never grants consent.
create or replace function public.mls_group_leave_status(
    p_sender_device_id text, p_conversation_id uuid
) returns text language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    state public.mls_conversation_sessions%rowtype;
begin
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select s.* into state from public.mls_conversation_sessions s
    join public.conversations c on c.id = s.conversation_id
    where s.conversation_id = p_conversation_id and c.kind = 'group'
        and c.mls_from_creation and s.enabled;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    if exists (select 1 from public.mls_group_leave_requests r
        join public.mls_group_immediate_leaves l on l.conversation_id = r.conversation_id
            and l.member_id = r.requester_id
        where r.conversation_id = p_conversation_id and r.requester_id = me
            and l.from_epoch <= state.epoch and
            not exists (select 1 from public.conversation_participants cp
                where cp.conversation_id = p_conversation_id and cp.user_id = me))
    then return 'left'; end if;
    if exists (select 1 from public.mls_group_leave_requests r
        join public.mls_group_removal_intents i on i.conversation_id = r.conversation_id
            and i.target_id = r.requester_id
        where r.conversation_id = p_conversation_id and r.requester_id = me and
            not exists (select 1 from public.conversation_participants cp
                where cp.conversation_id = p_conversation_id and cp.user_id = me))
    then return 'left'; end if;
    if exists (select 1 from public.mls_group_terminal_leaves t
        where t.conversation_id = p_conversation_id and t.last_member_id = me
          and t.epoch = state.epoch and t.membership_revision = state.membership_revision
          and t.roster = state.roster and
          not exists (select 1 from public.conversation_participants cp
              where cp.conversation_id = p_conversation_id))
    then return 'left'; end if;
    return public.mls_group_leave_status_before_shutdown(p_sender_device_id, p_conversation_id);
end;
$$;

-- A peer sees departed accounts, but no departed account gets a peer's queue or MLS wires.
-- An authorized direct chat has no such work; return [] to preserve the unified scan.
create function public.mls_group_pending_departures(
    p_sender_device_id text, p_conversation_id uuid
) returns text[] language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    state public.mls_conversation_sessions%rowtype;
    signer text;
    result text[];
begin
    select d.signature_key into signer from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    if not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select s.* into state from public.mls_conversation_sessions s
    join public.conversations c on c.id = s.conversation_id
    where s.conversation_id = p_conversation_id and c.kind = 'group'
        and c.mls_from_creation and s.enabled;
    if not found then return '{}'::text[]; end if;
    if not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
        'device_id', p_sender_device_id, 'signature_key', signer))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    select coalesce(array_agg(l.member_id::text order by l.member_id), '{}'::text[])
    into result from public.mls_group_immediate_leaves l
    join public.mls_group_leave_requests r on r.conversation_id = l.conversation_id
        and r.requester_id = l.member_id
    where l.conversation_id = p_conversation_id and l.from_epoch = state.epoch
      and l.from_revision = state.membership_revision and l.from_roster = state.roster
      and not exists (select 1 from public.conversation_participants cp
          where cp.conversation_id = l.conversation_id and cp.user_id = l.member_id);
    return result;
end;
$$;
revoke execute on function public.mls_group_pending_departures(text,uuid) from public, anon, authenticated;
grant execute on function public.mls_group_pending_departures(text,uuid) to authenticated;

-- Preserve the original queue for older consent requests and the sole-member terminal retry.
alter function public.next_mls_group_leave_request(text,uuid)
    rename to next_mls_group_leave_request_before_immediate;
revoke execute on function public.next_mls_group_leave_request_before_immediate(text,uuid)
    from public, anon, authenticated;
create function public.next_mls_group_leave_request(
    p_sender_device_id text, p_conversation_id uuid
) returns uuid language plpgsql security definer set search_path = '' as $$
declare
    exits text[];
begin
    exits := public.mls_group_pending_departures(p_sender_device_id, p_conversation_id);
    if pg_catalog.array_length(exits, 1) > 0 then return exits[1]::uuid; end if;
    return public.next_mls_group_leave_request_before_immediate(p_sender_device_id, p_conversation_id);
end;
$$;
revoke execute on function public.next_mls_group_leave_request(text,uuid) from public, anon, authenticated;
grant execute on function public.next_mls_group_leave_request(text,uuid) to authenticated;

-- The retained author reserves ONE native group removal of the exact departed account set.
-- Only server-recorded own exits, current participant/device and the complete live roster
-- can reserve this Commit. Publication and activation reuse the existing signed-Commit relay.
create function public.reserve_mls_group_departure_commit(
    p_sender_device_id text, p_conversation_id uuid, p_commit_id uuid,
    p_from_epoch bigint, p_from_revision integer, p_to_roster jsonb
) returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    signer text;
    state public.mls_conversation_sessions%rowtype;
    revision integer;
    saved public.mls_group_immediate_removal_intents%rowtype;
    departed jsonb;
    expected_accounts jsonb;
    actual_accounts jsonb;
    count_exited integer;
begin
    if p_sender_device_id is null or p_sender_device_id !~ '^[A-Za-z0-9_-]{8,128}$' or
        p_commit_id is null or p_from_epoch is null or p_from_epoch < 1 or
        p_from_revision is null or p_from_revision <= 0 or
        jsonb_typeof(p_to_roster) is distinct from 'array' or
        jsonb_array_length(p_to_roster) not between 1 and 256 or
        pg_catalog.pg_column_size(p_to_roster) > 131072
    then raise exception 'invalid_mls_commit' using errcode = 'ML030'; end if;
    select d.signature_key into signer from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into revision from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group' and c.mls_from_creation for update;
    if not found or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for update;
    if not found or not state.enabled or state.epoch is distinct from p_from_epoch or
        state.membership_revision is distinct from p_from_revision or
        not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
            'device_id', p_sender_device_id, 'signature_key', signer))
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    select coalesce(jsonb_agg(l.member_id::text order by l.member_id), '[]'::jsonb),
        count(*)::integer into departed, count_exited
    from public.mls_group_immediate_leaves l
    join public.mls_group_leave_requests r on r.conversation_id = l.conversation_id
        and r.requester_id = l.member_id
    where l.conversation_id = p_conversation_id and l.from_epoch = state.epoch
      and l.from_revision = state.membership_revision and l.from_roster = state.roster
      and not exists (select 1 from public.conversation_participants cp
          where cp.conversation_id = l.conversation_id and cp.user_id = l.member_id);
    if count_exited < 1 or count_exited > 255 or
        revision is distinct from state.membership_revision + count_exited or
        exists (select 1 from public.mls_group_immediate_leaves l
            where l.conversation_id = p_conversation_id and l.from_epoch = state.epoch
              and (l.from_revision <> state.membership_revision or l.from_roster <> state.roster))
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    select i.* into saved from public.mls_group_immediate_removal_intents i
    where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch;
    if found then
        if saved.commit_id is distinct from p_commit_id or saved.author_id is distinct from me or
            saved.author_device_id is distinct from p_sender_device_id or
            saved.departed_ids is distinct from departed or
            saved.from_revision is distinct from p_from_revision or
            saved.to_revision is distinct from revision or
            saved.from_roster is distinct from state.roster or
            saved.to_roster is distinct from p_to_roster
        then raise exception 'mls_commit_retry_conflict' using errcode = 'ML032'; end if;
        return true;
    end if;
    if exists (select 1 from public.mls_group_removal_intents i
        where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch) or
        exists (select 1 from public.mls_group_addition_intents i
            where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch) or
        exists (select 1 from public.mls_epoch_commits e
            where e.conversation_id = p_conversation_id and e.from_epoch = state.epoch
              and e.activated_at is null) or
        public.current_mls_wire_roster(p_conversation_id) is distinct from p_to_roster or
        not p_to_roster @> jsonb_build_array(jsonb_build_object('user_id', me,
            'device_id', p_sender_device_id, 'signature_key', signer))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    select coalesce(jsonb_agg(user_id order by user_id), '[]'::jsonb) into expected_accounts
    from (select distinct (leaf ->> 'user_id')::uuid as user_id
        from jsonb_array_elements(state.roster) leaf
        where not departed @> jsonb_build_array(leaf ->> 'user_id')) accounts;
    select coalesce(jsonb_agg(user_id order by user_id), '[]'::jsonb) into actual_accounts
    from (select distinct (leaf ->> 'user_id')::uuid as user_id
        from jsonb_array_elements(p_to_roster) leaf) accounts;
    if expected_accounts is distinct from actual_accounts or
        (select count(*) from public.conversation_participants cp
            where cp.conversation_id = p_conversation_id) <> jsonb_array_length(expected_accounts) or
        not exists (select 1 from jsonb_array_elements(state.roster) leaf
            where departed @> jsonb_build_array(leaf ->> 'user_id'))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    insert into public.mls_group_immediate_removal_intents(conversation_id, from_epoch,
        commit_id, author_id, author_device_id, departed_ids, from_revision, to_revision,
        from_roster, to_roster)
    values (p_conversation_id, p_from_epoch, p_commit_id, me, p_sender_device_id, departed,
        state.membership_revision, revision, state.roster, p_to_roster);
    return true;
end;
$$;
revoke execute on function public.reserve_mls_group_departure_commit(text,uuid,uuid,bigint,integer,jsonb)
    from public, anon, authenticated;
grant execute on function public.reserve_mls_group_departure_commit(text,uuid,uuid,bigint,integer,jsonb)
    to authenticated;

-- No alternate epoch wire is allowed while an immediate exit is pending. The relay carries
-- only an opaque Commit, but native receivers validate the exact signed predecessor tree.
create function public.require_mls_group_departure_commit()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    saved public.mls_group_immediate_removal_intents%rowtype;
begin
    if exists (select 1 from public.mls_group_immediate_leaves l
        where l.conversation_id = new.conversation_id and l.from_epoch = new.from_epoch)
    then
        select i.* into saved from public.mls_group_immediate_removal_intents i
        where i.conversation_id = new.conversation_id and i.from_epoch = new.from_epoch;
        if not found or new.commit_id is distinct from saved.commit_id or
            new.sender_id is distinct from saved.author_id or
            new.sender_device_id is distinct from saved.author_device_id or
            new.from_membership_revision is distinct from saved.from_revision or
            new.to_membership_revision is distinct from saved.to_revision or
            new.from_roster is distinct from saved.from_roster or
            new.to_roster is distinct from saved.to_roster
        then raise exception 'mls_commit_retry_conflict' using errcode = 'ML032'; end if;
    end if;
    return new;
end;
$$;
create trigger mls_epoch_commits_immediate_departure_guard
    before insert on public.mls_epoch_commits
    for each row execute function public.require_mls_group_departure_commit();
revoke execute on function public.require_mls_group_departure_commit()
    from public, anon, authenticated;

-- An old-epoch ciphertext is invalid as soon as membership is revoked, even BEFORE a peer
-- has a chance to stage its native Commit. Every other writer stays on the original guard.
create or replace function public.reject_mls_application_during_membership_intent()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if exists (select 1 from public.mls_group_immediate_leaves l
        where l.conversation_id = new.conversation_id and l.from_epoch = new.epoch)
        or exists (select 1 from public.mls_group_removal_intents r
            where r.conversation_id = new.conversation_id and r.from_epoch = new.epoch)
        or exists (select 1 from public.mls_group_addition_intents a
            where a.conversation_id = new.conversation_id and a.from_epoch = new.epoch)
    then raise exception 'mls_membership_pending' using errcode = 'ML037'; end if;
    return new;
end;
$$;

-- This flag is read-only and does not generate leave consent or turn a pending wire active.
create or replace function public.get_mls_conversation_state(p_conversation_id uuid)
returns table (enabled boolean, group_id text, epoch bigint,
    membership_revision integer, roster jsonb, transition_pending boolean)
language plpgsql security definer set search_path = '' as $$
begin
    perform public.require_auth_session();
    if not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = auth.uid())
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    return query
    select s.enabled, s.group_id, s.epoch, s.membership_revision, s.roster,
        exists (select 1 from public.mls_group_immediate_leaves l
            where l.conversation_id = s.conversation_id and l.from_epoch = s.epoch)
        or exists (select 1 from public.mls_epoch_commits c
            where c.conversation_id = s.conversation_id and c.from_epoch = s.epoch
              and c.activated_at is null)
        or exists (select 1 from public.mls_group_removal_intents r
            where r.conversation_id = s.conversation_id and r.from_epoch = s.epoch)
        or exists (select 1 from public.mls_group_addition_intents a
            where a.conversation_id = s.conversation_id and a.from_epoch = s.epoch)
    from public.mls_conversation_sessions s where s.conversation_id = p_conversation_id;
end;
$$;
notify pgrst, 'reload schema';
