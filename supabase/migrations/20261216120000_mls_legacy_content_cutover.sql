-- First-release protocol cutover: old clients may read/delete historical data, but may not
-- create new legacy message content or ask the relay to search plaintext. There are no
-- production legacy chats to keep writable. Do not drop the functions: administrative
-- migrations and erasure/read compatibility still need historical rows and definitions.
--
-- Revoke by name across ALL existing overloads. Earlier migrations replaced some signatures
-- and left others behind; a single hard-coded signature list can silently miss an executable
-- old-client entry point. Only these audited legacy user-content and search RPCs are selected.
-- Do not revoke delete_message_for_everyone/delete_messages_for_me/remove_group_photo: those
-- remove existing user content. MLS transport/creation and participant-scoped read RPCs remain.
do $$
declare
    legacy_function regprocedure;
begin
    for legacy_function in
        select p.oid::regprocedure
        from pg_catalog.pg_proc p
        join pg_catalog.pg_namespace n on n.oid = p.pronamespace
        where n.nspname = 'public'
          and p.proname = any (array[
              'send_message',
              'send_encrypted_message',
              'send_group_encrypted_message',
              'edit_message',
              'edit_encrypted_message',
              'edit_group_encrypted_message',
              'forward_message',
              'set_message_reaction',
              'create_poll',
              'vote_poll',
              'set_encrypted_poll_ballot',
              'publish_group_sender_key',
              'rotate_group_sender_keys',
              'publish_group_key_deliveries',
              'search_messages',
              'search_my_conversations',
              'search_my_group_conversations'
          ])
    loop
        execute format('revoke execute on function %s from public, anon, authenticated', legacy_function);
    end loop;
end;
$$;

-- A legacy client can upload raw media *before* its send RPC is rejected. Closing the
-- chat-media INSERT policy prevents even that transient plaintext Storage write. Keep the
-- existing SELECT and DELETE policies: this migration does not remove any user object or
-- prevent its owner from reading/erasing historical data. Profile/sticker and the separate
-- MLS ciphertext bucket have their own policies and are not affected.
drop policy "Participants can upload chat media into their own folder" on storage.objects;

-- The existing MLS title/photo guards apply to UPDATE, and the Welcome guard refuses dirty
-- groups only later at activation. A privileged/administrative INSERT must not seed plaintext
-- group metadata in an MLS-from-birth row even while the session is pending. There is no data
-- rewrite here; the dedicated MLS creation RPCs already insert NULL title and photo.
create function public.reject_unencrypted_mls_metadata_on_insert()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if new.mls_from_creation and (new.title is not null or new.group_photo_path is not null) then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    return new;
end;
$$;
create trigger conversations_mls_metadata_insert_guard
    before insert on public.conversations
    for each row execute function public.reject_unencrypted_mls_metadata_on_insert();
revoke execute on function public.reject_unencrypted_mls_metadata_on_insert()
    from public, anon, authenticated;

notify pgrst, 'reload schema';
