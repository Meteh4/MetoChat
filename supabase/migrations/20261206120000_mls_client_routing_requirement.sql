-- The shipping sender must know whether an empty conversation was MLS-only from birth.
-- get_mls_conversation_state returns no row until activation, so interpreting that absence
-- as permission to use send_message, stateless E2EE or the old group sender is unsafe.
-- This authenticated, participant-scoped answer is a client routing hint ONLY. The SQL
-- message and Storage guards remain authoritative if a client is stale or malicious.
create function public.get_conversation_mls_requirement(p_conversation_id uuid)
returns boolean language plpgsql volatile security definer set search_path = '' as $$
begin
    perform public.require_auth_session();
    if p_conversation_id is null or not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = auth.uid()
    ) then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    return public.is_mls_conversation_protected(p_conversation_id);
end;
$$;
revoke execute on function public.get_conversation_mls_requirement(uuid)
    from public, anon, authenticated;
grant execute on function public.get_conversation_mls_requirement(uuid) to authenticated;

comment on function public.get_conversation_mls_requirement(uuid) is
    'Participant-scoped MLS-only routing requirement, including pending birth-mode conversations. Not a proof of MLS establishment.';
