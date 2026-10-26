-- =============================================================================================
-- E2EE: delete-for-everyone takes the ciphertext with it; polls cannot be sealed
-- =============================================================================================
--
-- Two invariants the E2EE slice promised and did not keep (review 2026-10-26, F-2 and F-11).
--
-- 1. `delete_message_for_everyone` nulls `body`, the location columns and the link preview, but it
--    was written before sealed rows existed and never touched `ciphertext` / `nonce` /
--    `sender_key_id`. A "deleted" E2EE message therefore still carried its content, readable by the
--    peer's second device, by a reinstall, or by the sender's own restored key — while the plaintext
--    path next to it really did remove the content. Both kinds now behave the same way: a deleted
--    row keeps a tombstone and nothing else.
--
-- 2. `send_encrypted_message` accepted `kind = 'poll'`. A poll's options are counted by the server,
--    so an encrypted chat cannot hold one (ADR 0048 §2.6); the client refuses it before sealing, and
--    the RPC now refuses it too, so a modified client cannot store a row no future client can render.
--
-- `e2ee_content_exclusivity` is re-issued to describe the new state: a deleted row has no content of
-- any kind, an encrypted one has ciphertext and no body, a plaintext one has no sealed columns.
--
-- Error codes: EE008 invalid_message (unchanged), MC010 message_action_not_allowed (unchanged).

-- ---------------------------------------------------------------------------------------------
-- 1. Existing tombstones: clear what a past delete left behind
-- ---------------------------------------------------------------------------------------------

update public.messages
set ciphertext = null,
    nonce = null,
    sender_key_id = null,
    updated_at = now()
where deleted_at is not null
  and (ciphertext is not null or nonce is not null or sender_key_id is not null);

-- ---------------------------------------------------------------------------------------------
-- 2. The exclusivity constraint, with the tombstone case stated
-- ---------------------------------------------------------------------------------------------

alter table public.messages drop constraint if exists e2ee_content_exclusivity;

alter table public.messages add constraint e2ee_content_exclusivity check (
    case
        -- A deleted row is a tombstone: no body, no ciphertext, nothing to open.
        when deleted_at is not null then
            body is null
            and ciphertext is null
            and nonce is null
            and sender_key_id is null
        when is_encrypted then
            body is null
            and ciphertext is not null and ciphertext <> ''
            and nonce is not null and nonce <> ''
            and sender_key_id is not null and sender_key_id <> ''
        else
            ciphertext is null and nonce is null and sender_key_id is null
    end
);

-- ---------------------------------------------------------------------------------------------
-- 3. Delete for everyone: the sealed columns go with the body
-- ---------------------------------------------------------------------------------------------

create or replace function public.delete_message_for_everyone(p_message_id uuid)
returns text[]
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    paths text[];
begin
    if target.kind = 'system' or target.sender_id <> auth.uid() then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;
    if target.deleted_at is not null then
        return '{}'::text[];
    end if;
    if target.created_at < now() - interval '48 hours' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;

    select coalesce(array_agg(path), '{}'::text[]) into paths
    from (
        select a.storage_path as path from public.message_attachments a where a.message_id = target.id
        union
        select a.thumbnail_path from public.message_attachments a
        where a.message_id = target.id and a.thumbnail_path is not null
    ) files;

    delete from public.message_attachments where message_id = target.id;
    delete from public.message_reactions where message_id = target.id;
    update public.messages
    set body = null,
        -- The content of a sealed row is the ciphertext: a delete that kept it removed only the
        -- label, and any device holding the key could still open the "deleted" message.
        ciphertext = null,
        nonce = null,
        sender_key_id = null,
        latitude = null,
        longitude = null,
        location_label = null,
        link_preview = null,
        link_preview_suppressed = false,
        reply_to_id = null,
        edited_at = null,
        deleted_at = now(),
        updated_at = now()
    where id = target.id;

    update public.messages
    set updated_at = now()
    where reply_to_id = target.id;

    return paths;
end;
$$;

revoke execute on function public.delete_message_for_everyone(uuid) from public, anon;
grant execute on function public.delete_message_for_everyone(uuid) to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 4. Sending sealed: a poll is not a kind an encrypted chat can carry
-- ---------------------------------------------------------------------------------------------

create or replace function public.send_encrypted_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_ciphertext text,
    p_nonce text,
    p_sender_key_id text,
    p_kind public.message_kind default 'text'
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
    -- `system` is written by the server, and `poll` cannot be sealed: its options are counted
    -- here, which a ciphertext does not allow (ADR 0048 §2.6).
    if p_client_id is null
        or p_ciphertext is null or p_ciphertext = ''
        or p_nonce is null or p_nonce = ''
        or p_sender_key_id is null or p_sender_key_id = ''
        or p_kind is null or p_kind in ('system', 'poll')
    then
        raise exception 'invalid_message' using errcode = 'EE008';
    end if;
    -- Sealed payloads are bounded like plaintext bodies (4000 chars) with room for Base64.
    if char_length(p_ciphertext) > 65536 or char_length(p_nonce) > 256 or char_length(p_sender_key_id) > 256 then
        raise exception 'invalid_message' using errcode = 'EE008';
    end if;
    if not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id
          and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    insert into public.messages (
        conversation_id, sender_id, client_id, kind, ciphertext, nonce, sender_key_id, is_encrypted
    )
    values (
        p_conversation_id, me, p_client_id, p_kind, p_ciphertext, p_nonce, p_sender_key_id, true
    )
    on conflict on constraint messages_sender_client_key do nothing
    returning * into saved;

    if saved.id is null then
        select m.* into saved
        from public.messages m
        where m.sender_id = me
          and m.client_id = p_client_id;

        -- The same client id was already used for another conversation: a client bug, not a retry.
        if saved.conversation_id <> p_conversation_id then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
    end if;

    return saved;
end;
$$;

revoke execute on function public.send_encrypted_message(uuid, uuid, text, text, text, public.message_kind) from public, anon;
grant execute on function public.send_encrypted_message(uuid, uuid, text, text, text, public.message_kind) to authenticated;
