-- Atomically add several selected accounts to one MLS group in ONE native/relay Commit.
-- The old single-target RPC and its intent remain valid. This extends that SAME reservation
-- table so all existing pending-state, send-lock and exact-Commit guards also cover the batch.
-- No plaintext membership message or independent identity approval is created here.
alter table public.mls_group_addition_intents
    drop constraint mls_group_addition_intents_check;
alter table public.mls_group_addition_intents
    add column target_ids uuid[];
alter table public.mls_group_addition_intents
    add constraint mls_group_addition_revision_guard check (
        (target_ids is null and to_revision = from_revision + 1) or
        (target_ids is not null and cardinality(target_ids) between 2 and 99 and
            target_id = target_ids[1] and
            to_revision::bigint = from_revision::bigint + cardinality(target_ids))
    );

-- Reuse the existing, authorized single-account planner for EACH selected user while its
-- shared conversation snapshot is locked. It verifies friendship, admin/device session,
-- current signed-roster shape and *every* live installation for that user, taking directory
-- revision share locks. Aggregate only the new devices, then check the whole batch bound.
create function public.plan_mls_group_additions(
    p_sender_device_id text, p_conversation_id uuid, p_target_ids uuid[]
) returns table (group_id text, from_epoch bigint, from_membership_revision integer,
    to_membership_revision integer, from_roster jsonb, to_roster jsonb)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    target_id uuid;
    one_plan record;
    first_plan record;
    devices jsonb;
    new_devices jsonb := '[]'::jsonb;
    proposed jsonb;
    count_targets integer := cardinality(p_target_ids);
    first_seen boolean := false;
begin
    perform public.require_auth_session();
    if p_target_ids is null or count_targets not between 2 and 99 or
        p_target_ids is distinct from (
            select pg_catalog.array_agg(selected.id order by selected.id)
            from pg_catalog.unnest(p_target_ids) selected(id)
        ) or exists (select 1 from pg_catalog.unnest(p_target_ids) selected(id)
            where selected.id is null or selected.id = me) or
        (select pg_catalog.count(distinct selected.id)
         from pg_catalog.unnest(p_target_ids) selected(id)) <> count_targets
    then raise exception 'invalid_mls_group_targets' using errcode = 'ML017'; end if;

    foreach target_id in array p_target_ids loop
        select * into one_plan from public.plan_mls_group_addition(
            p_sender_device_id, p_conversation_id, target_id);
        if not found then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
        if not first_seen then
            first_plan := one_plan;
            first_seen := true;
        elsif one_plan.group_id is distinct from first_plan.group_id or
            one_plan.from_epoch is distinct from first_plan.from_epoch or
            one_plan.from_membership_revision is distinct from
                first_plan.from_membership_revision or
            one_plan.from_roster is distinct from first_plan.from_roster
        then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
        select coalesce(pg_catalog.jsonb_agg(value order by value ->> 'device_id'), '[]'::jsonb)
        into devices from pg_catalog.jsonb_array_elements(one_plan.to_roster) value
        where value ->> 'user_id' = target_id::text;
        if pg_catalog.jsonb_array_length(devices) < 1 then
            raise exception 'mls_directory_changed' using errcode = 'ML007'; end if;
        new_devices := new_devices || devices;
    end loop;
    if first_plan.from_membership_revision > 2147483647 - count_targets or
        pg_catalog.jsonb_array_length(first_plan.from_roster) +
            pg_catalog.jsonb_array_length(new_devices) > 256 or
        (select pg_catalog.count(*) from public.conversation_participants cp
         where cp.conversation_id = p_conversation_id) + count_targets > 100
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    -- A known-empty package supply must not freeze the whole group after participant INSERT.
    -- The apply RPC rechecks this planner under its conversation lock. Other conversations may
    -- still consume a package later: this is a preflight, NOT a claim or concurrency guarantee.
    if exists (
        select 1 from pg_catalog.jsonb_array_elements(new_devices) member
        where not exists (
            select 1 from public.mls_key_packages kp
            where kp.user_id = (member ->> 'user_id')::uuid
              and kp.device_id = member ->> 'device_id'
              and kp.claimed_at is null
              and kp.expires_at > pg_catalog.now() + interval '1 minute'
        )
    ) then raise exception 'mls_key_package_unavailable' using errcode = 'ML005'; end if;
    select pg_catalog.jsonb_agg(value order by value ->> 'user_id', value ->> 'device_id')
    into proposed from pg_catalog.jsonb_array_elements(first_plan.from_roster || new_devices) value;
    return query select first_plan.group_id::text, first_plan.from_epoch::bigint,
        first_plan.from_membership_revision::integer,
        (first_plan.from_membership_revision + count_targets)::integer,
        first_plan.from_roster::jsonb, proposed;
end;
$$;
revoke execute on function public.plan_mls_group_additions(text,uuid,uuid[])
    from public, anon, authenticated;
grant execute on function public.plan_mls_group_additions(text,uuid,uuid[])
    to authenticated;

-- The native author has already reserved the COMPLETE successor roster/Commit ID before this
-- call. The conversation write lock serializes all participant mutations; an error in ANY
-- insertion rolls back the whole batch, its revision changes and the saved intent. A lost
-- reply retries the exact same author, installation, IDs, epoch and roster, without inserting
-- another participant or reserving another KeyPackage.
create function public.add_mls_group_members(
    p_sender_device_id text, p_conversation_id uuid, p_commit_id uuid,
    p_from_epoch bigint, p_from_revision integer, p_target_ids uuid[], p_to_roster jsonb
) returns boolean
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    role_name text;
    saved public.mls_group_addition_intents%rowtype;
    proposed record;
    current_revision integer;
    target_id uuid;
begin
    if p_commit_id is null or p_from_epoch is null or p_from_epoch < 1 or
        p_from_revision is null or p_from_revision < 1 or
        pg_catalog.jsonb_typeof(p_to_roster) is distinct from 'array' or
        p_target_ids is null or cardinality(p_target_ids) not between 2 and 99 or
        p_target_ids is distinct from (
            select pg_catalog.array_agg(selected.id order by selected.id)
            from pg_catalog.unnest(p_target_ids) selected(id)
        ) or exists (select 1 from pg_catalog.unnest(p_target_ids) selected(id)
            where selected.id is null or selected.id = me) or
        (select pg_catalog.count(distinct selected.id)
         from pg_catalog.unnest(p_target_ids) selected(id)) <> cardinality(p_target_ids)
    then raise exception 'invalid_mls_group_targets' using errcode = 'ML017'; end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group' and c.mls_from_creation for update;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select cp.role into role_name from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if role_name is distinct from 'admin' then
        raise exception 'group_permission_denied' using errcode = 'MC013'; end if;
    select i.* into saved from public.mls_group_addition_intents i
    where i.conversation_id = p_conversation_id and i.from_epoch = p_from_epoch;
    if found then
        if saved.commit_id is distinct from p_commit_id or
            saved.author_id is distinct from me or
            saved.author_device_id is distinct from p_sender_device_id or
            saved.target_ids is distinct from p_target_ids or
            saved.from_revision is distinct from p_from_revision or
            saved.to_revision is distinct from p_from_revision + cardinality(p_target_ids) or
            saved.to_roster is distinct from p_to_roster
        then raise exception 'mls_commit_retry_conflict' using errcode = 'ML032'; end if;
        return true;
    end if;
    select * into proposed from public.plan_mls_group_additions(
        p_sender_device_id, p_conversation_id, p_target_ids);
    if not found or proposed.from_epoch is distinct from p_from_epoch or
        proposed.from_membership_revision is distinct from p_from_revision or
        proposed.to_membership_revision is distinct from
            p_from_revision + cardinality(p_target_ids) or
        proposed.to_roster is distinct from p_to_roster or
        current_revision is distinct from p_from_revision
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    insert into public.mls_group_addition_intents(conversation_id, from_epoch, commit_id,
        author_id, author_device_id, target_id, target_ids, from_revision, to_revision,
        from_roster, to_roster)
    values (p_conversation_id, p_from_epoch, p_commit_id, me, p_sender_device_id,
        p_target_ids[1], p_target_ids, p_from_revision, proposed.to_membership_revision,
        proposed.from_roster, p_to_roster);
    foreach target_id in array p_target_ids loop
        perform pg_catalog.set_config('metochat.mls_group_addition',
            p_conversation_id::text || ':' || target_id::text, true);
        insert into public.conversation_participants(conversation_id,user_id,role)
        values (p_conversation_id,target_id,'member');
    end loop;
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id;
    if current_revision is distinct from proposed.to_membership_revision or
        public.current_mls_wire_roster(p_conversation_id) is distinct from p_to_roster
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    return true;
end;
$$;
revoke execute on function public.add_mls_group_members(text,uuid,uuid,bigint,integer,uuid[],jsonb)
    from public, anon, authenticated;
grant execute on function public.add_mls_group_members(text,uuid,uuid,bigint,integer,uuid[],jsonb)
    to authenticated;

-- The old single-target claim guard compared only target_id. For a batch, permit ONLY its
-- frozen target accounts/devices and the original author/Commit. The underlying claim RPC
-- still validates the exact signing key, revision and one-time package for every installation.
create or replace function public.require_mls_group_addition_claim()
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
        not (new.user_id = any(coalesce(saved.target_ids, array[saved.target_id]))) or
        not saved.to_roster @> pg_catalog.jsonb_build_array(
            pg_catalog.jsonb_build_object('user_id', new.user_id, 'device_id', new.device_id)))
    then raise exception 'mls_commit_retry_conflict' using errcode = 'ML032'; end if;
    return new;
end;
$$;
notify pgrst, 'reload schema';
