-- A sealed reply needs the same durable link as a plaintext reply. The server learns only the
-- quoted message's id (and thus the reply graph), never its text or preview: those travel in the
-- authenticated ciphertext. Keep the existing ciphertext, membership and group-epoch checks.
-- The old overloads must go: their default kind would make PostgREST calls without a reply id
-- ambiguous. The new optional argument preserves non-reply calls from older clients.

drop function public.send_encrypted_message(uuid, uuid, text, text, text, public.message_kind);

create function public.send_encrypted_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_ciphertext text,
    p_nonce text,
    p_sender_key_id text,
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
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_client_id is null or p_ciphertext is null or p_ciphertext = ''
        or p_nonce is null or p_nonce = '' or p_sender_key_id is null or p_sender_key_id = ''
        or p_kind is null or p_kind = 'system'
        or char_length(p_ciphertext) > 65536 or char_length(p_nonce) > 256
        or char_length(p_sender_key_id) > 256 then
        raise exception 'invalid_message' using errcode = 'EE008';
    end if;
    if not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;
    if p_kind = 'poll' and not exists (
        select 1 from public.conversations c
        where c.id = p_conversation_id and c.kind = 'direct'
    ) then
        raise exception 'invalid_message' using errcode = 'EE008';
    end if;

    -- Return an already accepted send even if the quoted row was deleted since then. The client
    -- checks the returned ciphertext AND reply id against its durable outbox before acknowledging.
    select m.* into saved from public.messages m
    where m.sender_id = me and m.client_id = p_client_id;
    if saved.id is not null then
        if saved.conversation_id <> p_conversation_id then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
        return saved;
    end if;

    if p_reply_to_id is not null and not exists (
        select 1 from public.messages quoted
        where quoted.id = p_reply_to_id
          and quoted.conversation_id = p_conversation_id
          and quoted.deleted_at is null
          and quoted.kind <> 'system'
    ) then
        raise exception 'invalid_message' using errcode = 'EE008';
    end if;

    insert into public.messages (
        conversation_id, sender_id, client_id, kind, ciphertext, nonce, sender_key_id,
        is_encrypted, reply_to_id
    ) values (
        p_conversation_id, me, p_client_id, p_kind, p_ciphertext, p_nonce, p_sender_key_id,
        true, p_reply_to_id
    )
    on conflict on constraint messages_sender_client_key do nothing
    returning * into saved;
    if saved.id is null then
        select m.* into saved from public.messages m
        where m.sender_id = me and m.client_id = p_client_id;
        if saved.conversation_id <> p_conversation_id then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
    end if;
    return saved;
end;
$$;

revoke execute on function public.send_encrypted_message(uuid, uuid, text, text, text, public.message_kind, uuid)
    from public, anon;
grant execute on function public.send_encrypted_message(uuid, uuid, text, text, text, public.message_kind, uuid)
    to authenticated;

drop function public.send_group_encrypted_message(uuid, uuid, text, text, text, text, integer, public.message_kind);

create function public.send_group_encrypted_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_ciphertext text,
    p_nonce text,
    p_sender_key_id text,
    p_signature text,
    p_epoch integer,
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
    current_epoch integer;
    member_count integer;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EG401';
    end if;
    if p_client_id is null
        or p_ciphertext is null or p_ciphertext = ''
        or p_nonce is null or p_nonce = ''
        or p_sender_key_id is null or p_sender_key_id = ''
        or p_signature is null or p_signature = ''
        or p_epoch is null or p_epoch <= 0
        or p_kind is null or p_kind = 'system'
    then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    if char_length(p_ciphertext) > 65536 or char_length(p_nonce) > 256
        or char_length(p_sender_key_id) > 256 or char_length(p_signature) > 2048
    then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    if not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    -- Serialize against membership and epoch rotation, as the original group RPC did.
    select c.kind, c.group_e2ee_enabled, c.group_sender_key_version
    into conversation_kind, encryption_enabled, current_epoch
    from public.conversations c
    where c.id = p_conversation_id
    for update;

    if conversation_kind is distinct from 'group' then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    if not encryption_enabled then
        raise exception 'group_encryption_unavailable' using errcode = 'EG014';
    end if;

    -- An idempotent retry precedes the reply and epoch checks: either may have changed since the
    -- first accepted request. It never changes the stored row or creates a second reply.
    select m.* into saved from public.messages m
    where m.sender_id = me and m.client_id = p_client_id;
    if saved.id is not null then
        if saved.conversation_id <> p_conversation_id then
            raise exception 'invalid_group_message' using errcode = 'EG015';
        end if;
        return saved;
    end if;

    if p_reply_to_id is not null and not exists (
        select 1 from public.messages quoted
        where quoted.id = p_reply_to_id
          and quoted.conversation_id = p_conversation_id
          and quoted.deleted_at is null
          and quoted.kind <> 'system'
    ) then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    if p_epoch <> current_epoch then
        raise exception 'stale_group_epoch' using errcode = 'EG011';
    end if;

    -- Every current member must have exactly one key delivery for this sender and epoch.
    select count(*) into member_count
    from public.conversation_participants cp where cp.conversation_id = p_conversation_id;
    if member_count = 0 or member_count <> (
        select count(*) from public.group_key_deliveries d
        where d.group_id = p_conversation_id and d.epoch = p_epoch and d.sender_id = me
    ) then
        raise exception 'group_key_not_published' using errcode = 'EG016';
    end if;
    if exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and not exists (
            select 1 from public.group_key_deliveries d
            where d.group_id = p_conversation_id and d.epoch = p_epoch
              and d.sender_id = me and d.recipient_id = cp.user_id
        )
    ) or exists (
        select 1 from public.group_key_deliveries d
        where d.group_id = p_conversation_id and d.epoch = p_epoch and d.sender_id = me
          and not exists (
              select 1 from public.conversation_participants cp
              where cp.conversation_id = p_conversation_id and cp.user_id = d.recipient_id
          )
    ) then
        raise exception 'group_key_not_published' using errcode = 'EG016';
    end if;

    insert into public.messages (
        conversation_id, sender_id, client_id, kind, ciphertext, nonce, sender_key_id,
        signature, group_epoch, is_encrypted, reply_to_id
    ) values (
        p_conversation_id, me, p_client_id, p_kind, p_ciphertext, p_nonce, p_sender_key_id,
        p_signature, p_epoch, true, p_reply_to_id
    )
    on conflict on constraint messages_sender_client_key do nothing
    returning * into saved;

    if saved.id is null then
        select m.* into saved from public.messages m
        where m.sender_id = me and m.client_id = p_client_id;
        if saved.conversation_id <> p_conversation_id then
            raise exception 'invalid_group_message' using errcode = 'EG015';
        end if;
    end if;
    return saved;
end;
$$;

revoke execute on function public.send_group_encrypted_message(uuid, uuid, text, text, text, text, integer, public.message_kind, uuid)
    from public, anon;
grant execute on function public.send_group_encrypted_message(uuid, uuid, text, text, text, text, integer, public.message_kind, uuid)
    to authenticated;

notify pgrst, 'reload schema';
