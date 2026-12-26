-- Production outgoing OpenMLS transport (P03-039).
--
-- The client has already committed the provider candidate and its encrypted retry outbox before
-- calling this RPC. The server stores only the opaque Base64url MlsTransportEnvelope. It does not
-- parse, decrypt, or reinterpret the envelope as the legacy ciphertext tuple.

create or replace function public.send_mls_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_mls_transport text,
    p_kind public.message_kind default 'text',
    p_reply_to_id uuid default null
)
returns public.messages
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    saved public.messages;
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EM401';
    end if;
    if p_client_id is null
        or p_mls_transport is null
        or p_mls_transport = ''
        or p_kind is null
        or p_kind = 'system'
        or char_length(p_mls_transport) > 1400000
    then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;
    if not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id
          and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    -- Serialize rollout and membership changes with this send. The MLS group itself remains
    -- client-owned; this lock only prevents a disabled/removed conversation from admitting a row.
    select c.kind, c.group_e2ee_enabled
    into conversation_kind, encryption_enabled
    from public.conversations c
    where c.id = p_conversation_id
    for update;

    if conversation_kind is distinct from 'group' or not encryption_enabled then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;

    -- A lost response is answered by the original row. The client compares the exact opaque
    -- transport before removing its retry outbox, so an old row cannot be mistaken for this send.
    select m.* into saved
    from public.messages m
    where m.sender_id = me
      and m.client_id = p_client_id;
    if saved.id is not null then
        if saved.conversation_id <> p_conversation_id
            or saved.kind is distinct from p_kind
            or saved.reply_to_id is distinct from p_reply_to_id
            or saved.is_encrypted is distinct from true
            or saved.mls_transport is distinct from p_mls_transport
            or saved.body is not null
            or saved.ciphertext is not null
            or saved.nonce is not null
            or saved.sender_key_id is not null
            or saved.signature is not null
            or saved.group_epoch is not null
            or saved.deleted_at is not null
        then
            -- The idempotency key is bound to the opaque MLS request, not merely to a sender.
            -- Do not return an older plaintext/direct/group-sender-key row for this client id.
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        return saved;
    end if;

    if p_reply_to_id is not null and not exists (
        select 1
        from public.messages quoted
        where quoted.id = p_reply_to_id
          and quoted.conversation_id = p_conversation_id
          and quoted.deleted_at is null
          and quoted.kind <> 'system'
    ) then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;

    insert into public.messages (
        conversation_id,
        sender_id,
        client_id,
        kind,
        is_encrypted,
        mls_transport,
        reply_to_id
    ) values (
        p_conversation_id,
        me,
        p_client_id,
        p_kind,
        true,
        p_mls_transport,
        p_reply_to_id
    )
    on conflict on constraint messages_sender_client_key do nothing
    returning * into saved;

    if saved.id is null then
        select m.* into saved
        from public.messages m
        where m.sender_id = me
          and m.client_id = p_client_id;
        if saved.id is null
            or saved.conversation_id <> p_conversation_id
            or saved.kind is distinct from p_kind
            or saved.reply_to_id is distinct from p_reply_to_id
            or saved.is_encrypted is distinct from true
            or saved.mls_transport is distinct from p_mls_transport
            or saved.body is not null
            or saved.ciphertext is not null
            or saved.nonce is not null
            or saved.sender_key_id is not null
            or saved.signature is not null
            or saved.group_epoch is not null
            or saved.deleted_at is not null
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
    end if;

    return saved;
end;
$$;

revoke execute on function public.send_mls_message(uuid, uuid, text, public.message_kind, uuid)
    from public, anon;
grant execute on function public.send_mls_message(uuid, uuid, text, public.message_kind, uuid)
    to authenticated;

notify pgrst, 'reload schema';
