-- A recipient can have unacknowledged successor Welcomes in more than one chat. A later
-- membership/signing change makes one envelope stale; its exact read correctly fails ML017,
-- but the old inbox would call that read for every row and strand the other chats. Exclude
-- stale rows BEFORE limiting the page. Keep the exact device-specific read and native ACK
-- requirements unchanged; never delete a Welcome, receipt, message, account or Storage object.
create index mls_epoch_welcome_unacked_inbox_idx
    on public.mls_epoch_welcome_recipients(user_id, device_id, conversation_id, from_epoch)
    where acknowledged_at is null;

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
    item record;
begin
    if p_limit is null or p_limit not between 1 and 100 or
        (p_before_created_at is null) <> (p_before_commit_id is null)
    then raise exception 'invalid_mls_welcome_page' using errcode = 'ML026'; end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    for item in
        select ec.conversation_id, ec.commit_id from public.mls_epoch_welcome_recipients r
        join public.mls_epoch_commits ec on ec.conversation_id = r.conversation_id
            and ec.from_epoch = r.from_epoch
        join public.mls_conversation_sessions s on s.conversation_id = ec.conversation_id
            and s.enabled and s.group_id = ec.group_id and s.epoch = ec.from_epoch
            and s.membership_revision = ec.from_membership_revision
            and s.roster = ec.from_roster
        join public.conversations c on c.id = ec.conversation_id
            and c.group_sender_key_version = ec.to_membership_revision
        join public.conversation_participants cp on cp.conversation_id = ec.conversation_id
            and cp.user_id = me
        where r.user_id = me and r.device_id = p_recipient_device_id
          and r.acknowledged_at is null and ec.welcome_wire is not null
          and public.current_mls_wire_roster(ec.conversation_id) = ec.to_roster
          and (p_before_created_at is null or
               (ec.created_at, ec.commit_id) < (p_before_created_at, p_before_commit_id))
        order by ec.created_at desc, ec.commit_id desc limit p_limit
    loop
        -- Keep the exact target/device session and current roster checks in the direct RPC.
        -- Only a native-validated, durably joined group may acknowledge this envelope.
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
