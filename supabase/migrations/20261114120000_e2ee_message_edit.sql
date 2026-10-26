-- Editing an end-to-end encrypted message (ADR 0048 §2.3).
--
-- `edit_message` writes the new text into `body`, which a sealed row does not have: the row keeps
-- its ciphertext and the check constraint `e2ee_content_exclusivity` refuses a body there. An edit
-- of such a message is therefore made on the device — inside the envelope — and what reaches the
-- server is the whole content sealed again for the same peer key. This RPC is the only place that
-- ciphertext may be replaced, and it is as strict as `edit_message`: own message, not deleted,
-- within the same fifteen-minute window, and only on a row that is encrypted.
--
-- The kind of the row does not change, so a caption stays a caption and a text stays a text; the
-- server still learns nothing about either.

create function public.edit_encrypted_message(
    p_message_id uuid,
    p_ciphertext text,
    p_nonce text,
    p_sender_key_id text
)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
begin
    if target.sender_id <> auth.uid()
        or target.deleted_at is not null
        or not target.is_encrypted
        or target.kind = 'system'
        or target.created_at < now() - interval '15 minutes' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;
    -- Same bounds as `send_encrypted_message`: a sealed payload is Base64 of the content, with
    -- room to spare, and the nonce and key id are short strings.
    if p_ciphertext is null or p_ciphertext = '' or char_length(p_ciphertext) > 65536
        or p_nonce is null or p_nonce = '' or char_length(p_nonce) > 256
        or p_sender_key_id is null or p_sender_key_id = '' or char_length(p_sender_key_id) > 256 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    update public.messages
    set ciphertext = p_ciphertext,
        nonce = p_nonce,
        sender_key_id = p_sender_key_id,
        edited_at = now(),
        updated_at = now()
    where id = target.id;

    -- A reply quotes what the message says, so the quotes of it are stale now, exactly as they are
    -- after a plaintext edit.
    update public.messages
    set updated_at = now()
    where reply_to_id = target.id;

    return query select d.* from public.message_details d where d.id = target.id;
end;
$$;

revoke execute on function public.edit_encrypted_message(uuid, text, text, text) from public, anon;
grant execute on function public.edit_encrypted_message(uuid, text, text, text) to authenticated;
