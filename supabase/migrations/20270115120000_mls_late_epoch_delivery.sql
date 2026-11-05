-- Keep an exact per-installation Commit/Welcome available after its epoch activates. This is
-- delivery infrastructure, NOT permission to activate without native ACKs. In particular,
-- activate_mls_epoch_commit still requires every recipient ACK: changing it alone would hide
-- an offline installation's encrypted Welcome or strand a retained device in an older epoch.
-- A late device must authenticate the signed native transition, durably persist its cursor,
-- and only then ACK. Never expose a Welcome through the general ordered event feed.

-- A closed chat's hint can span activated epochs only for a retained, STILL signed-in device
-- whose pinned signer is present in both the target roster and current signed-tree roster.
-- The exact older Commit wire remains available through get_mls_epoch_events_after; this hint
-- never returns a wire or authorizes a send. Expired membership is bounded by join_order.
create or replace function public.get_mls_pending_commit_inbox(
    p_recipient_device_id text, p_before_created_at timestamptz default null,
    p_before_commit_id uuid default null, p_limit integer default 50
) returns table (conversation_id uuid, commit_id uuid, created_at timestamptz,
    delivery_order bigint)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_key text;
begin
    if p_recipient_device_id is null or
        p_recipient_device_id !~ '^[A-Za-z0-9_-]{8,128}$' or
        p_limit is null or p_limit not between 1 and 100 or
        (p_before_created_at is null) <> (p_before_commit_id is null)
    then raise exception 'invalid_mls_commit_page' using errcode = 'ML026'; end if;
    select d.signature_key into own_key from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found or own_key is null then
        raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    return query
    select c.conversation_id, c.commit_id, c.created_at, c.delivery_order
    from public.mls_epoch_commit_recipients r
    join public.mls_epoch_commits c on c.conversation_id = r.conversation_id
        and c.from_epoch = r.from_epoch
    join public.conversation_participants cp on cp.conversation_id = c.conversation_id
        and cp.user_id = me
    join public.mls_conversation_sessions s on s.conversation_id = c.conversation_id
        and s.enabled and s.group_id = c.group_id
    where r.user_id = me and r.device_id = p_recipient_device_id
      and r.acknowledged_at is null and c.delivery_order > cp.mls_join_delivery_order
      and c.to_roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
          'user_id', me, 'device_id', p_recipient_device_id, 'signature_key', own_key))
      and s.roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
          'user_id', me, 'device_id', p_recipient_device_id, 'signature_key', own_key))
      and (
          (c.activated_at is null and s.epoch = c.from_epoch
            and s.membership_revision = c.from_membership_revision and s.roster = c.from_roster)
          or (c.activated_at is not null and s.epoch >= c.to_epoch
            and s.membership_revision >= c.to_membership_revision)
      )
      and (p_before_created_at is null or
          (c.created_at, c.commit_id) < (p_before_created_at, p_before_commit_id))
    order by c.created_at desc, c.commit_id desc limit p_limit;
end;
$$;
revoke execute on function public.get_mls_pending_commit_inbox(text,timestamptz,uuid,integer)
    from public, anon, authenticated;
grant execute on function public.get_mls_pending_commit_inbox(text,timestamptz,uuid,integer)
    to authenticated;

-- Old receipts are idempotent even after later authenticated epochs. Pending-epoch ACKs keep
-- the original complete live-roster check; late ACKs cannot retroactively activate anything.
-- The signed current roster and the original target both bind this *same* pinned signer.
create or replace function public.ack_mls_epoch_commit(p_conversation_id uuid, p_commit_id uuid,
    p_recipient_device_id text)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_key text;
    saved public.mls_epoch_commits%rowtype;
    state public.mls_conversation_sessions%rowtype;
    current_revision integer;
    join_order bigint;
begin
    select d.signature_key into own_key from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id for share;
    select cp.mls_join_delivery_order into join_order from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if current_revision is null or not found then
        raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select c.* into saved from public.mls_epoch_commits c
    where c.conversation_id = p_conversation_id and c.commit_id = p_commit_id;
    if not found or not exists (select 1 from public.mls_epoch_commit_recipients r
        where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch
          and r.user_id = me and r.device_id = p_recipient_device_id)
    then raise exception 'mls_commit_not_found' using errcode = 'ML034'; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for share;
    if not found or not state.enabled or state.group_id <> saved.group_id or
        saved.delivery_order <= join_order or
        not saved.to_roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
            'user_id', me, 'device_id', p_recipient_device_id, 'signature_key', own_key))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    if saved.activated_at is null then
        if current_revision is distinct from saved.to_membership_revision or
            public.current_mls_wire_roster(p_conversation_id) <> saved.to_roster or
            state.epoch <> saved.from_epoch or state.roster <> saved.from_roster or
            state.membership_revision <> saved.from_membership_revision
        then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    elsif state.epoch < saved.to_epoch or
        state.membership_revision < saved.to_membership_revision or
        not state.roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
            'user_id', me, 'device_id', p_recipient_device_id, 'signature_key', own_key))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    update public.mls_epoch_commit_recipients r
    set acknowledged_at = coalesce(r.acknowledged_at, now())
    where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch
      and r.user_id = me and r.device_id = p_recipient_device_id;
    return true;
end;
$$;
revoke execute on function public.ack_mls_epoch_commit(uuid,uuid,text)
    from public, anon, authenticated;
grant execute on function public.ack_mls_epoch_commit(uuid,uuid,text) to authenticated;

-- Return the exact recipient's encrypted Welcome only when the pending transition is still
-- current OR later same-roster rotations leave its signed membership unchanged. A changed
-- membership needs a separately proven native replay/resync before a late Welcome is safe.
-- Do not let a member who left and rejoined fetch an envelope from a previous membership.
create or replace function public.get_mls_epoch_welcome(p_conversation_id uuid, p_commit_id uuid,
    p_recipient_device_id text)
returns table (
    conversation_id uuid, commit_id uuid, sender_id uuid, sender_device_id text,
    group_id text, from_epoch bigint, to_epoch bigint, from_membership_revision integer,
    to_membership_revision integer, from_roster jsonb, to_roster jsonb,
    welcome_wire text, wire_version smallint, package_ref text, delivery_order bigint,
    created_at timestamptz, acknowledged_at timestamptz
)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_key text;
    saved public.mls_epoch_commits%rowtype;
    target public.mls_epoch_welcome_recipients%rowtype;
    state public.mls_conversation_sessions%rowtype;
    join_order bigint;
begin
    select d.signature_key into own_key from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    perform 1 from public.conversations c where c.id = p_conversation_id for share;
    select cp.mls_join_delivery_order into join_order from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select c.* into saved from public.mls_epoch_commits c
    where c.conversation_id = p_conversation_id and c.commit_id = p_commit_id;
    if not found then return; end if;
    select r.* into target from public.mls_epoch_welcome_recipients r
    where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch
      and r.user_id = me and r.device_id = p_recipient_device_id;
    if not found then return; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for share;
    if not found or not state.enabled or state.group_id <> saved.group_id or
        saved.delivery_order <= join_order or saved.welcome_wire is null or
        not saved.to_roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
            'user_id', me, 'device_id', p_recipient_device_id, 'signature_key', own_key))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    if saved.activated_at is null then
        if state.epoch <> saved.from_epoch or state.roster <> saved.from_roster or
            state.membership_revision <> saved.from_membership_revision or
            public.current_mls_wire_roster(p_conversation_id) <> saved.to_roster
        then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    elsif state.epoch < saved.to_epoch or
        state.membership_revision <> saved.to_membership_revision or
        state.roster <> saved.to_roster or
        public.current_mls_wire_roster(p_conversation_id) <> state.roster
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    return query select saved.conversation_id, saved.commit_id, saved.sender_id,
        saved.sender_device_id, saved.group_id, saved.from_epoch, saved.to_epoch,
        saved.from_membership_revision, saved.to_membership_revision, saved.from_roster,
        saved.to_roster, saved.welcome_wire, saved.wire_version, target.package_ref,
        saved.delivery_order, saved.created_at, target.acknowledged_at;
end;
$$;
revoke execute on function public.get_mls_epoch_welcome(uuid,uuid,text)
    from public, anon, authenticated;
grant execute on function public.get_mls_epoch_welcome(uuid,uuid,text) to authenticated;

-- Filter stale/cancelled Welcomes before limiting the keyset page. A stale conversation must
-- not hide a valid independent chat; direct RPC rechecks every target and live roster again.
create or replace function public.get_mls_epoch_welcome_inbox(
    p_recipient_device_id text, p_before_created_at timestamptz default null,
    p_before_commit_id uuid default null, p_limit integer default 50
)
returns table (
    conversation_id uuid, commit_id uuid, sender_id uuid, sender_device_id text,
    group_id text, from_epoch bigint, to_epoch bigint, from_membership_revision integer,
    to_membership_revision integer, from_roster jsonb, to_roster jsonb,
    welcome_wire text, wire_version smallint, package_ref text, delivery_order bigint,
    created_at timestamptz, acknowledged_at timestamptz
)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_key text;
    item record;
begin
    if p_limit is null or p_limit not between 1 and 100 or
        (p_before_created_at is null) <> (p_before_commit_id is null)
    then raise exception 'invalid_mls_welcome_page' using errcode = 'ML026'; end if;
    select d.signature_key into own_key from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    for item in
        select ec.conversation_id, ec.commit_id from public.mls_epoch_welcome_recipients r
        join public.mls_epoch_commits ec on ec.conversation_id = r.conversation_id
            and ec.from_epoch = r.from_epoch
        join public.mls_conversation_sessions s on s.conversation_id = ec.conversation_id
            and s.enabled and s.group_id = ec.group_id
        join public.conversations c on c.id = ec.conversation_id
        join public.conversation_participants cp on cp.conversation_id = ec.conversation_id
            and cp.user_id = me
        where r.user_id = me and r.device_id = p_recipient_device_id
          and r.acknowledged_at is null and ec.welcome_wire is not null
          and ec.delivery_order > cp.mls_join_delivery_order
          and ec.to_roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
              'user_id', me, 'device_id', p_recipient_device_id, 'signature_key', own_key))
          and (
              (ec.activated_at is null and s.epoch = ec.from_epoch
                and s.membership_revision = ec.from_membership_revision
                and s.roster = ec.from_roster
                and c.group_sender_key_version = ec.to_membership_revision
                and public.current_mls_wire_roster(ec.conversation_id) = ec.to_roster)
              or (ec.activated_at is not null and s.epoch >= ec.to_epoch
                and s.membership_revision = ec.to_membership_revision
                and s.roster = ec.to_roster
                and public.current_mls_wire_roster(ec.conversation_id) = s.roster)
          )
          and (p_before_created_at is null or
               (ec.created_at, ec.commit_id) < (p_before_created_at, p_before_commit_id))
        order by ec.created_at desc, ec.commit_id desc limit p_limit
    loop
        return query select * from public.get_mls_epoch_welcome(
            item.conversation_id, item.commit_id, p_recipient_device_id
        );
    end loop;
end;
$$;
revoke execute on function public.get_mls_epoch_welcome_inbox(text,timestamptz,uuid,integer)
    from public, anon, authenticated;
grant execute on function public.get_mls_epoch_welcome_inbox(text,timestamptz,uuid,integer)
    to authenticated;

-- The newly joined installation can ACK its exact durable Welcome after activation and
-- same-roster rotations, but never after a later membership change, revocation or exit.
create or replace function public.ack_mls_epoch_welcome(p_conversation_id uuid, p_commit_id uuid,
    p_recipient_device_id text)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_key text;
    saved public.mls_epoch_commits%rowtype;
    state public.mls_conversation_sessions%rowtype;
    current_revision integer;
    join_order bigint;
begin
    select d.signature_key into own_key from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id for share;
    select cp.mls_join_delivery_order into join_order from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if current_revision is null or not found then
        raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select c.* into saved from public.mls_epoch_commits c
    where c.conversation_id = p_conversation_id and c.commit_id = p_commit_id;
    if not found or not exists (select 1 from public.mls_epoch_welcome_recipients r
        where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch
          and r.user_id = me and r.device_id = p_recipient_device_id)
    then raise exception 'mls_welcome_not_found' using errcode = 'ML025'; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for share;
    if not found or not state.enabled or state.group_id <> saved.group_id or
        saved.delivery_order <= join_order or saved.welcome_wire is null or
        not saved.to_roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
            'user_id', me, 'device_id', p_recipient_device_id, 'signature_key', own_key))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    if saved.activated_at is null then
        if current_revision is distinct from saved.to_membership_revision or
            public.current_mls_wire_roster(p_conversation_id) <> saved.to_roster or
            state.epoch <> saved.from_epoch or state.roster <> saved.from_roster or
            state.membership_revision <> saved.from_membership_revision
        then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    elsif state.epoch < saved.to_epoch or
        state.membership_revision <> saved.to_membership_revision or
        state.roster <> saved.to_roster or
        public.current_mls_wire_roster(p_conversation_id) <> state.roster
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    update public.mls_epoch_welcome_recipients r
    set acknowledged_at = coalesce(r.acknowledged_at, now())
    where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch
      and r.user_id = me and r.device_id = p_recipient_device_id;
    return true;
end;
$$;
revoke execute on function public.ack_mls_epoch_welcome(uuid,uuid,text)
    from public, anon, authenticated;
grant execute on function public.ack_mls_epoch_welcome(uuid,uuid,text) to authenticated;
