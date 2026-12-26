-- Group-title search needs the same sealed newest-message columns as the Groups list.
-- Only ciphertext, signature and key metadata leave the database: the client authenticates and
-- opens the preview locally. Keep the existing membership/visibility filters, order and RLS by
-- extending the installed security-invoker function instead of duplicating its query.
do $$
declare
    def text;
    patched text;
begin
    def := pg_get_functiondef(
        'public.search_my_group_conversations(text,uuid,timestamptz,uuid,integer)'::regprocedure
    );

    patched := replace(def,
        'last_message_mentions_me boolean)',
        'last_message_mentions_me boolean, last_message_ciphertext text, last_message_nonce text, '
        || 'last_message_sender_key_id text, last_message_is_encrypted boolean, '
        || 'last_message_client_id uuid, last_message_signature text, last_message_group_epoch integer)');
    if patched = def then
        raise exception 'group search preview: the return type could not be widened';
    end if;
    def := patched;

    patched := replace(def,
        'coalesce(last_message.mentions_me, false)',
        'coalesce(last_message.mentions_me, false), last_message.ciphertext, last_message.nonce, '
        || 'last_message.sender_key_id, coalesce(last_message.is_encrypted, false), '
        || 'last_message.client_id, last_message.signature, last_message.group_epoch');
    if patched = def then
        raise exception 'group search preview: the selected columns could not be appended';
    end if;
    def := patched;

    patched := replace(def,
        'm.deleted_at is not null as is_deleted,',
        'm.deleted_at is not null as is_deleted, m.ciphertext, m.nonce, m.sender_key_id, '
        || 'm.is_encrypted, m.client_id, m.signature, m.group_epoch,');
    if patched = def then
        raise exception 'group search preview: the newest-message lateral cannot carry the ciphertext';
    end if;
    def := patched;

    execute 'drop function public.search_my_group_conversations(text, uuid, timestamptz, uuid, integer)';
    execute def;
end;
$$;

revoke execute on function public.search_my_group_conversations(text, uuid, timestamptz, uuid, integer)
    from public, anon;
grant execute on function public.search_my_group_conversations(text, uuid, timestamptz, uuid, integer)
    to authenticated;

comment on function public.search_my_group_conversations(text, uuid, timestamptz, uuid, integer) is
    'Group-title search for the signed-in member, including the sealed newest-message preview '
    '(ADR 0057); the client verifies and opens it without server-side plaintext.';

notify pgrst, 'reload schema';
