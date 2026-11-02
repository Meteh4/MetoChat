-- Add ONE friend account to an active MLS group without a plaintext membership event. The
-- group administrator must first read this complete, prospective roster and persist a native
-- Commit intent BEFORE this RPC adds the participant or claims any one-time KeyPackage. Only
-- the exact author/Commit may publish the successor epoch. A server cannot verify OpenMLS
-- signatures or independently authenticate a friend's device: verify-before-send remains on.
create table public.mls_group_addition_intents (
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
alter table public.mls_group_addition_intents enable row level security;
revoke all on table public.mls_group_addition_intents from public, anon, authenticated;

-- The earlier removal RPC can still delete its ONE bound target. Only this addition RPC may
-- insert its ONE bound target. Identity-changing UPDATEs remain forbidden in an enabled group.
create or replace function public.require_mls_group_membership_mutation()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    mutation_conversation uuid;
begin
    if tg_op = 'UPDATE' then
        if exists (select 1 from public.mls_conversation_sessions s
            where s.conversation_id in (old.conversation_id, new.conversation_id) and s.enabled)
        then raise exception 'mls_group_commit_required' using errcode = 'ML039'; end if;
        return new;
    end if;
    if tg_op = 'DELETE' then
        mutation_conversation := old.conversation_id;
        if exists (select 1 from public.mls_conversation_sessions s
            join public.conversations c on c.id = s.conversation_id
            where s.conversation_id = mutation_conversation and s.enabled and c.kind = 'group') and
            pg_catalog.current_setting('metochat.mls_group_mutation', true) is distinct from
                mutation_conversation::text || ':' || old.user_id::text
        then raise exception 'mls_group_commit_required' using errcode = 'ML039'; end if;
        return old;
    end if;
    mutation_conversation := new.conversation_id;
    if exists (select 1 from public.mls_conversation_sessions s
        join public.conversations c on c.id = s.conversation_id
        where s.conversation_id = mutation_conversation and s.enabled and c.kind = 'group') and
        pg_catalog.current_setting('metochat.mls_group_addition', true) is distinct from
            mutation_conversation::text || ':' || new.user_id::text
    then raise exception 'mls_group_commit_required' using errcode = 'ML039'; end if;
    return new;
end;
$$;

-- This does not reserve a package or mutate a participant. A missing/unregistered live
-- installation remains in the directory as NULL and makes planning fail, never silently drops
-- a target. The apply RPC repeats the snapshot under the conversation lock.
create function public.plan_mls_group_addition(
    p_sender_device_id text, p_conversation_id uuid, p_target_id uuid
) returns table (group_id text, from_epoch bigint, from_membership_revision integer,
    to_membership_revision integer, from_roster jsonb, to_roster jsonb)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    v_state public.mls_conversation_sessions%rowtype;
    v_revision integer;
    v_role text;
    v_key text;
    v_targets jsonb;
    v_roster jsonb;
begin
    if p_target_id is null or p_target_id = me or p_sender_device_id is null then
        raise exception 'group_permission_denied' using errcode = 'MC013'; end if;
    select d.signature_key into v_key from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into v_revision from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group' for share;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select cp.role into v_role from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if v_role is distinct from 'admin' then
        raise exception 'group_permission_denied' using errcode = 'MC013'; end if;
    if exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = p_target_id)
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    if not exists (select 1 from public.friendships f where f.status = 'accepted'
        and least(f.requester_id, f.addressee_id) = least(me, p_target_id)
        and greatest(f.requester_id, f.addressee_id) = greatest(me, p_target_id)) or
        public.users_block_each_other(me, p_target_id)
    then raise exception 'not_friends' using errcode = 'MC006'; end if;
    if (select count(*) from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id) >= 100
    then raise exception 'group_too_many_members' using errcode = 'MC015'; end if;
    select s.* into v_state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for share;
    if not found or not v_state.enabled or v_state.epoch < 1 or
        v_state.membership_revision < 1 or v_state.membership_revision >= 2147483647 or
        v_revision is distinct from v_state.membership_revision or
        exists (select 1 from public.mls_epoch_commits e
            where e.conversation_id = p_conversation_id and e.activated_at is null)
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    if not v_state.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
        'device_id', p_sender_device_id, 'signature_key', v_key)) or
        public.current_mls_wire_roster(p_conversation_id) is distinct from v_state.roster
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    -- Registration/revocation of the prospective account must not race this directory read.
    perform 1 from public.mls_directory_revisions r where r.user_id = p_target_id for share;
    if not found then raise exception 'mls_directory_changed' using errcode = 'ML007'; end if;
    select coalesce(jsonb_agg(jsonb_build_object(
        'user_id', p_target_id, 'revision', coalesce(r.revision, 0),
        'device_id', active.device_id, 'signature_key', d.signature_key,
        'credential_identity', case when d.signature_key is not null then
            'metochat:mls:v1:' || p_target_id::text || ':' || active.device_id end)
        order by active.device_id), '[]'::jsonb) into v_targets
    from (select distinct ds.device_id from auth.sessions a
        left join public.device_sessions ds on ds.auth_session_id = a.id and ds.user_id = a.user_id
        where a.user_id = p_target_id and
            (ds.auth_session_id is null or ds.revoked_at is null)) active
    left join public.mls_directory_revisions r on r.user_id = p_target_id
    left join public.mls_device_directory d on d.user_id = p_target_id
        and d.device_id = active.device_id and d.revoked_at is null;
    if jsonb_array_length(v_targets) < 1 or v_targets @> '[{"signature_key":null}]'::jsonb or
        v_targets @> '[{"device_id":null}]'::jsonb or
        v_targets @> '[{"revision":0}]'::jsonb or
        jsonb_array_length(v_state.roster) + jsonb_array_length(v_targets) > 256
    then raise exception 'mls_directory_changed' using errcode = 'ML007'; end if;
    -- An enrolled target without one-time packages cannot join this Commit yet. This is only
    -- a preflight: the apply RPC rechecks under its conversation lock, but another chat can
    -- consume a package after the roster is frozen. Never treat this as a reservation.
    if exists (
        select 1 from pg_catalog.jsonb_array_elements(v_targets) device
        where not exists (
            select 1 from public.mls_key_packages kp
            where kp.user_id = p_target_id and kp.device_id = device ->> 'device_id'
              and kp.claimed_at is null
              and kp.expires_at > pg_catalog.now() + interval '1 minute'
        )
    ) then raise exception 'mls_key_package_unavailable' using errcode = 'ML005'; end if;
    select jsonb_agg(value order by value ->> 'user_id', value ->> 'device_id') into v_roster
    from jsonb_array_elements(v_state.roster || v_targets) value;
    return query select v_state.group_id, v_state.epoch, v_state.membership_revision,
        v_state.membership_revision + 1, v_state.roster, v_roster;
end;
$$;
revoke execute on function public.plan_mls_group_addition(text,uuid,uuid)
    from public, anon, authenticated;
grant execute on function public.plan_mls_group_addition(text,uuid,uuid) to authenticated;

create function public.add_mls_group_member(
    p_sender_device_id text, p_conversation_id uuid, p_commit_id uuid,
    p_from_epoch bigint, p_from_revision integer, p_target_id uuid, p_to_roster jsonb
) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    v_role text;
    v_saved public.mls_group_addition_intents%rowtype;
    v_plan record;
    v_revision integer;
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
    select c.group_sender_key_version into v_revision from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group' for update;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select cp.role into v_role from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if v_role is distinct from 'admin' then
        raise exception 'group_permission_denied' using errcode = 'MC013'; end if;
    select i.* into v_saved from public.mls_group_addition_intents i
    where i.conversation_id = p_conversation_id and i.from_epoch = p_from_epoch;
    if found then
        if v_saved.commit_id is distinct from p_commit_id or
            v_saved.author_id is distinct from me or
            v_saved.author_device_id is distinct from p_sender_device_id or
            v_saved.target_id is distinct from p_target_id or
            v_saved.from_revision is distinct from p_from_revision or
            v_saved.to_revision is distinct from p_from_revision + 1 or
            v_saved.to_roster is distinct from p_to_roster
        then raise exception 'mls_commit_retry_conflict' using errcode = 'ML032'; end if;
        return true;
    end if;
    select * into v_plan from public.plan_mls_group_addition(
        p_sender_device_id, p_conversation_id, p_target_id);
    if not found or v_plan.from_epoch is distinct from p_from_epoch or
        v_plan.from_membership_revision is distinct from p_from_revision or
        v_plan.to_roster is distinct from p_to_roster or
        v_plan.to_membership_revision is distinct from p_from_revision + 1 or
        v_revision is distinct from p_from_revision
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    insert into public.mls_group_addition_intents(conversation_id, from_epoch, commit_id,
        author_id, author_device_id, target_id, from_revision, to_revision, from_roster, to_roster)
    values (p_conversation_id, p_from_epoch, p_commit_id, me, p_sender_device_id,
        p_target_id, p_from_revision, p_from_revision + 1, v_plan.from_roster, p_to_roster);
    perform pg_catalog.set_config('metochat.mls_group_addition',
        p_conversation_id::text || ':' || p_target_id::text, true);
    insert into public.conversation_participants(conversation_id,user_id,role)
    values (p_conversation_id,p_target_id,'member');
    select c.group_sender_key_version into v_revision from public.conversations c
    where c.id = p_conversation_id;
    if v_revision is distinct from p_from_revision + 1 or
        public.current_mls_wire_roster(p_conversation_id) is distinct from p_to_roster
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    return true;
end;
$$;
revoke execute on function public.add_mls_group_member(text,uuid,uuid,bigint,integer,uuid,jsonb)
    from public, anon, authenticated;
grant execute on function public.add_mls_group_member(text,uuid,uuid,bigint,integer,uuid,jsonb)
    to authenticated;

-- Same lock as the authoring mutation: another member cannot replace the exact Commit ID with
-- a different publication after the admin has already added this account on the server.
create function public.require_mls_group_addition_commit()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    saved public.mls_group_addition_intents%rowtype;
begin
    select i.* into saved from public.mls_group_addition_intents i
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
create trigger mls_epoch_commits_group_addition_guard
    before insert on public.mls_epoch_commits
    for each row execute function public.require_mls_group_addition_commit();
revoke execute on function public.require_mls_group_addition_commit()
    from public, anon, authenticated;

-- Another retained member must not deplete a new member's single-use packages with a rival
-- Commit ID while the admin's participant mutation is already durable. The enclosing claim
-- transaction rolls back its preceding one-time claim if this BEFORE UPDATE rejects binding.
create function public.require_mls_group_addition_claim()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    saved public.mls_group_addition_intents%rowtype;
begin
    if new.claimed_commit_id is null or new.claimed_conversation_id is null then return new; end if;
    select i.* into saved from public.mls_group_addition_intents i
    join public.mls_conversation_sessions s on s.conversation_id = i.conversation_id
        and s.epoch = i.from_epoch
    where i.conversation_id = new.claimed_conversation_id;
    if found and (new.claimed_commit_id is distinct from saved.commit_id or
        new.claimed_by is distinct from saved.author_id or
        new.claimed_sender_device_id is distinct from saved.author_device_id or
        new.user_id is distinct from saved.target_id)
    then raise exception 'mls_commit_retry_conflict' using errcode = 'ML032'; end if;
    return new;
end;
$$;
create trigger mls_key_packages_group_addition_claim_guard
    before update of claimed_commit_id on public.mls_key_packages
    for each row execute function public.require_mls_group_addition_claim();
revoke execute on function public.require_mls_group_addition_claim()
    from public, anon, authenticated;

-- The original generic claim RPC would let any participant consume a member's one-time
-- package without a bootstrap/Commit binding. Production uses only the security-definer
-- initial/epoch claim wrappers, which still execute the underlying helper as the SQL owner.
revoke execute on function public.claim_mls_key_package(text,uuid,uuid,text,bigint,text)
    from public, anon, authenticated;

-- An initial-Welcome claim is valid only BEFORE a Welcome exists. The old wrapper can otherwise
-- be invoked with an arbitrary bootstrap ID AFTER activation to drain a newly added account's
-- packages, bypassing the epoch Commit claim guard. Aborting the wrapper's second UPDATE also
-- rolls back its first one-time claim in the same transaction. An exact earlier claim retry
-- returns the existing row without changing any package after Welcome publication.
create function public.require_mls_pre_welcome_package_claim()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if new.claimed_bootstrap_id is not null and new.claimed_conversation_id is not null and (
        exists (select 1 from public.mls_initial_welcomes w
            where w.conversation_id = new.claimed_conversation_id) or
        exists (select 1 from public.mls_conversation_sessions s
            where s.conversation_id = new.claimed_conversation_id)
    ) then raise exception 'mls_bootstrap_unavailable' using errcode = 'ML024'; end if;
    return new;
end;
$$;
create trigger mls_key_packages_pre_welcome_claim_guard
    before update of claimed_bootstrap_id on public.mls_key_packages
    for each row execute function public.require_mls_pre_welcome_package_claim();
revoke execute on function public.require_mls_pre_welcome_package_claim()
    from public, anon, authenticated;
