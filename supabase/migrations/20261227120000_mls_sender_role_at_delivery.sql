-- Preserve group-admin authority at the *send* transaction, not the current role at read time.
-- The server still cannot inspect an MLS ciphertext. This metadata only authorizes a title
-- AFTER the receiver has authenticated its MLS sender and opened the exact bound content.
-- Historical messages have no trustworthy role-at-send snapshot; default them to FALSE.
alter table public.mls_application_messages
    add column sender_was_group_admin boolean not null default false;

-- send_mls_application_message serializes on conversations FOR UPDATE; the role RPC takes the
-- same lock before changing a role. Take it here too so even a privileged INSERT cannot race a
-- role change. Never accept a client-supplied role bit, including from service_role inserts.
create function public.capture_mls_application_sender_role()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    is_admin boolean;
begin
    select c.kind = 'group' and cp.role = 'admin'
      into is_admin
    from public.conversations c
    join public.conversation_participants cp on cp.conversation_id = c.id
        and cp.user_id = new.sender_id
    where c.id = new.conversation_id
    for update of c;
    if not found then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    new.sender_was_group_admin := is_admin;
    return new;
end;
$$;
-- Alphabetically before the existing Commit guard's FOR SHARE to avoid lock upgrades.
create trigger mls_application_aa_sender_role_at_delivery
    before insert on public.mls_application_messages
    for each row execute function public.capture_mls_application_sender_role();
revoke execute on function public.capture_mls_application_sender_role()
    from public, anon, authenticated;

comment on column public.mls_application_messages.sender_was_group_admin is
    'Immutable server snapshot under the conversation lock. Not an MLS signature, identity verification, or permission to send.';
