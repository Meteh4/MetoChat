-- Explicitly starting a protected direct chat can return its pre-existing MLS-from-birth ID.
-- If the caller previously deleted that chat, get_my_conversations(id) still opens it but the
-- unfiltered Chats list hides it until a NEW message. That may be impossible while first-contact
-- verification intentionally blocks sends. Reopen only the signed-in caller's list entry after
-- the app has independently checked the local signed group and the enabled relay. Never revive
-- the other participant's deleted chat, clear either person's deletion boundary, or grant sends.
-- The direct-birth RPC is also used by background retries, so it MUST NOT unhide anything itself.
create or replace function public.reopen_mls_direct_conversation(p_conversation_id uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
begin
    perform public.require_auth_session();
    if me is null or p_conversation_id is null then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;

    -- Lock in the same conversation -> participant order as delete_conversation. A direct chat
    -- cannot be relabelled MLS-from-birth, and another person's chat must not become an oracle.
    perform 1 from public.conversations c
    join public.conversation_participants cp on cp.conversation_id = c.id
    where c.id = p_conversation_id and c.kind = 'direct' and c.mls_from_creation
      and cp.user_id = me
    for share of c;
    if not found then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;

    -- Preserve cleared_at and mls_clear_delivery_order. Previously deleted messages stay gone
    -- on this account, even when the old conversation ID becomes visible again.
    update public.conversation_participants cp
    set hidden_at = null, archived_at = null
    where cp.conversation_id = p_conversation_id and cp.user_id = me
      and (cp.hidden_at is not null or cp.archived_at is not null);
    if found then
        perform public.broadcast_signal(
            'inbox:' || me, 'conversations_changed',
            jsonb_build_object('conversation_id', p_conversation_id)
        );
    end if;
end;
$$;
revoke execute on function public.reopen_mls_direct_conversation(uuid)
    from public, anon, authenticated;
grant execute on function public.reopen_mls_direct_conversation(uuid) to authenticated;

comment on function public.reopen_mls_direct_conversation(uuid) is
    'Only the signed-in participant may explicitly reshow their existing MLS-from-birth direct chat. Keeps deleted-history boundaries and the other participant untouched; not an MLS join or send authorization.';
notify pgrst, 'reload schema';
