-- The group chat list can say what its sealed newest message says (ADR 0057).
--
-- A group row is ciphertext plus an independent signature and the epoch of the key that sealed it,
-- so the preview needs all three: the signature to authenticate it and the epoch to find the key.
-- The payload is also bound to the message it was sealed for, which is why `last_message_client_id`
-- travels with the row — a preview that cannot prove which message it belongs to is not shown.
--
-- The return type of a function cannot be widened in place, so the new definition is derived from
-- the one the database holds, checked after each edit, and installed under the same name. Nothing
-- else about the function changes: it stays `security invoker`, keeps its filters and its ordering,
-- and a plaintext group still gets nulls in every appended column.
do $$
declare
    def text;
    patched text;
begin
    def := pg_get_functiondef('public.get_my_group_conversations(uuid,timestamptz,uuid,integer)'::regprocedure);

    patched := replace(def,
        'last_message_mentions_me boolean)',
        'last_message_mentions_me boolean, last_message_ciphertext text, last_message_nonce text, '
        || 'last_message_sender_key_id text, last_message_is_encrypted boolean, '
        || 'last_message_client_id uuid, last_message_signature text, last_message_group_epoch integer)');
    if patched = def then
        raise exception 'group list preview: the return type could not be widened';
    end if;
    def := patched;

    patched := replace(def,
        'coalesce(last_message.mentions_me, false)',
        'coalesce(last_message.mentions_me, false), last_message.ciphertext, last_message.nonce, '
        || 'last_message.sender_key_id, coalesce(last_message.is_encrypted, false), '
        || 'last_message.client_id, last_message.signature, last_message.group_epoch');
    if patched = def then
        raise exception 'group list preview: the selected columns could not be appended';
    end if;
    def := patched;

    patched := replace(def,
        'm.deleted_at is not null as is_deleted,',
        'm.deleted_at is not null as is_deleted, m.ciphertext, m.nonce, m.sender_key_id, '
        || 'm.is_encrypted, m.client_id, m.signature, m.group_epoch,');
    if patched = def then
        raise exception 'group list preview: the newest-message lateral cannot carry the ciphertext';
    end if;

    execute 'drop function public.get_my_group_conversations(uuid, timestamptz, uuid, integer)';
    execute patched;
end;
$$;

revoke execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer)
    from public, anon;
grant execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer)
    to authenticated;

comment on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer) is
    'The group list of the signed-in user, including the sealed preview of the newest message '
    '(ADR 0057) so the chat list can show what it says without the server reading it.';

notify pgrst, 'reload schema';
