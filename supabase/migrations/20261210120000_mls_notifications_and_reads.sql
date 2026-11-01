-- MLS application messages are not rows in public.messages. The existing read RPC and push
-- badge only understood that legacy table, so a native-authenticated MLS read never cleared
-- its unread state and a generic MLS push would wrongly set the app badge to zero. Keep a
-- separate, monotonically increasing delivery-order cursor: timestamps are not commit order.
-- No part of an MLS wire, group title or attachment metadata is used to make a notification.

alter table public.conversation_participants
    add column mls_read_delivery_order bigint not null default 0
        check (mls_read_delivery_order >= 0),
    add column mls_clear_delivery_order bigint not null default 0
        check (mls_clear_delivery_order >= 0);

-- Even a privileged update may not move a participant's MLS read or clear cursor backwards.
-- The join cursor has a separate immutable guard from the forward-inbox migration.
create function public.prevent_mls_read_order_rollback()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if new.mls_read_delivery_order < old.mls_read_delivery_order or
       new.mls_clear_delivery_order < old.mls_clear_delivery_order then
        raise exception 'mls_read_order_rollback' using errcode = 'ML029';
    end if;
    return new;
end;
$$;
create trigger conversation_participants_mls_read_order_monotonic
    before update of mls_read_delivery_order, mls_clear_delivery_order
    on public.conversation_participants
    for each row execute function public.prevent_mls_read_order_rollback();
revoke execute on function public.prevent_mls_read_order_rollback()
    from public, anon, authenticated;

-- The existing client queues read receipts by message UUID. Only a CURRENT participant may
-- advance the MLS cursor, and only to a wire after their latest join. Old message IDs retain
-- the legacy behavior; never synthesize a plaintext message to represent an MLS read.
create or replace function public.mark_conversation_read(p_conversation_id uuid, p_last_message_id uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    read_up_to timestamptz;
    mls_order bigint;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    perform public.require_auth_session();

    select m.delivery_order into mls_order from public.mls_application_messages m
    join public.mls_conversation_sessions s on s.conversation_id = m.conversation_id
        and s.enabled
    where m.id = p_last_message_id and m.conversation_id = p_conversation_id;
    if mls_order is not null then
        update public.conversation_participants cp
        set mls_read_delivery_order = mls_order
        where cp.conversation_id = p_conversation_id and cp.user_id = me
          and mls_order > cp.mls_join_delivery_order
          and mls_order > cp.mls_read_delivery_order;
        -- Do not set last_read_at using the MLS row's transaction-start timestamp: it may
        -- predate an earlier committed wire. The MLS cursor is the authoritative read fact.
        return;
    end if;

    select m.created_at into read_up_to from public.messages m
    where m.id = p_last_message_id and m.conversation_id = p_conversation_id;
    if read_up_to is null then return; end if;
    update public.conversation_participants cp
    set last_read_at = read_up_to
    where cp.conversation_id = p_conversation_id and cp.user_id = me
      and (cp.last_read_at is null or cp.last_read_at < read_up_to);
end;
$$;
revoke execute on function public.mark_conversation_read(uuid, uuid) from public, anon;
grant execute on function public.mark_conversation_read(uuid, uuid) to authenticated;

-- The legacy last_read_at triggers do not run for an MLS cursor. Notify the reader's other
-- devices to dismiss only up to the committed delivery order, and refresh every participant's
-- read/unread view when the READ cursor advances. Clearing a chat must dismiss its alerts on the
-- reader's own devices too, but must not announce a read receipt to its peers.
create function public.handle_mls_read_or_clear()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if new.mls_read_delivery_order > old.mls_read_delivery_order then
        perform public.signal_conversation_participants(new.conversation_id);
    end if;
    if exists (
        select 1 from public.device_tokens d where d.user_id = new.user_id
          and d.platform in ('android', 'ios')
    ) then
        perform public.dispatch_notification_push(jsonb_build_object(
            'type', 'conversation_read', 'protocol', 'mls',
            'conversation_id', new.conversation_id, 'user_id', new.user_id,
            'read_delivery_order', greatest(new.mls_read_delivery_order, new.mls_clear_delivery_order)
        ));
    end if;
    return null;
end;
$$;
create trigger conversation_participants_after_mls_read_or_clear
    after update of mls_read_delivery_order, mls_clear_delivery_order
    on public.conversation_participants
    for each row
    when (new.mls_read_delivery_order > old.mls_read_delivery_order or
          new.mls_clear_delivery_order > old.mls_clear_delivery_order)
    execute function public.handle_mls_read_or_clear();
revoke execute on function public.handle_mls_read_or_clear() from public, anon, authenticated;

-- Deleting a chat is not a read receipt. Bound its hidden history by the LAST COMMITTED MLS
-- order under the conversation lock, without hiding a later wire whose created_at is earlier
-- due to an older transaction's now(). Preserve the legacy deletion and broadcast behavior.
create or replace function public.delete_conversation(p_conversation_id uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    last_mls_order bigint;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    perform public.require_auth_session();
    perform 1 from public.conversations c where c.id = p_conversation_id for update;
    select coalesce(max(m.delivery_order), 0) into last_mls_order
    from public.mls_application_messages m where m.conversation_id = p_conversation_id;
    update public.conversation_participants cp
    set cleared_at = now(), hidden_at = now(), archived_at = null,
        mls_clear_delivery_order = greatest(cp.mls_clear_delivery_order, last_mls_order)
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if not found then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
    delete from public.message_hidden h using public.messages m
    where h.user_id = me and m.id = h.message_id and m.conversation_id = p_conversation_id;
    perform public.broadcast_signal(
        'inbox:' || me, 'conversations_changed',
        jsonb_build_object('conversation_id', p_conversation_id)
    );
end;
$$;
revoke execute on function public.delete_conversation(uuid) from public, anon;
grant execute on function public.delete_conversation(uuid) to authenticated;

-- The legacy direct/group list RPCs count only public.messages. Return the *additional* MLS
-- unread count in one bounded batch for either list, search or detail. They run as SECURITY
-- INVOKER and cannot SELECT protected MLS wires; this definer checks the current session and
-- membership instead, and returns only counts, never a wire/roster/sender. The client adds these
-- counts to the legacy preview so an open MLS chat actually sees unread > 0 and queues a read.
create function public.get_my_mls_unread_counts(p_conversation_ids uuid[])
returns table (conversation_id uuid, unread_count integer)
language plpgsql stable security definer set search_path = '' as $$
begin
    perform public.require_auth_session();
    if coalesce(array_length(p_conversation_ids, 1), 0) > 100 then
        raise exception 'too_many_conversations' using errcode = '22023';
    end if;
    return query
    select cp.conversation_id, unread.total
    from public.conversation_participants cp
    cross join lateral (
        select count(*)::integer as total from (
            select 1 from public.mls_application_messages m
            where m.conversation_id = cp.conversation_id and m.sender_id <> cp.user_id
              and m.delivery_order > greatest(cp.mls_join_delivery_order,
                  cp.mls_clear_delivery_order, cp.mls_read_delivery_order)
            limit 100
        ) recent_wires
    ) unread
    where cp.user_id = auth.uid() and cp.conversation_id = any(p_conversation_ids)
    order by cp.conversation_id;
end;
$$;
revoke execute on function public.get_my_mls_unread_counts(uuid[]) from public, anon;
grant execute on function public.get_my_mls_unread_counts(uuid[]) to authenticated;

-- The service role's push badge covers both protocols, but does not read MLS wire bytes. A
-- joined/cleared/read boundary is expressed in commit order; a recipient's own sends do not
-- increment their badge. Count at most 100 per chat before the final cap of 99 per account.
create or replace function public.get_unread_message_count(p_user_id uuid)
returns integer language sql stable security definer set search_path = '' as $$
    select least(coalesce(sum(legacy.total + mls.total), 0), 99)::integer
    from public.conversation_participants participant
    cross join lateral (
        select count(*)::integer as total from (
            select 1 from public.messages m
            where m.conversation_id = participant.conversation_id
              and m.sender_id <> participant.user_id and m.deleted_at is null
              and (participant.last_read_at is null or m.created_at > participant.last_read_at)
              and (participant.cleared_at is null or m.created_at > participant.cleared_at)
            limit 100
        ) unread_messages
    ) legacy
    cross join lateral (
        select count(*)::integer as total from (
            select 1 from public.mls_application_messages m
            where m.conversation_id = participant.conversation_id
              and m.sender_id <> participant.user_id
              and m.delivery_order > greatest(participant.mls_join_delivery_order,
                  participant.mls_clear_delivery_order, participant.mls_read_delivery_order)
            limit 100
        ) unread_wires
    ) mls
    where participant.user_id = p_user_id;
$$;
revoke execute on function public.get_unread_message_count(uuid) from public, anon, authenticated;
grant execute on function public.get_unread_message_count(uuid) to service_role;

-- The legacy group-invite trigger runs as soon as the participant row is inserted, BEFORE
-- any MLS Welcome can be prepared. It would send a plaintext, sender-named invitation for a
-- group that cannot yet be opened. Preserve old-group invitations but never dispatch them for
-- an MLS-from-birth group or a previously protected legacy group.
create or replace function public.handle_group_membership_notification()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if exists (
        select 1 from public.conversations c where c.id = new.conversation_id
          and c.kind = 'group' and not public.is_mls_conversation_protected(c.id)
    ) then
        perform public.dispatch_notification_push(jsonb_build_object(
            'type', 'group_member_added', 'conversation_id', new.conversation_id,
            'member_id', new.user_id, 'actor_id', auth.uid()
        ));
    end if;
    return null;
end;
$$;
revoke execute on function public.handle_group_membership_notification()
    from public, anon, authenticated;

-- As with the legacy message trigger, only identifiers go to pg_net. The Edge Function
-- independently rechecks the row, current membership, mute, preferences and device age.
create function public.handle_mls_message_notification()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    perform public.dispatch_notification_push(jsonb_build_object(
        'type', 'mls_message', 'conversation_id', new.conversation_id,
        'message_id', new.id
    ));
    return null;
end;
$$;
create trigger mls_application_messages_after_insert_push
    after insert on public.mls_application_messages
    for each row execute function public.handle_mls_message_notification();
revoke execute on function public.handle_mls_message_notification()
    from public, anon, authenticated;
-- These opaque rows have no authenticated-SELECT policy for app clients. The Edge Function
-- must be able to recheck an event with its service-role key, never an authenticated user key.
grant select on public.mls_application_messages to service_role;
notify pgrst, 'reload schema';
