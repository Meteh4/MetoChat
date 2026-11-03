-- There is no peer to author an MLS Remove Commit for a group's LAST account.
-- Terminate its server membership instead. The old MLS snapshot is retained for history,
-- but the live roster becomes empty, so no later MLS or legacy write can pass the guards.
-- This is NOT a zero-leaf MLS Commit, a plaintext message, or a local-only hide.
create table public.mls_group_terminal_leaves (
    conversation_id uuid primary key references public.conversations(id) on delete cascade,
    last_member_id uuid not null references public.profiles(id) on delete cascade,
    epoch bigint not null check (epoch > 0),
    membership_revision integer not null check (membership_revision > 0),
    roster jsonb not null check (jsonb_typeof(roster) = 'array' and jsonb_array_length(roster) between 1 and 256),
    closed_at timestamptz not null default now(),
    foreign key (conversation_id, last_member_id) references
        public.mls_group_leave_requests(conversation_id, requester_id)
);
alter table public.mls_group_terminal_leaves enable row level security;
revoke all on table public.mls_group_terminal_leaves from public, anon, authenticated;

-- Keep the original multi-member path unchanged, including its exact Remove Commit retry
-- semantics. The replacement below adds ONLY the fully activated singleton terminal case.
alter function public.request_mls_group_leave(text,uuid)
    rename to request_mls_group_leave_before_shutdown;
revoke execute on function public.request_mls_group_leave_before_shutdown(text,uuid)
    from public, anon, authenticated;

create function public.request_mls_group_leave(
    p_sender_device_id text, p_conversation_id uuid
) returns text language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    signature text;
    state public.mls_conversation_sessions%rowtype;
    revision integer;
    participants integer;
begin
    if p_sender_device_id is null or p_sender_device_id !~ '^[A-Za-z0-9_-]{8,128}$' or
        p_conversation_id is null
    then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select d.signature_key into signature from public.mls_device_directory d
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
    if not found or not state.enabled then
        raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    if exists (select 1 from public.mls_group_terminal_leaves t
        where t.conversation_id = p_conversation_id and t.last_member_id = me
          and t.epoch = state.epoch and t.membership_revision = state.membership_revision
          and t.roster = state.roster and
          not exists (select 1 from public.conversation_participants cp
              where cp.conversation_id = p_conversation_id))
    then return 'left'; end if;
    select count(*)::integer into participants from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id;
    if participants <> 1 or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then
        return public.request_mls_group_leave_before_shutdown(p_sender_device_id, p_conversation_id);
    end if;
    if state.epoch < 1 or revision is distinct from state.membership_revision or
        public.current_mls_wire_roster(p_conversation_id) is distinct from state.roster or
        not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
            'device_id', p_sender_device_id, 'signature_key', signature)) or
        exists (select 1 from jsonb_array_elements(state.roster) leaf
            where leaf ->> 'user_id' is distinct from me::text) or
        exists (select 1 from public.mls_epoch_commits e
            where e.conversation_id = p_conversation_id and e.activated_at is null) or
        exists (select 1 from public.mls_group_removal_intents i
            where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch) or
        exists (select 1 from public.mls_group_addition_intents i
            where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch)
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    -- The first call is the member's explicit consent; later retries can finish an earlier
    -- request after a different member's Remove Commit finally activates. Both are atomic.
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
    -- Do not disable or roll back the historical MLS session: the existing monotonic trigger
    -- forbids that. No account remains authorized to publish, claim, read or rejoin this group.
    return 'left';
end;
$$;
revoke execute on function public.request_mls_group_leave(text,uuid) from public, anon, authenticated;
grant execute on function public.request_mls_group_leave(text,uuid) to authenticated;

-- A foreground worker or a pending-sheet retry may complete an ALREADY consented exit.
-- Never let a forged queue/status response turn a background tick into NEW leave consent.
create function public.finish_existing_mls_group_leave(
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
revoke execute on function public.finish_existing_mls_group_leave(text,uuid)
    from public, anon, authenticated;
grant execute on function public.finish_existing_mls_group_leave(text,uuid) to authenticated;

-- A status read never submits consent or changes membership, including for the singleton.
alter function public.mls_group_leave_status(text,uuid)
    rename to mls_group_leave_status_before_shutdown;
revoke execute on function public.mls_group_leave_status_before_shutdown(text,uuid)
    from public, anon, authenticated;
create function public.mls_group_leave_status(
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
    if exists (select 1 from public.mls_group_terminal_leaves t
        join public.mls_conversation_sessions s on s.conversation_id = t.conversation_id
        where t.conversation_id = p_conversation_id and t.last_member_id = me
          and t.epoch = s.epoch and t.membership_revision = s.membership_revision
          and t.roster = s.roster and
          not exists (select 1 from public.conversation_participants cp
              where cp.conversation_id = p_conversation_id))
    then return 'left'; end if;
    return public.mls_group_leave_status_before_shutdown(p_sender_device_id, p_conversation_id);
end;
$$;
revoke execute on function public.mls_group_leave_status(text,uuid) from public, anon, authenticated;
grant execute on function public.mls_group_leave_status(text,uuid) to authenticated;

-- The existing bounded group queue prioritizes another member's pending request. Only when
-- this account is already the SOLE participant may it return its OWN earlier request to the
-- foreground worker. This is not a self-removal Commit: request_mls_group_leave now closes
-- the empty-recipient group without creating any MLS epoch or plaintext event.
alter function public.next_mls_group_leave_request(text,uuid)
    rename to next_mls_group_leave_request_before_shutdown;
revoke execute on function public.next_mls_group_leave_request_before_shutdown(text,uuid)
    from public, anon, authenticated;
create function public.next_mls_group_leave_request(
    p_sender_device_id text, p_conversation_id uuid
) returns uuid language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    peer uuid;
begin
    peer := public.next_mls_group_leave_request_before_shutdown(p_sender_device_id, p_conversation_id);
    if peer is not null then return peer; end if;
    if exists (select 1 from public.mls_group_leave_requests r
        join public.conversation_participants cp on cp.conversation_id = r.conversation_id
            and cp.user_id = r.requester_id
        join public.mls_conversation_sessions s on s.conversation_id = r.conversation_id
        join public.conversations c on c.id = r.conversation_id
        join public.mls_device_directory d on d.user_id = me and d.device_id = p_sender_device_id
        where r.conversation_id = p_conversation_id and r.requester_id = me
          and c.kind = 'group' and c.mls_from_creation and c.group_sender_key_version = s.membership_revision
          and s.enabled and s.epoch >= 1 and
          s.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
              'device_id', p_sender_device_id, 'signature_key', d.signature_key)) and
          public.current_mls_wire_roster(p_conversation_id) = s.roster and
          (select count(*) from public.conversation_participants member
              where member.conversation_id = p_conversation_id) = 1)
    then return me; end if;
    return null;
end;
$$;
revoke execute on function public.next_mls_group_leave_request(text,uuid) from public, anon, authenticated;
grant execute on function public.next_mls_group_leave_request(text,uuid) to authenticated;
notify pgrst, 'reload schema';
