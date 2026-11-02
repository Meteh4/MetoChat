-- An MLS reaction, own edit, visible retraction or poll ballot is a protected application
-- wire, but it is not a new chat message. The ciphertext/target/type stays opaque: the only
-- public QoS metadata is the reserved UUIDv8 `8e2e` tag in the client ID. New native
-- senders choose that tag for actions and version 4 for ordinary visible messages. Other
-- historical UUIDv8 values keep their old behavior. The exact ID is authenticated in
-- the MLS inner context and retries are immutable. Historical version-4 actions keep their
-- previous notification behavior; never reinterpret or rewrite an already committed outbox.
-- The server cannot prove a sender chose the correct hint, so receiving devices MUST reject a
-- tagged client ID whose authenticated content is not an action.

-- Still deliver every wire to the native ratchet, and signal active chat/inbox observers so an
-- existing poll or reaction can refresh. Do not move the chat's last-message timestamp for a
-- non-bubble action (which would incorrectly reorder the chat list).
create or replace function public.signal_mls_application_message()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if substring(new.client_id::text from 15 for 4) <> '8e2e' then
        update public.conversations c set last_message_at = new.created_at
        where c.id = new.conversation_id and
          (c.last_message_at is null or c.last_message_at < new.created_at);
    end if;
    perform public.broadcast_signal(
        'conversation:' || new.conversation_id, 'messages_changed',
        jsonb_build_object('conversation_id', new.conversation_id)
    );
    perform public.signal_conversation_participants(new.conversation_id);
    return null;
end;
$$;

-- Do not queue a generic provider notification for an action. The Edge handler ALSO rechecks
-- the persisted client ID: a delayed/replayed pg_net event must not become a user-visible alert.
create or replace function public.handle_mls_message_notification()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if substring(new.client_id::text from 15 for 4) = '8e2e' then
        return null;
    end if;
    perform public.dispatch_notification_push(jsonb_build_object(
        'type', 'mls_message', 'conversation_id', new.conversation_id,
        'message_id', new.id
    ));
    return null;
end;
$$;

-- Only visible incoming messages contribute to a conversation's unread count. Action wires
-- still occupy delivery order and remain fetchable/readable at their exact authenticated ID.
create or replace function public.get_my_mls_unread_counts(p_conversation_ids uuid[])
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
              and substring(m.client_id::text from 15 for 4) <> '8e2e'
              and m.delivery_order > greatest(cp.mls_join_delivery_order,
                  cp.mls_clear_delivery_order, cp.mls_read_delivery_order)
            limit 100
        ) recent_wires
    ) unread
    where cp.user_id = auth.uid() and cp.conversation_id = any(p_conversation_ids)
    order by cp.conversation_id;
end;
$$;

-- The service-role badge uses the SAME silent-action rule as the signed-in list RPC. Keep the
-- existing legacy counts and per-conversation cap; do not inspect MLS wire, roster or content.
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
              and substring(m.client_id::text from 15 for 4) <> '8e2e'
              and m.delivery_order > greatest(participant.mls_join_delivery_order,
                  participant.mls_clear_delivery_order, participant.mls_read_delivery_order)
            limit 100
        ) unread_wires
    ) mls
    where participant.user_id = p_user_id;
$$;

-- CREATE OR REPLACE retains the existing trigger, function ACLs and SECURITY DEFINER roles.
notify pgrst, 'reload schema';
