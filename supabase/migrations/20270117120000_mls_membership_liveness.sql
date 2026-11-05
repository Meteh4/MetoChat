-- The sender must durably merge and ACK its signed MLS Commit; all exact new Welcome
-- targets must durably join and ACK. The ordered feed and 20270115 device-bound inbox retain
-- every unchanged member's signed Commit after activation, so an offline retained member's
-- missing receipt does NOT freeze a direct replacement or group membership change. No receipt
-- is synthesized. Removed/revoked devices never receive successor wires.
--
-- A target with its own stored, acknowledged Welcome can finish the pending transition if
-- the author has gone offline after its own ACK. Its native receipt stays unacknowledged
-- locally until the server confirms activation, so a crash/network failure retries the SAME
-- Commit rather than inventing another one. SQL does not attest MLS cryptographic validity.
-- This requires an existing signer to publish a device-change Commit at least once; it is
-- NOT independent External Commit rejoin for an erased device with no available signer.

create or replace function public.activate_mls_epoch_commit(p_sender_device_id text,
    p_conversation_id uuid, p_commit_id uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    saved public.mls_epoch_commits%rowtype;
    state public.mls_conversation_sessions%rowtype;
    current_revision integer;
    own_key text;
    retained_count integer;
    target_count integer;
    expected_count integer;
begin
    select d.signature_key into own_key from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id for update;
    if not found or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select c.* into saved from public.mls_epoch_commits c
    where c.conversation_id = p_conversation_id and c.commit_id = p_commit_id for update;
    -- A joined target can finish its own *exact* pending Commit after the author ACKs,
    -- without requiring the author to be online again. No unrelated retained member may do so.
    if not found or not (
        (saved.sender_id = me and saved.sender_device_id = p_sender_device_id) or
        (saved.welcome_wire is not null and
         saved.to_roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
             'user_id', me, 'device_id', p_sender_device_id, 'signature_key', own_key)) and
         not saved.from_roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
             'user_id', me, 'device_id', p_sender_device_id)) and
         exists (select 1 from public.mls_epoch_welcome_recipients r
             where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch
               and r.user_id = me and r.device_id = p_sender_device_id and
                   r.acknowledged_at is not null and
                   saved.welcome_recipients @> pg_catalog.jsonb_build_array(
                       pg_catalog.jsonb_build_object('user_id', me,
                           'device_id', p_sender_device_id, 'package_ref', r.package_ref))))
    ) then
        raise exception 'mls_commit_not_found' using errcode = 'ML034'; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for update;
    if not found or not state.enabled or state.group_id <> saved.group_id then
        raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    if saved.activated_at is not null then
        -- An uncertain activation response can be retried after same-roster rotations;
        -- a later membership change, directory change or group fork never reauthorizes it.
        if state.epoch >= saved.to_epoch and state.roster = saved.to_roster and
            state.membership_revision = saved.to_membership_revision and
            current_revision = state.membership_revision and
            public.current_mls_wire_roster(p_conversation_id) = state.roster
        then return true; end if;
        raise exception 'mls_epoch_changed' using errcode = 'ML015';
    end if;
    if state.epoch <> saved.from_epoch or state.roster <> saved.from_roster or
        state.membership_revision <> saved.from_membership_revision or
        current_revision is distinct from saved.to_membership_revision
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    perform 1 from public.mls_directory_revisions r
    join public.conversation_participants cp on cp.user_id = r.user_id
    where cp.conversation_id = p_conversation_id for share of r;
    if public.current_mls_wire_roster(p_conversation_id) <> saved.to_roster then
        raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    select count(*)::integer into expected_count from jsonb_array_elements(saved.from_roster) old_member
        where exists (select 1 from jsonb_array_elements(saved.to_roster) new_member
            where new_member ->> 'user_id' = old_member ->> 'user_id' and
                new_member ->> 'device_id' = old_member ->> 'device_id' and
                new_member ->> 'signature_key' = old_member ->> 'signature_key');
    -- A privileged accidental deletion of a receipt row is not permission to skip a device.
    select count(*)::integer into retained_count from public.mls_epoch_commit_recipients r
    where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch;
    select count(*)::integer into target_count from public.mls_epoch_welcome_recipients r
    where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch;
    -- The author must ALWAYS have durably merged its own native Commit before activation.
    -- SQL can see only its exact routing receipt, not cryptographic state. A missing author row
    -- is not a shortcut even if the total recipient count was forged back to the expected size.
    if retained_count <> expected_count or target_count <> jsonb_array_length(saved.welcome_recipients) or
        -- Counts alone do not prove the exact original recipients survived a privileged
        -- mutation. Every retained leaf must still have its OWN durable routing row.
        exists (select 1 from jsonb_array_elements(saved.from_roster) old_member
            where exists (select 1 from jsonb_array_elements(saved.to_roster) new_member
                where new_member ->> 'user_id' = old_member ->> 'user_id' and
                    new_member ->> 'device_id' = old_member ->> 'device_id' and
                    new_member ->> 'signature_key' = old_member ->> 'signature_key')
              and not exists (select 1 from public.mls_epoch_commit_recipients r
                  where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
                      r.user_id = (old_member ->> 'user_id')::uuid and
                      r.device_id = old_member ->> 'device_id')) or
        exists (select 1 from jsonb_array_elements(saved.welcome_recipients) target
            where not exists (select 1 from public.mls_epoch_welcome_recipients r
                where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
                    r.user_id = (target ->> 'user_id')::uuid and
                    r.device_id = target ->> 'device_id' and
                    r.package_ref = target ->> 'package_ref')) or
        not exists (select 1 from public.mls_epoch_commit_recipients r
            where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
                r.user_id = saved.sender_id and r.device_id = saved.sender_device_id and
                r.acknowledged_at is not null) or
        -- All exact NEW Welcome targets must actually join and ACK. Retained offline
        -- devices are NEVER falsely ACKed: their own signed Commit and older application
        -- feed remains addressable for later native replay while they stay in the roster.
        exists (select 1 from public.mls_epoch_welcome_recipients r
            where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
                r.acknowledged_at is null)
    then raise exception 'mls_commit_incomplete' using errcode = 'ML035'; end if;
    update public.mls_epoch_commits c set activated_at = now()
    where c.conversation_id = p_conversation_id and c.from_epoch = saved.from_epoch;
    update public.mls_conversation_sessions s set epoch = saved.to_epoch,
        membership_revision = saved.to_membership_revision, roster = saved.to_roster
    where s.conversation_id = p_conversation_id;
    return true;
end;
$$;
revoke execute on function public.activate_mls_epoch_commit(text, uuid, uuid)
    from public, anon, authenticated;
grant execute on function public.activate_mls_epoch_commit(text, uuid, uuid) to authenticated;

comment on function public.activate_mls_epoch_commit(text,uuid,uuid) is
    'Activate after the author native Commit ACK and every new target native Welcome ACK, without waiting for offline retained devices. A joined target may finish the same transition using its exact acknowledged Welcome; SQL receipts do not attest MLS validity.';

-- Older clients may already have ACKed and cleared their native Welcome receipt while the
-- author/another target was offline. List ONLY that signed-in, still-targeted installation's
-- ACKed but unactivated Commit IDs; the new client re-fetches its exact Welcome and verifies
-- its own native persisted group AGAIN before it attempts activation. Metadata is never proof.
create or replace function public.get_mls_acknowledged_target_activation_inbox(
    p_recipient_device_id text, p_before_created_at timestamptz default null,
    p_before_commit_id uuid default null, p_limit integer default 50
) returns table (conversation_id uuid, commit_id uuid, created_at timestamptz)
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
    then raise exception 'invalid_mls_welcome_page' using errcode = 'ML026'; end if;
    select d.signature_key into own_key from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found or own_key is null then
        raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    return query
    select ec.conversation_id, ec.commit_id, ec.created_at
    from public.mls_epoch_welcome_recipients r
    join public.mls_epoch_commits ec on ec.conversation_id = r.conversation_id
        and ec.from_epoch = r.from_epoch
    join public.mls_conversation_sessions s on s.conversation_id = ec.conversation_id
        and s.enabled and s.group_id = ec.group_id
    join public.conversations c on c.id = ec.conversation_id
    join public.conversation_participants cp on cp.conversation_id = ec.conversation_id
        and cp.user_id = me
    where r.user_id = me and r.device_id = p_recipient_device_id and
      r.acknowledged_at is not null and ec.activated_at is null and
      ec.welcome_wire is not null and ec.delivery_order > cp.mls_join_delivery_order and
      ec.to_roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
          'user_id', me, 'device_id', p_recipient_device_id, 'signature_key', own_key)) and
      ec.welcome_recipients @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
          'user_id', me, 'device_id', p_recipient_device_id, 'package_ref', r.package_ref)) and
      s.epoch = ec.from_epoch and s.roster = ec.from_roster and
      s.membership_revision = ec.from_membership_revision and
      c.group_sender_key_version = ec.to_membership_revision and
      public.current_mls_wire_roster(ec.conversation_id) = ec.to_roster and
      (p_before_created_at is null or
          (ec.created_at, ec.commit_id) < (p_before_created_at, p_before_commit_id))
    order by ec.created_at desc, ec.commit_id desc limit p_limit;
end;
$$;
revoke execute on function public.get_mls_acknowledged_target_activation_inbox(text,timestamptz,uuid,integer)
    from public, anon, authenticated;
grant execute on function public.get_mls_acknowledged_target_activation_inbox(text,timestamptz,uuid,integer)
    to authenticated;

notify pgrst, 'reload schema';
