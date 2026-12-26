-- Group E2EE rollout switch (ADR 0057).
--
-- This migration does NOT enable anything by itself. Enabling a group switches it to
-- ciphertext-only messaging: every member must run a build that understands
-- `send_group_encrypted_message`, otherwise their plaintext sends are refused (EG013) and their
-- client cannot open the new rows. Flipping the switch is therefore a deliberate, reversible
-- server-side step after the app release is available to all members of the group.
--
-- Only the service role (a migration, the dashboard, an admin job) may call this: clients get no
-- grant, so an app can never turn encryption on for a group by itself.

create function public.set_group_e2ee_enabled(p_group_id uuid, p_enabled boolean)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
    previous boolean;
begin
    if p_enabled is null then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    select c.group_e2ee_enabled into previous
    from public.conversations c
    where c.id = p_group_id and c.kind = 'group'
    for update;
    -- A group whose title was never set would otherwise look "not found"; FOUND is the test.
    if not found then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
    if previous is distinct from p_enabled then
        update public.conversations set group_e2ee_enabled = p_enabled where id = p_group_id;
        -- Turning encryption on or off changes who can read what, so the next message needs a
        -- fresh key batch either way.
        update public.conversations
        set group_sender_key_version = group_sender_key_version + 1
        where id = p_group_id;
    end if;
    return coalesce(previous, false);
end;
$$;

revoke execute on function public.set_group_e2ee_enabled(uuid, boolean) from public, anon, authenticated;

comment on function public.set_group_e2ee_enabled(uuid, boolean) is
    'Server-side rollout switch for group E2EE (ADR 0057). Returns the previous value.';

-- Rollout, once every member of a group runs a client that supports group E2EE:
--
--   select public.set_group_e2ee_enabled(id, true) from public.conversations where kind = 'group';
--
-- Rollback of a single group is the same call with `false`: the rows already stored stay
-- ciphertext, and the group returns to plaintext from that point on.
--
-- Do not run the rollout statement as part of this migration: it would refuse plaintext from every
-- client that has not updated yet and would make existing group chats unusable for them.

notify pgrst, 'reload schema';
