-- Foreground recovery must not repeatedly replay EVERY historical initial Welcome. An ACK is
-- issued only AFTER a durable native join, so its row is no longer a pending installation task.
-- Keep the existing exact get_mls_initial_welcome RPC: an already joined installation can still
-- read its own old Welcome when the roster is current. Do not delete or rewrite any envelopes.
create index mls_initial_welcome_unacked_inbox_idx
    on public.mls_initial_welcome_recipients(user_id, device_id, conversation_id)
    where acknowledged_at is null;

-- A later signer/member change makes an unacknowledged initial Welcome irrecoverably stale:
-- get_mls_initial_welcome already refuses it. Exclude it BEFORE page limiting so one expired
-- invitation cannot strand every unrelated new chat. This is a read-only routing filter, not
-- native join proof, a KeyPackage replacement or authorization to skip a required recipient.
create or replace function public.get_mls_initial_welcome_inbox(
    p_recipient_device_id text, p_before_created_at timestamptz default null,
    p_before_conversation_id uuid default null, p_limit integer default 50
)
returns table (
    conversation_id uuid, bootstrap_id uuid, sender_id uuid, sender_device_id text,
    group_id text, epoch bigint, membership_revision integer, roster jsonb,
    recipients jsonb, welcome_wire text, wire_version smallint, package_ref text,
    created_at timestamptz, acknowledged_at timestamptz
)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    item record;
begin
    if p_limit is null or p_limit not between 1 and 100 or
        (p_before_created_at is null) <> (p_before_conversation_id is null)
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
        select w.conversation_id from public.mls_initial_welcome_recipients r
        join public.mls_initial_welcomes w on w.conversation_id = r.conversation_id
        join public.conversations c on c.id = w.conversation_id
            and c.group_sender_key_version = w.membership_revision
        join public.conversation_participants cp on cp.conversation_id = w.conversation_id
            and cp.user_id = me
        where r.user_id = me and r.device_id = p_recipient_device_id
          and r.acknowledged_at is null
          and public.current_mls_wire_roster(w.conversation_id) = w.roster
          and (p_before_created_at is null or
               (w.created_at, w.conversation_id) <
               (p_before_created_at, p_before_conversation_id))
        order by w.created_at desc, w.conversation_id desc
        limit p_limit
    loop
        -- Recheck this installation's session, participant and LIVE roster for every row.
        -- No server receipt substitutes for the recipient's native join before its ACK.
        return query select * from public.get_mls_initial_welcome(
            item.conversation_id, p_recipient_device_id
        );
    end loop;
end;
$$;
revoke execute on function public.get_mls_initial_welcome_inbox(text,timestamptz,uuid,integer)
    from public, anon, authenticated;
grant execute on function public.get_mls_initial_welcome_inbox(text,timestamptz,uuid,integer)
    to authenticated;
