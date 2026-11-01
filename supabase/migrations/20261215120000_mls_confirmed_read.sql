-- An MLS read's legacy-compatible void RPC cannot tell the client whether the authenticated
-- participant cursor actually advanced (or was already past this wire). For local notification
-- tombstones the caller needs an authoritative confirmation, never a successful no-op for a
-- revoked/pre-join member or an unrelated ID. Keep mark_conversation_read for older clients.
-- No message, participant, device token, or Storage row is deleted by this migration.
create function public.mark_mls_conversation_read_confirmed(
    p_conversation_id uuid, p_last_message_id uuid
)
returns bigint
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    target_order bigint;
    committed_order bigint;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    perform public.require_auth_session();

    select m.delivery_order into target_order
      from public.mls_application_messages m
      join public.mls_conversation_sessions s
        on s.conversation_id = m.conversation_id and s.enabled
     where m.id = p_last_message_id and m.conversation_id = p_conversation_id;
    if target_order is null then return 0; end if;

    -- The UPDATE locks the participant row. Its existing monotonic trigger dispatches the same
    -- read signal/silent push as the older RPC, only when the cursor really advances.
    update public.conversation_participants cp
       set mls_read_delivery_order = target_order
     where cp.conversation_id = p_conversation_id and cp.user_id = me
       and target_order > cp.mls_join_delivery_order
       and target_order > cp.mls_read_delivery_order
     returning cp.mls_read_delivery_order into committed_order;
    if committed_order >= target_order then return target_order; end if;

    -- An exact retry after a lost reply, or a newer read on another installation, is confirmed
    -- only if this CURRENT participant could have read this wire after their latest join.
    select cp.mls_read_delivery_order into committed_order
      from public.conversation_participants cp
     where cp.conversation_id = p_conversation_id and cp.user_id = me
       and target_order > cp.mls_join_delivery_order;
    if committed_order >= target_order then return target_order; end if;
    return 0;
end;
$$;

comment on function public.mark_mls_conversation_read_confirmed(uuid, uuid) is
    'Advance or confirm an authenticated current-participant MLS delivery-order read; returns that exact order, or zero if not committed. No plaintext content.';
revoke execute on function public.mark_mls_conversation_read_confirmed(uuid, uuid)
    from public, anon;
grant execute on function public.mark_mls_conversation_read_confirmed(uuid, uuid)
    to authenticated;
