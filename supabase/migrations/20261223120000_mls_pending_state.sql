-- A frozen epoch/roster can still LOOK active while a different device is reserving a
-- changed-roster mutation or while a published Commit awaits recipient ACKs. Expose that
-- transition as read-only state so a client never turns an old roster into an active lock or a
-- new send/media upload. The native signed tree and independent receipts remain authoritative;
-- this server flag is not proof that a Commit is valid or that a person is verified.
--
-- PostgreSQL cannot replace a function whose TABLE return signature changed. No stored chat,
-- message, user, KeyPackage or Storage object is modified by this migration.
drop function public.get_mls_conversation_state(uuid);

create function public.get_mls_conversation_state(p_conversation_id uuid)
returns table (enabled boolean, group_id text, epoch bigint,
    membership_revision integer, roster jsonb, transition_pending boolean)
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
    select s.enabled, s.group_id, s.epoch, s.membership_revision, s.roster,
        exists (select 1 from public.mls_epoch_commits c
            where c.conversation_id = s.conversation_id and c.from_epoch = s.epoch
              and c.activated_at is null)
        or exists (select 1 from public.mls_group_removal_intents r
            where r.conversation_id = s.conversation_id and r.from_epoch = s.epoch)
        or exists (select 1 from public.mls_group_addition_intents a
            where a.conversation_id = s.conversation_id and a.from_epoch = s.epoch)
    from public.mls_conversation_sessions s where s.conversation_id = p_conversation_id;
end;
$$;
revoke execute on function public.get_mls_conversation_state(uuid)
    from public, anon, authenticated;
grant execute on function public.get_mls_conversation_state(uuid) to authenticated;
notify pgrst, 'reload schema';
