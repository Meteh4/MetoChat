-- Existing members need the relay's FROZEN current epoch roster before they can reserve an
-- immutable native membership Commit. A live directory alone is the prospective NEW roster;
-- confusing the two allows claims against the wrong predecessor. This function still cannot
-- attest any MLS signature or independently verify a person's device.
-- PostgreSQL cannot CREATE OR REPLACE a function with a different TABLE result signature.
-- No stored chat, users, messages, packages or Storage objects are altered here.
drop function public.get_mls_conversation_state(uuid);

create function public.get_mls_conversation_state(p_conversation_id uuid)
returns table (enabled boolean, group_id text, epoch bigint,
    membership_revision integer, roster jsonb)
language plpgsql security definer set search_path = '' as $$
begin
    perform public.require_auth_session();
    if not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = auth.uid()
    ) then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    return query
    select s.enabled, s.group_id, s.epoch, s.membership_revision, s.roster
    from public.mls_conversation_sessions s where s.conversation_id = p_conversation_id;
end;
$$;
revoke execute on function public.get_mls_conversation_state(uuid)
    from public, anon, authenticated;
grant execute on function public.get_mls_conversation_state(uuid) to authenticated;
