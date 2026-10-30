-- Membership events in an encrypted group (ADR 0057).
--
-- The guard added with the group acceptance migration refused *every* unsigned row in an enabled
-- group, and a membership event is exactly that: `insert_group_membership_event` writes a
-- `system` row with a plaintext body, because a system row is not a message anybody sends — it is
-- the server recording that somebody joined, left or was removed, and it has no sender to seal it
-- with (sealing it would also demand a key from the member who was just removed).
--
-- Allowing it leaks nothing new: who belongs to a group is already in `conversation_participants`,
-- which the server owns. What it must not allow is a *user* message, so the exemption is the
-- `system` kind only, and `send_message` already refuses to store that kind from a client.
--
-- Without this, adding or removing a member of an encrypted group fails, which would make a group
-- impossible to administer exactly when key rotation matters most.

create or replace function public.enforce_group_message_encryption()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
begin
    select c.kind, c.group_e2ee_enabled into conversation_kind, encryption_enabled
    from public.conversations c where c.id = new.conversation_id;
    if conversation_kind = 'group' and encryption_enabled and new.kind <> 'system' and (
        not new.is_encrypted or new.signature is null or new.group_epoch is null
    ) then
        raise exception 'group_encryption_required' using errcode = 'EG013';
    end if;
    if new.group_epoch is not null and conversation_kind is distinct from 'group' then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    return new;
end;
$$;

revoke execute on function public.enforce_group_message_encryption() from public, anon, authenticated;

comment on function public.enforce_group_message_encryption() is
    'Refuses a plaintext or unsigned row in an encrypted group; membership events are exempt.';

notify pgrst, 'reload schema';
