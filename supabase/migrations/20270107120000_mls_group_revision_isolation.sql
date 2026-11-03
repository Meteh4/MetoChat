-- Legacy sender-key directory changes are NOT MLS membership changes. Before this migration,
-- the device_keys trigger also incremented group_sender_key_version on MLS-from-creation groups.
-- Initial Welcome inboxes/activation require that counter to match the immutable Welcome,
-- so a subsequent legacy device-key insertion could strand every target before its native ACK.
-- Never auto-ACK a recipient, invent an MLS session, expose a title, or downgrade a group.
create or replace function public.bump_group_key_epoch_on_device_key_change()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    affected_group uuid;
    old_user uuid;
    new_user uuid;
    rotate boolean := false;
begin
    if tg_op = 'INSERT' then
        new_user := new.user_id;
        rotate := true;
    elsif tg_op = 'DELETE' then
        old_user := old.user_id;
        rotate := true;
    else
        old_user := old.user_id;
        new_user := new.user_id;
        rotate := old.user_id is distinct from new.user_id or old.public_key is distinct from new.public_key;
        if not rotate and old.created_at is distinct from new.created_at then
            select exists (select 1 from public.device_keys dk
                where dk.user_id = new.user_id and dk.id <> new.id and dk.public_key <> new.public_key) into rotate;
        end if;
    end if;
    if rotate then
        -- Leave legacy groups' key rotation unchanged. MLS group members/devices are instead
        -- protected by the signed directory/roster and ordered epoch Commit protocol.
        for affected_group in
            select c.id from public.conversations c
            where c.kind = 'group' and c.mls_from_creation is not true and exists (
                select 1 from public.conversation_participants cp
                where cp.conversation_id = c.id and (cp.user_id = old_user or cp.user_id = new_user)
            ) order by c.id for update of c
        loop
            update public.conversations
            set group_sender_key_version = group_sender_key_version + 1
            where id = affected_group;
        end loop;
    end if;
    if tg_op = 'DELETE' then return old; else return new; end if;
end;
$$;
revoke execute on function public.bump_group_key_epoch_on_device_key_change()
    from public, anon, authenticated;

-- A narrowly scoped recovery for a pre-migration initial Welcome stranded by an independent
-- legacy device-key change. ONLY the author on the very installation that published the
-- immutable Welcome may request it. The author app first re-opens its own prepared native
-- group and verifies the exact published Welcome; this RPC checks the server-side invariants.
-- A real membership change, directory change, sent wire, rotated epoch, or legacy group key
-- makes this unsafe. The caller must re-bootstrap using a protocol-aware recovery instead.
create function public.repair_mls_initial_group_revision(
    p_conversation_id uuid, p_bootstrap_id uuid, p_sender_device_id text
)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    birth public.conversations%rowtype;
    welcome public.mls_initial_welcomes%rowtype;
begin
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;
    -- Same lock order as initial activation: sender installation, conversation, Welcome.
    select c.* into birth from public.conversations c
    where c.id = p_conversation_id for update;
    if not found or birth.kind is distinct from 'group' or
        birth.mls_from_creation is distinct from true or birth.created_by is distinct from me or
        birth.title is not null or birth.group_photo_path is not null or
        not exists (select 1 from public.conversation_participants cp
            where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    select w.* into welcome from public.mls_initial_welcomes w
    where w.conversation_id = p_conversation_id for update;
    if not found or welcome.bootstrap_id is distinct from p_bootstrap_id or
        welcome.sender_id is distinct from me or
        welcome.sender_device_id is distinct from p_sender_device_id or
        welcome.epoch <> 1 or welcome.wire_version <> 1
    then
        raise exception 'mls_welcome_not_found' using errcode = 'ML025';
    end if;
    -- Share-lock directory revisions like activation so a concurrent registration cannot
    -- change the snapshot between checking the roster and repairing the counter.
    perform 1 from public.mls_directory_revisions r
    join public.conversation_participants cp on cp.user_id = r.user_id
    where cp.conversation_id = p_conversation_id for share of r;
    if birth.group_sender_key_version < welcome.membership_revision or
        public.current_mls_wire_roster(p_conversation_id) is distinct from welcome.roster or
        -- An unchanged device roster alone does not prove unchanged group membership:
        -- reject newly joined/re-added users even if their device set looks identical.
        exists (select 1 from public.conversation_participants cp
            where cp.conversation_id = p_conversation_id and
                (cp.joined_at > welcome.created_at or not exists (
                    select 1 from jsonb_array_elements(welcome.roster) member
                    where member ->> 'user_id' = cp.user_id::text
                ))) or
        exists (select 1 from jsonb_array_elements(welcome.roster) member
            where not exists (select 1 from public.conversation_participants cp
                where cp.conversation_id = p_conversation_id and
                    cp.user_id::text = member ->> 'user_id')) or
        exists (select 1 from public.mls_conversation_sessions s
            where s.conversation_id = p_conversation_id) or
        exists (select 1 from public.mls_epoch_commits e
            where e.conversation_id = p_conversation_id) or
        exists (select 1 from public.mls_application_messages m
            where m.conversation_id = p_conversation_id) or
        exists (select 1 from public.group_key_deliveries k
            where k.group_id = p_conversation_id) or
        exists (select 1 from public.messages m
            where m.conversation_id = p_conversation_id)
    then
        raise exception 'mls_roster_changed' using errcode = 'ML017';
    end if;
    if birth.group_sender_key_version > welcome.membership_revision then
        update public.conversations c
        set group_sender_key_version = welcome.membership_revision
        where c.id = p_conversation_id;
    end if;
    -- Not an ACK. The target installation must fetch, authenticate, persist and acknowledge
    -- the ORIGINAL Welcome before the creator can activate the original MLS group.
    return true;
end;
$$;
revoke execute on function public.repair_mls_initial_group_revision(uuid, uuid, text)
    from public, anon, authenticated;
grant execute on function public.repair_mls_initial_group_revision(uuid, uuid, text)
    to authenticated;
notify pgrst, 'reload schema';
