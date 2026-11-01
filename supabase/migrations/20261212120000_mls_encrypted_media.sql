-- A separate, private Storage bucket for MLS message attachments. The old chat-media policy
-- refuses uploads to MLS-from-birth conversations, including before activation. No existing
-- object is moved, deleted or reinterpreted as encrypted by this migration.
--
-- The client sends ONLY independently AES-GCM-sealed bytes with content type
-- application/octet-stream. Keys, real filenames, MIME types, dimensions, captions and the
-- plaintext byte length travel inside the authenticated MLS application message. Storage cannot
-- prove that a deliberately malicious authorized client really encrypted its opaque upload.
--
-- Object name: <conversation UUID>/<sender UUID>/<client UUID>/<index>.bin.
-- The extension is always `.bin`; type-specific extensions would leak the encrypted file kind.
-- The client's `mls/` routing prefix selects this bucket; it is not in the stored object name.
-- There is intentionally NO client DELETE/UPDATE policy: the server cannot tell whether an
-- unconfirmed native outbox attempt will still publish a wire referring to the file. A later
-- audited retention job must distinguish committed references from encrypted upload orphans.

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('mls-media', 'mls-media', false, 52428800, array['application/octet-stream'])
on conflict (id) do update
set public = false,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

create function public.mls_media_allowed(p_name text, p_upload boolean)
returns boolean language plpgsql volatile security definer set search_path = '' as $$
declare
    conversation uuid;
begin
    -- Exact, canonical paths; `storage.foldername` alone accepts a fifth component. Do not
    -- accept user-supplied names, parent traversal or an object for another sender/device.
    if p_name is null or char_length(p_name) > 512 or p_name !~
        '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}/[0-9]{1,2}\.bin$'
    then
        return false;
    end if;
    if p_upload and (storage.foldername(p_name))[2] <> auth.uid()::text then
        return false;
    end if;
    perform public.require_auth_session();
    conversation := public.chat_media_conversation_id(p_name);
    if p_upload then
        -- Serialize uploads with activation/participant mutation; a pending Welcome is not a
        -- license to upload and a disabled session is never a plaintext fallback.
        perform 1 from public.conversations c where c.id = conversation for share of c;
        if not found then return false; end if;
    end if;
    return exists (
        select 1 from public.mls_conversation_sessions s
        where s.conversation_id = conversation and s.enabled
    ) and public.is_conversation_participant(conversation);
end;
$$;
revoke execute on function public.mls_media_allowed(text, boolean) from public, anon, authenticated;
grant execute on function public.mls_media_allowed(text, boolean) to authenticated;

create policy "Members can read MLS ciphertext media"
    on storage.objects for select to authenticated
    using (bucket_id = 'mls-media' and public.mls_media_allowed(name, false));

create policy "Members can upload MLS ciphertext media into their own folder"
    on storage.objects for insert to authenticated
    with check (bucket_id = 'mls-media' and public.mls_media_allowed(name, true));
