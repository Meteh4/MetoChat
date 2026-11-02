-- First group membership product mutation: REMOVE a non-admin account without a plaintext
-- system message. The author MUST persist the native Commit intent before this RPC. There is
-- no public add/leave RPC yet; both continue to fail closed. This migration does not activate
-- messaging, approve a device identity, or cryptographically verify an opaque Commit.
create table public.mls_group_removal_intents (
    conversation_id uuid not null references public.conversations(id) on delete cascade,
    from_epoch bigint not null check (from_epoch > 0),
    commit_id uuid not null,
    author_id uuid not null,
    author_device_id text not null,
    target_id uuid not null,
    from_revision integer not null check (from_revision > 0),
    to_revision integer not null check (to_revision = from_revision + 1),
    from_roster jsonb not null,
    to_roster jsonb not null,
    created_at timestamptz not null default now(),
    primary key (conversation_id, from_epoch),
    unique (conversation_id, commit_id)
);
alter table public.mls_group_removal_intents enable row level security;
revoke all on table public.mls_group_removal_intents from public, anon, authenticated;

-- Block old or privileged plaintext group-membership writers for an activated MLS group.
-- The narrowly scoped RPC below sets this transaction-local marker ONLY around its delete;
-- the native sender's durable intent must already exist. Creation/initial Welcome writes
-- happen before an MLS session is activated. Future add/leave RPCs need their own reviewed
-- mutation and signed-Commit handoff, not an exemption to this guard.
create function public.require_mls_group_membership_mutation()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    mutation_conversation uuid;
begin
    -- Even an UPDATE that changes the conversation ID must not evade the guard by moving a
    -- protected participant to an unprotected group. Role-only updates do not fire this trigger.
    if tg_op = 'UPDATE' then
        if exists (select 1 from public.mls_conversation_sessions s
            where s.conversation_id in (old.conversation_id, new.conversation_id) and s.enabled)
        then raise exception 'mls_group_commit_required' using errcode = 'ML039'; end if;
        return new;
    end if;
    mutation_conversation := case when tg_op = 'DELETE' then old.conversation_id else new.conversation_id end;
    if exists (
        select 1 from public.mls_conversation_sessions s
        join public.conversations c on c.id = s.conversation_id
        where s.conversation_id = mutation_conversation and s.enabled and c.kind = 'group'
    ) and (tg_op <> 'DELETE' or
        pg_catalog.current_setting('metochat.mls_group_mutation', true) is distinct from
            mutation_conversation::text || ':' || old.user_id::text)
    then raise exception 'mls_group_commit_required' using errcode = 'ML039'; end if;
    if tg_op = 'DELETE' then return old; else return new; end if;
end;
$$;
create trigger conversation_participants_mls_group_mutation_guard
    before insert or delete or update of conversation_id, user_id on public.conversation_participants
    for each row execute function public.require_mls_group_membership_mutation();
revoke execute on function public.require_mls_group_membership_mutation()
    from public, anon, authenticated;

create function public.remove_mls_group_member(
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
    role text;
    signer text;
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
    select cp.role into role from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if role is distinct from 'admin' or me = p_target_id then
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
    select cp.role into role from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = p_target_id;
    if role is null then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    if role = 'admin' then
        raise exception 'group_permission_denied' using errcode = 'MC013'; end if;
    -- The caller may remove ONLY this complete account, never individual live devices,
    -- revise another person's identity key or reorder an incomplete roster.
    select coalesce(jsonb_agg(value order by value ->> 'user_id', value ->> 'device_id'), '[]'::jsonb)
    into expected from jsonb_array_elements(state.roster) value
    where value ->> 'user_id' <> p_target_id::text;
    if expected is distinct from p_to_roster or
        jsonb_array_length(state.roster) <= jsonb_array_length(expected) or
        jsonb_array_length(expected) < 2
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    insert into public.mls_group_removal_intents(conversation_id, from_epoch, commit_id,
        author_id, author_device_id, target_id, from_revision, to_revision, from_roster, to_roster)
    values (p_conversation_id, p_from_epoch, p_commit_id, me, p_sender_device_id,
        p_target_id, p_from_revision, p_from_revision + 1, state.roster, p_to_roster);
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
revoke execute on function public.remove_mls_group_member(text,uuid,uuid,bigint,integer,uuid,jsonb)
    from public, anon, authenticated;
grant execute on function public.remove_mls_group_member(text,uuid,uuid,bigint,integer,uuid,jsonb)
    to authenticated;

-- Publication holds the same conversation lock as the removal RPC. Another installation must
-- not hijack an admin's prepared mutation by publishing a different Commit for its epoch.
create function public.require_mls_group_removal_commit()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    saved public.mls_group_removal_intents%rowtype;
begin
    select i.* into saved from public.mls_group_removal_intents i
    where i.conversation_id = new.conversation_id and i.from_epoch = new.from_epoch;
    if found and (new.commit_id is distinct from saved.commit_id or
        new.sender_id is distinct from saved.author_id or
        new.sender_device_id is distinct from saved.author_device_id or
        new.from_membership_revision is distinct from saved.from_revision or
        new.to_membership_revision is distinct from saved.to_revision or
        new.from_roster is distinct from saved.from_roster or
        new.to_roster is distinct from saved.to_roster)
    then raise exception 'mls_commit_retry_conflict' using errcode = 'ML032'; end if;
    return new;
end;
$$;
create trigger mls_epoch_commits_group_removal_guard
    before insert on public.mls_epoch_commits
    for each row execute function public.require_mls_group_removal_commit();
revoke execute on function public.require_mls_group_removal_commit()
    from public, anon, authenticated;
