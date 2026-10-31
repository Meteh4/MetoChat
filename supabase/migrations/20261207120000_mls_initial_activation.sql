-- The initial Welcome and its recipient receipts are necessary but not sufficient evidence of
-- a native group. This authenticated cutover only makes the already-protected conversation's
-- opaque MLS application relay available after EVERY frozen recipient installation has joined.
-- Each recipient must acknowledge only after committing/reopening its owner-bound native group.
-- SQL cannot inspect an MLS wire or attest a malicious client; native verification remains required.
-- This does not rotate membership: later adds/removals need a separate, ordered Commit transport.
create function public.activate_mls_initial_conversation(
    p_sender_device_id text, p_conversation_id uuid, p_bootstrap_id uuid
)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    birth public.conversations%rowtype;
    welcome public.mls_initial_welcomes%rowtype;
    current_session public.mls_conversation_sessions%rowtype;
    expected integer;
begin
    -- Publication and activation acquire device-session locks before the conversation lock.
    -- A revoked or different installation cannot activate another device's prepared Welcome.
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;
    select c.* into birth from public.conversations c
    where c.id = p_conversation_id for update;
    if not found or not birth.mls_from_creation or not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me
    ) then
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
    -- A received receipt is not server proof of decryption. It is nonetheless required for
    -- EVERY target device: never silently omit another signed-in installation from the group.
    -- The receipt RPC locks its recipient BEFORE checking the live roster (which takes a
    -- conversation share lock). We already hold that conversation FOR UPDATE. NOWAIT makes a
    -- concurrent receipt a retry rather than deadlocking in the opposite lock order.
    begin
        perform 1 from public.mls_initial_welcome_recipients r
        where r.conversation_id = p_conversation_id
        order by r.user_id, r.device_id for share nowait;
    exception when lock_not_available then
        raise exception 'mls_welcome_incomplete' using errcode = 'ML027';
    end;
    select count(*)::integer into expected from public.mls_initial_welcome_recipients r
    where r.conversation_id = p_conversation_id;
    if expected is distinct from jsonb_array_length(welcome.recipients) or exists (
        select 1 from public.mls_initial_welcome_recipients r
        where r.conversation_id = p_conversation_id and r.acknowledged_at is null
    ) then
        raise exception 'mls_welcome_incomplete' using errcode = 'ML027';
    end if;
    -- Registration/revocation bumps these revisions. Share-lock them across the snapshot and
    -- session write, just as the application sender and Welcome publisher do.
    perform 1 from public.mls_directory_revisions r
    join public.conversation_participants cp on cp.user_id = r.user_id
    where cp.conversation_id = p_conversation_id for share of r;
    if birth.group_sender_key_version is distinct from welcome.membership_revision or
        public.current_mls_wire_roster(p_conversation_id) is distinct from welcome.roster
    then
        raise exception 'mls_roster_changed' using errcode = 'ML017';
    end if;
    select s.* into current_session from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for update;
    if found then
        if current_session.group_id is distinct from welcome.group_id or
            current_session.epoch <> 1 or
            current_session.membership_revision is distinct from welcome.membership_revision or
            current_session.roster is distinct from welcome.roster
        then
            raise exception 'mls_bootstrap_unavailable' using errcode = 'ML024';
        end if;
        if not current_session.enabled then
            update public.mls_conversation_sessions s set enabled = true
            where s.conversation_id = p_conversation_id;
        end if;
    else
        insert into public.mls_conversation_sessions(
            conversation_id, group_id, epoch, membership_revision, roster, enabled
        ) values (
            p_conversation_id, welcome.group_id, 1, welcome.membership_revision,
            welcome.roster, true
        );
    end if;
    return true;
end;
$$;
revoke execute on function public.activate_mls_initial_conversation(text, uuid, uuid)
    from public, anon, authenticated;
grant execute on function public.activate_mls_initial_conversation(text, uuid, uuid)
    to authenticated;

comment on function public.activate_mls_initial_conversation(text, uuid, uuid) is
    'Enable the opaque MLS application relay only after all initial Welcome recipients acknowledge the exact immutable roster. Native proof and later Commits remain client responsibilities.';
notify pgrst, 'reload schema';
