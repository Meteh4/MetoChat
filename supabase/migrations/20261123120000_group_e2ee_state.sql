-- Group E2EE state for one group (ADR 0057). This is a read-only probe for the client: a group
-- keeps `group_e2ee_enabled = false` until the rollout migration flips it server-side, and until
-- then the app must keep sending legacy plaintext.
--
-- A non-member gets no row at all (not `false`), so a client cannot use this to probe foreign
-- groups, and a caller must treat "no row" as "not a group of mine", never as "plaintext is fine".

create function public.get_group_e2ee_state(p_group_id uuid)
returns table (enabled boolean, epoch integer)
language sql
stable
security definer
set search_path = ''
as $$
    select c.group_e2ee_enabled, c.group_sender_key_version
    from public.conversations c
    join public.conversation_participants cp
      on cp.conversation_id = c.id and cp.user_id = auth.uid()
    where c.id = p_group_id and c.kind = 'group';
$$;

revoke execute on function public.get_group_e2ee_state(uuid) from public, anon;
grant execute on function public.get_group_e2ee_state(uuid) to authenticated;

notify pgrst, 'reload schema';
