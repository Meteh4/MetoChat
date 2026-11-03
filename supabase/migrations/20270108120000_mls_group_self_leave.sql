-- MLS group self-leave is an authenticated metadata request, never a plaintext message.
-- The requester is NOT removed until another current member stages the exact native MLS
-- Remove Commit and executes the protected mutation. OpenMLS cannot commit one's own removal.
-- A lone remaining installation is a valid MLS group (OpenMLS starts with one leaf); initial
-- group creation still requires at least two people and never publishes a singleton Welcome.
create table public.mls_group_leave_requests (
    conversation_id uuid not null references public.conversations(id) on delete cascade,
    requester_id uuid not null references public.profiles(id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (conversation_id, requester_id)
);
alter table public.mls_group_leave_requests enable row level security;
revoke all on table public.mls_group_leave_requests from public, anon, authenticated;

-- Rejoining after a completed leave must not inherit the old request: an old consent is
-- NEVER authorization to remove this new membership. Only a real participant INSERT clears it.
create function public.clear_mls_group_leave_on_rejoin()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    delete from public.mls_group_leave_requests r
    where r.conversation_id = new.conversation_id and r.requester_id = new.user_id;
    return null;
end;
$$;
create trigger conversation_participants_clear_old_mls_leave
    after insert on public.conversation_participants
    for each row execute function public.clear_mls_group_leave_on_rejoin();
revoke execute on function public.clear_mls_group_leave_on_rejoin()
    from public, anon, authenticated;

-- No content or SQLCipher key is carried by this request. It is idempotent, and a signed
-- Commit plus exact ACK/activation (not this request) is what ends access to later epochs.
create function public.request_mls_group_leave(
    p_sender_device_id text, p_conversation_id uuid
) returns text language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    state public.mls_conversation_sessions%rowtype;
    revision integer;
begin
    if p_sender_device_id is null or p_sender_device_id !~ '^[A-Za-z0-9_-]{8,128}$' or
        p_conversation_id is null
    then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    perform 1 from public.mls_device_directory d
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
    if not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me) then
        if exists (select 1 from public.mls_group_leave_requests r
            join public.mls_group_removal_intents i on i.conversation_id = r.conversation_id
                and i.target_id = r.requester_id
            join public.mls_epoch_commits e on e.conversation_id = i.conversation_id
                and e.commit_id = i.commit_id and e.activated_at is not null
            where r.conversation_id = p_conversation_id and r.requester_id = me
                and state.epoch >= e.to_epoch and
                not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me)))
        then return 'left'; end if;
        if exists (select 1 from public.mls_group_leave_requests r
            join public.mls_group_removal_intents i on i.conversation_id = r.conversation_id
                and i.target_id = r.requester_id and i.from_epoch = state.epoch
            where r.conversation_id = p_conversation_id and r.requester_id = me)
        then return 'pending'; end if;
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    if exists (select 1 from public.mls_group_leave_requests r
        where r.conversation_id = p_conversation_id and r.requester_id = me)
    then return 'pending'; end if;
    if revision is distinct from state.membership_revision or state.epoch < 1 or
        public.current_mls_wire_roster(p_conversation_id) is distinct from state.roster or
        not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
            'device_id', p_sender_device_id)) or
        (select count(*) from public.conversation_participants cp
            where cp.conversation_id = p_conversation_id) < 2 or
        exists (select 1 from public.mls_epoch_commits e
            where e.conversation_id = p_conversation_id and e.activated_at is null) or
        exists (select 1 from public.mls_group_removal_intents i
            where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch) or
        exists (select 1 from public.mls_group_addition_intents i
            where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch)
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    insert into public.mls_group_leave_requests(conversation_id, requester_id)
    values (p_conversation_id, me);
    return 'pending';
end;
$$;
revoke execute on function public.request_mls_group_leave(text,uuid) from public, anon, authenticated;
grant execute on function public.request_mls_group_leave(text,uuid) to authenticated;

-- Read without creating a leave request. The UI must not accidentally consent to leaving
-- merely by opening settings, and cannot call a pending mutation "left" before activation.
create function public.mls_group_leave_status(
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
    if not exists (select 1 from public.mls_group_leave_requests r
        where r.conversation_id = p_conversation_id and r.requester_id = me)
    then
        if exists (select 1 from public.conversation_participants cp
            where cp.conversation_id = p_conversation_id and cp.user_id = me)
        then return null; end if;
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    if exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then return 'pending'; end if;
    if exists (select 1 from public.mls_group_removal_intents i
        join public.mls_epoch_commits e on e.conversation_id = i.conversation_id
            and e.commit_id = i.commit_id and e.activated_at is not null
        where i.conversation_id = p_conversation_id and i.target_id = me
            and state.epoch >= e.to_epoch and
            not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me)))
    then return 'left'; end if;
    if exists (select 1 from public.mls_group_removal_intents i
        where i.conversation_id = p_conversation_id and i.target_id = me
            and i.from_epoch = state.epoch)
    then return 'pending'; end if;
    raise exception 'conversation_not_found' using errcode = 'ML006';
end;
$$;
revoke execute on function public.mls_group_leave_status(text,uuid) from public, anon, authenticated;
grant execute on function public.mls_group_leave_status(text,uuid) to authenticated;

-- Bounded work queue: only a live enrolled installation in the SAME group can see its next
-- pending peer; the requester must still be a participant. Never return the caller themself.
create function public.next_mls_group_leave_request(
    p_sender_device_id text, p_conversation_id uuid
) returns uuid language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    result uuid;
begin
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    if not exists (select 1 from public.conversations c
        join public.conversation_participants cp on cp.conversation_id = c.id
        join public.mls_conversation_sessions s on s.conversation_id = c.id
        join public.mls_device_directory d on d.user_id = me and d.device_id = p_sender_device_id
        where c.id = p_conversation_id and c.kind = 'group' and c.mls_from_creation
            and cp.user_id = me and s.enabled and s.roster @> jsonb_build_array(
                jsonb_build_object('user_id', me, 'device_id', p_sender_device_id,
                    'signature_key', d.signature_key)))
    then
        -- The active-chat scan also visits encrypted direct chats. They have no leave queue;
        -- an outsider still gets ML006 and learns nothing about this conversation.
        if exists (select 1 from public.conversations c
            join public.conversation_participants cp on cp.conversation_id = c.id
            where c.id = p_conversation_id and c.kind = 'direct' and cp.user_id = me)
        then return null; end if;
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    select r.requester_id into result from public.mls_group_leave_requests r
    join public.conversation_participants cp on cp.conversation_id = r.conversation_id
        and cp.user_id = r.requester_id
    where r.conversation_id = p_conversation_id and r.requester_id <> me
    order by r.created_at, r.requester_id limit 1;
    return result;
end;
$$;
revoke execute on function public.next_mls_group_leave_request(text,uuid) from public, anon, authenticated;
grant execute on function public.next_mls_group_leave_request(text,uuid) to authenticated;

-- The old member admin path is unchanged. A real leave request authorizes an otherwise
-- non-admin retained member to commit the exact complete account removal. If that account
-- was the last admin, promote a remaining member atomically with the deletion.
create or replace function public.remove_mls_group_member(
    p_sender_device_id text, p_conversation_id uuid, p_commit_id uuid,
    p_from_epoch bigint, p_from_revision integer, p_target_id uuid, p_to_roster jsonb
) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    active_revision integer;
    state public.mls_conversation_sessions%rowtype;
    saved public.mls_group_removal_intents%rowtype;
    expected jsonb;
    actor_role text;
    target_role text;
    signer text;
    requested boolean;
    successor uuid;
begin
    if p_commit_id is null or p_target_id is null or p_from_epoch is null or p_from_epoch < 1 or
        p_from_revision is null or p_from_revision < 1 or
        pg_catalog.jsonb_typeof(p_to_roster) is distinct from 'array'
    then raise exception 'invalid_mls_commit' using errcode = 'ML030'; end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into active_revision from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group' for update;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select cp.role into actor_role from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if actor_role is null or me = p_target_id then
        raise exception 'group_permission_denied' using errcode = 'MC013'; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for update;
    if not found or not state.enabled then
        raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    select d.signature_key into signer from public.mls_device_directory d
    where d.user_id = me and d.device_id = p_sender_device_id;
    if not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
        'device_id', p_sender_device_id, 'signature_key', signer))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;

    -- The exact original author can safely retry after a lost RPC result. Never remove the
    -- participant twice, including after activation or a later, unrelated device transition.
    select i.* into saved from public.mls_group_removal_intents i
    where i.conversation_id = p_conversation_id and i.from_epoch = p_from_epoch;
    if found then
        if saved.commit_id is distinct from p_commit_id or saved.author_id is distinct from me or
            saved.author_device_id is distinct from p_sender_device_id or
            saved.target_id is distinct from p_target_id or
            saved.from_revision is distinct from p_from_revision or
            saved.to_revision is distinct from p_from_revision + 1 or
            saved.to_roster is distinct from p_to_roster
        then raise exception 'mls_commit_retry_conflict' using errcode = 'ML032'; end if;
        return true;
    end if;
    if state.epoch is distinct from p_from_epoch or
        state.membership_revision is distinct from p_from_revision or
        active_revision is distinct from p_from_revision or
        public.current_mls_wire_roster(p_conversation_id) is distinct from state.roster or
        exists (select 1 from public.mls_epoch_commits c
            where c.conversation_id = p_conversation_id and c.activated_at is null)
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    select cp.role into target_role from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = p_target_id;
    if target_role is null then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    -- Admins retain their existing removal right. A non-admin author can remove ONLY an
    -- account whose OWN authenticated installation recorded a still-pending leave request.
    select exists (select 1 from public.mls_group_leave_requests r
        where r.conversation_id = p_conversation_id and r.requester_id = p_target_id)
    into requested;
    if (actor_role <> 'admin' and not requested) or
        (target_role = 'admin' and not requested)
    then raise exception 'group_permission_denied' using errcode = 'MC013'; end if;
    -- The caller may remove ONLY this complete account, never individual live devices,
    -- revise another person's identity key or reorder an incomplete roster.
    select coalesce(jsonb_agg(value order by value ->> 'user_id', value ->> 'device_id'), '[]'::jsonb)
    into expected from jsonb_array_elements(state.roster) value
    where value ->> 'user_id' <> p_target_id::text;
    if expected is distinct from p_to_roster or
        jsonb_array_length(state.roster) <= jsonb_array_length(expected) or
        jsonb_array_length(expected) < 1
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    insert into public.mls_group_removal_intents(conversation_id, from_epoch, commit_id,
        author_id, author_device_id, target_id, from_revision, to_revision, from_roster, to_roster)
    values (p_conversation_id, p_from_epoch, p_commit_id, me, p_sender_device_id,
        p_target_id, p_from_revision, p_from_revision + 1, state.roster, p_to_roster);
    -- The last administrator requested their OWN exit: promote a remaining participant in
    -- the SAME transaction as the protected deletion. No one else can force an admin out.
    if requested and not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.role = 'admin'
          and cp.user_id <> p_target_id)
    then
        select cp.user_id into successor from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id <> p_target_id
        order by cp.joined_at, cp.user_id limit 1 for update;
        if successor is null then raise exception 'group_last_administrator' using errcode = 'MC014'; end if;
        perform pg_catalog.set_config('metochat.mls_group_role',
            p_conversation_id::text || ':' || successor::text || ':admin', true);
        update public.conversation_participants cp set role = 'admin'
        where cp.conversation_id = p_conversation_id and cp.user_id = successor;
    end if;
    perform pg_catalog.set_config('metochat.mls_group_mutation',
        p_conversation_id::text || ':' || p_target_id::text, true);
    delete from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = p_target_id;
    -- The pre-existing membership trigger bumps group_sender_key_version exactly once.
    select c.group_sender_key_version into active_revision from public.conversations c
    where c.id = p_conversation_id;
    if active_revision is distinct from p_from_revision + 1 or
        public.current_mls_wire_roster(p_conversation_id) is distinct from p_to_roster
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    return true;
end;
$$;

-- A one-leaf successor is needed for a two-person group. Initial group
-- birth remains >=2, while all later changed-roster validation still checks the complete tree.
alter table public.mls_epoch_commits drop constraint mls_epoch_commits_to_roster_check;
alter table public.mls_epoch_commits add constraint mls_epoch_commits_to_roster_check
    check (jsonb_typeof(to_roster) = 'array' and jsonb_array_length(to_roster) between 1 and 256);

create or replace function public.publish_mls_epoch_commit(
    p_sender_device_id text, p_conversation_id uuid, p_commit_id uuid, p_from_epoch bigint,
    p_group_id text, p_membership_revision integer, p_roster jsonb, p_commit_wire text,
    p_welcome_recipients jsonb default '[]'::jsonb, p_welcome_wire text default null,
    p_wire_version smallint default 1
)
returns public.mls_epoch_commits
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_signature text;
    state public.mls_conversation_sessions%rowtype;
    saved public.mls_epoch_commits%rowtype;
    current_revision integer;
    live_roster jsonb;
    expected_targets jsonb;
    provided_targets jsonb;
    target jsonb;
    previous_device jsonb;
begin
    if p_commit_id is null or p_from_epoch is null or p_from_epoch < 1 or
        p_from_epoch >= 9223372036854775807 or p_sender_device_id is null or
        p_sender_device_id !~ '^[A-Za-z0-9_-]{8,128}$' or
        p_group_id is null or p_group_id !~ '^[A-Za-z0-9+/]{43}=$' or
        p_membership_revision is null or p_membership_revision <= 0 or
        p_wire_version is distinct from 1 or p_roster is null or
        jsonb_typeof(p_roster) is distinct from 'array' or
        jsonb_array_length(p_roster) not between 1 and 256 or
        pg_catalog.pg_column_size(p_roster) > 131072 or
        p_welcome_recipients is null or jsonb_typeof(p_welcome_recipients) is distinct from 'array' or
        jsonb_array_length(p_welcome_recipients) > 256 or
        p_commit_wire is null or char_length(p_commit_wire) not between 44 and 349528 or
        p_commit_wire !~ '^[A-Za-z0-9+/]+={0,2}$' or
        (p_welcome_wire is not null and (char_length(p_welcome_wire) not between 44 and 349528 or
            p_welcome_wire !~ '^[A-Za-z0-9+/]+={0,2}$'))
    then raise exception 'invalid_mls_commit' using errcode = 'ML030'; end if;
    if pg_catalog.encode(pg_catalog.decode(p_group_id, 'base64'), 'base64') <> p_group_id or
       pg_catalog.octet_length(pg_catalog.decode(p_group_id, 'base64')) <> 32 or
       pg_catalog.replace(pg_catalog.replace(pg_catalog.encode(
           pg_catalog.decode(p_commit_wire, 'base64'), 'base64'), pg_catalog.chr(10), ''), pg_catalog.chr(13), '') <> p_commit_wire or
       pg_catalog.octet_length(pg_catalog.decode(p_commit_wire, 'base64')) > 262144
    then raise exception 'invalid_mls_commit' using errcode = 'ML030'; end if;
    if p_welcome_wire is not null and (
       pg_catalog.replace(pg_catalog.replace(pg_catalog.encode(
           pg_catalog.decode(p_welcome_wire, 'base64'), 'base64'), pg_catalog.chr(10), ''), pg_catalog.chr(13), '') <> p_welcome_wire or
       pg_catalog.octet_length(pg_catalog.decode(p_welcome_wire, 'base64')) > 262144
    ) then raise exception 'invalid_mls_commit' using errcode = 'ML030'; end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select d.signature_key into own_signature from public.mls_device_directory d
    where d.user_id = me and d.device_id = p_sender_device_id;
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id for update;
    if not found or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    -- Only the exact sender can retrieve an already committed wire after a lost response.
    -- Never re-encrypt or overwrite an earlier Commit, even after a subsequent epoch change.
    select c.* into saved from public.mls_epoch_commits c
    where c.sender_id = me and c.commit_id = p_commit_id;
    if found then
        if saved.conversation_id is distinct from p_conversation_id or
            saved.sender_device_id is distinct from p_sender_device_id or
            saved.group_id is distinct from p_group_id or saved.from_epoch is distinct from p_from_epoch or
            saved.to_membership_revision is distinct from p_membership_revision or
            saved.to_roster is distinct from p_roster or saved.commit_wire is distinct from p_commit_wire or
            saved.welcome_recipients is distinct from p_welcome_recipients or
            saved.welcome_wire is distinct from p_welcome_wire or saved.wire_version is distinct from p_wire_version
        then raise exception 'mls_commit_retry_conflict' using errcode = 'ML032'; end if;
        return saved;
    end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for share;
    if not found or not state.enabled or state.epoch <> p_from_epoch or
        state.group_id <> p_group_id or p_membership_revision < state.membership_revision or
        exists (select 1 from public.mls_epoch_commits c
            where c.conversation_id = p_conversation_id and c.activated_at is null)
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    if not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
        'device_id', p_sender_device_id, 'signature_key', own_signature))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    perform 1 from public.mls_directory_revisions r
    join public.conversation_participants cp on cp.user_id = r.user_id
    where cp.conversation_id = p_conversation_id for share of r;
    live_roster := public.current_mls_wire_roster(p_conversation_id);
    if live_roster = '[]'::jsonb or live_roster @> '[{"signature_key":null}]'::jsonb or
        live_roster @> '[{"device_id":null}]'::jsonb or
        live_roster <> p_roster or current_revision is distinct from p_membership_revision or
        not p_roster @> jsonb_build_array(jsonb_build_object('user_id', me,
            'device_id', p_sender_device_id, 'signature_key', own_signature))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    -- Reusing a device ID with a different signer is ambiguous to a stored MLS credential.
    -- Device rekey must use a NEW device ID and an independently reviewed identity transition.
    if exists (select 1 from jsonb_array_elements(state.roster) old_member
        join jsonb_array_elements(p_roster) new_member
          on old_member ->> 'user_id' = new_member ->> 'user_id'
         and old_member ->> 'device_id' = new_member ->> 'device_id'
        where old_member ->> 'signature_key' is distinct from new_member ->> 'signature_key')
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    select coalesce(jsonb_agg(jsonb_build_object('user_id', new_member ->> 'user_id',
        'device_id', new_member ->> 'device_id') order by new_member ->> 'user_id',
        new_member ->> 'device_id'), '[]'::jsonb) into expected_targets
    from jsonb_array_elements(p_roster) new_member
    where not exists (select 1 from jsonb_array_elements(state.roster) old_member
        where old_member ->> 'user_id' = new_member ->> 'user_id' and
            old_member ->> 'device_id' = new_member ->> 'device_id');
    if jsonb_array_length(expected_targets) <> jsonb_array_length(p_welcome_recipients) or
        (expected_targets = '[]'::jsonb) is distinct from (p_welcome_wire is null)
    then raise exception 'mls_commit_targets_changed' using errcode = 'ML033'; end if;
    for target in select value from jsonb_array_elements(p_welcome_recipients) loop
        if jsonb_typeof(target) is distinct from 'object' or
            jsonb_typeof(target -> 'user_id') is distinct from 'string' or
            jsonb_typeof(target -> 'device_id') is distinct from 'string' or
            jsonb_typeof(target -> 'package_ref') is distinct from 'string' or
            (target - 'user_id' - 'device_id' - 'package_ref') <> '{}'::jsonb or
            (target ->> 'user_id') !~ '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$' or
            (target ->> 'device_id') !~ '^[A-Za-z0-9_-]{8,128}$' or
            (target ->> 'package_ref') !~ '^[A-Za-z0-9+/]{43}=$'
        then raise exception 'invalid_mls_commit' using errcode = 'ML030'; end if;
        perform 1 from public.mls_key_packages kp
        where kp.package_ref = target ->> 'package_ref' and
            kp.user_id = (target ->> 'user_id')::uuid and kp.device_id = target ->> 'device_id' and
            kp.claimed_by = me and kp.claimed_at is not null and kp.expires_at > now() and
            kp.claimed_conversation_id = p_conversation_id and
            kp.claimed_sender_device_id = p_sender_device_id and kp.claimed_commit_id = p_commit_id
        for share;
        if not found then raise exception 'mls_package_claim_required' using errcode = 'ML021'; end if;
    end loop;
    select coalesce(jsonb_agg(jsonb_build_object('user_id', value ->> 'user_id',
        'device_id', value ->> 'device_id') order by value ->> 'user_id',
        value ->> 'device_id'), '[]'::jsonb) into provided_targets
    from jsonb_array_elements(p_welcome_recipients);
    if provided_targets <> expected_targets then
        raise exception 'mls_commit_targets_changed' using errcode = 'ML033'; end if;
    -- The sender must reconcile its native pending application outbox before creating a Commit.
    -- SQL cannot inspect that local vault; this order covers only ALREADY published wires.
    insert into public.mls_epoch_commits(conversation_id, commit_id, sender_id, sender_device_id,
        group_id, from_epoch, to_epoch, from_membership_revision, to_membership_revision,
        from_roster, to_roster, wire_version, commit_wire, welcome_recipients, welcome_wire,
        delivery_order)
    values (p_conversation_id, p_commit_id, me, p_sender_device_id, p_group_id, p_from_epoch,
        p_from_epoch + 1, state.membership_revision, p_membership_revision, state.roster, p_roster,
        p_wire_version, p_commit_wire, p_welcome_recipients, p_welcome_wire,
        pg_catalog.nextval(pg_catalog.pg_get_serial_sequence('public.mls_application_messages', 'delivery_order')))
    returning * into saved;
    for previous_device in select value from jsonb_array_elements(state.roster) loop
        if exists (select 1 from jsonb_array_elements(p_roster) new_member
            where new_member ->> 'user_id' = previous_device ->> 'user_id' and
                new_member ->> 'device_id' = previous_device ->> 'device_id' and
                new_member ->> 'signature_key' = previous_device ->> 'signature_key')
        then
            insert into public.mls_epoch_commit_recipients(conversation_id, from_epoch, user_id, device_id)
            values (p_conversation_id, p_from_epoch, (previous_device ->> 'user_id')::uuid,
                previous_device ->> 'device_id');
        end if;
    end loop;
    for target in select value from jsonb_array_elements(p_welcome_recipients) loop
        insert into public.mls_epoch_welcome_recipients(conversation_id, from_epoch,
            user_id, device_id, package_ref)
        values (p_conversation_id, p_from_epoch, (target ->> 'user_id')::uuid,
            target ->> 'device_id', target ->> 'package_ref');
    end loop;
    return saved;
end;
$$;
notify pgrst, 'reload schema';
