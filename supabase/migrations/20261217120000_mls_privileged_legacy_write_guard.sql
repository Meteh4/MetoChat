-- Defense in depth for the first-release MLS-only cutover. Revoking old RPC EXECUTE and the
-- chat-media upload policy stops authenticated clients, but an older service-role Edge worker,
-- maintenance script or SQL function could still INSERT directly into the legacy content tables.
-- MLS messages and media live in separate tables/buckets; nothing in this migration touches them.
-- Preserve historical reads, per-user hides/stars, DELETE and content-erasing tombstones. Do not
-- rewrite any existing row or delete any Storage object.

-- Even a privileged legacy creator must not establish a new plaintext-capable conversation.
-- The dedicated MLS birth RPCs already set mls_from_creation=true and never accept a title/photo.
create function public.require_first_release_mls_birth()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if not new.mls_from_creation then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    return new;
end;
$$;
create trigger conversations_first_release_birth
    before insert on public.conversations
    for each row execute function public.require_first_release_mls_birth();
revoke execute on function public.require_first_release_mls_birth() from public, anon, authenticated;

-- Nulling an old group's title/photo is user-initiated erasure; setting a new plaintext value
-- is not, even when a service role bypasses PostgREST and the MLS-only client adapter.
create function public.reject_first_release_plain_group_metadata()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if (new.title is distinct from old.title and new.title is not null) or
       (new.group_photo_path is distinct from old.group_photo_path and new.group_photo_path is not null)
    then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    return new;
end;
$$;
create trigger conversations_first_release_metadata
    before update of title, group_photo_path on public.conversations
    for each row execute function public.reject_first_release_plain_group_metadata();
revoke execute on function public.reject_first_release_plain_group_metadata()
    from public, anon, authenticated;

-- A generic sidecar guard is intentional: all these rows belong to the old public.messages
-- transport. An opaque stateless-E2EE ballot is NOT an MLS event. DELETE is left available for
-- historical message/account erasure and cascade cleanup, including user-withdrawn reactions.
-- The old URL cache can likewise be read/expired, but never acquire new URLs via a worker.
create function public.reject_first_release_legacy_sidecar_write()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    raise exception 'mls_required' using errcode = 'ML012';
end;
$$;
revoke execute on function public.reject_first_release_legacy_sidecar_write()
    from public, anon, authenticated;
do $$
declare
    sidecar text;
begin
    foreach sidecar in array array[
        'message_attachments', 'message_mentions', 'message_reactions', 'message_polls',
        'message_poll_options', 'message_poll_votes', 'encrypted_poll_ballots'
    ] loop
        execute format('create trigger %I before insert or update on public.%I '
            || 'for each row execute function public.reject_first_release_legacy_sidecar_write()',
            sidecar || '_first_release_write_guard', sidecar);
        execute format('revoke insert, update on public.%I from public, anon, authenticated', sidecar);
    end loop;
end;
$$;
create trigger link_preview_cache_first_release_write_guard
    before insert or update on public.link_preview_cache
    for each row execute function public.reject_first_release_legacy_sidecar_write();
revoke insert, update on public.link_preview_cache from public, anon, authenticated;

-- For old rows only an unchanged update (e.g. a change-sync timestamp), a quote/preview
-- removal, or a full delete-for-everyone tombstone may proceed. Comparing every column except
-- the explicitly permitted ones also rejects FUTURE unreviewed content columns by default.
-- An already deleted message can be scrubbed again, but never resurrected or given new content.
create function public.reject_first_release_legacy_message_write()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    erased_fields text[] := array[
        'updated_at', 'deleted_at', 'body', 'ciphertext', 'nonce', 'sender_key_id',
        'latitude', 'longitude', 'location_label', 'link_preview',
        'link_preview_suppressed', 'reply_to_id', 'edited_at'
    ];
begin
    if tg_op = 'INSERT' then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    if old.deleted_at is not null and new.deleted_at is null then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    if new.deleted_at is not null and
       new.body is null and new.ciphertext is null and new.nonce is null and
       new.sender_key_id is null and new.latitude is null and new.longitude is null and
       new.location_label is null and new.link_preview is null and
       not new.link_preview_suppressed and new.reply_to_id is null and new.edited_at is null and
       (to_jsonb(new) - erased_fields) = (to_jsonb(old) - erased_fields)
    then
        return new;
    end if;
    if new.deleted_at is not distinct from old.deleted_at and
       (to_jsonb(new) - 'updated_at') = (to_jsonb(old) - 'updated_at')
    then
        return new;
    end if;
    if new.deleted_at is not distinct from old.deleted_at and new.reply_to_id is null and
       (to_jsonb(new) - array['updated_at', 'reply_to_id']) =
       (to_jsonb(old) - array['updated_at', 'reply_to_id'])
    then
        return new;
    end if;
    if new.deleted_at is not distinct from old.deleted_at and new.link_preview is null and
       (to_jsonb(new) - array['updated_at', 'link_preview']) =
       (to_jsonb(old) - array['updated_at', 'link_preview'])
    then
        return new;
    end if;
    raise exception 'mls_required' using errcode = 'ML012';
end;
$$;
create trigger messages_first_release_write_guard
    before insert or update on public.messages
    for each row execute function public.reject_first_release_legacy_message_write();
revoke execute on function public.reject_first_release_legacy_message_write()
    from public, anon, authenticated;
revoke insert, update on public.messages from public, anon, authenticated;
revoke insert, update on public.conversations from public, anon, authenticated;

-- Storage's normal INSERT policy blocks signed-in clients, but service_role BYPASSES RLS. Do
-- not allow a legacy upload or a newly public link-preview thumbnail from an old worker even
-- when it uses that privileged role. Historical downloads and owner-requested DELETE survive.
-- The separate private mls-media bucket and unrelated profile/sticker buckets are untouched.
create function public.reject_first_release_legacy_storage_write()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if new.bucket_id in ('chat-media', 'link-previews') then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    if tg_op = 'UPDATE' then
        if old.bucket_id in ('chat-media', 'link-previews') then
            raise exception 'mls_required' using errcode = 'ML012';
        end if;
    end if;
    return new;
end;
$$;
create trigger storage_first_release_legacy_write_guard
    before insert or update on storage.objects
    for each row execute function public.reject_first_release_legacy_storage_write();
revoke execute on function public.reject_first_release_legacy_storage_write()
    from public, anon, authenticated;

-- An old poll's answer options and mention list survive when only the message body is nulled.
-- Remove those relational sidecars when the owner deletes its historical message for everyone.
-- The existing encrypted-ballot purge trigger may also run; deleting twice is harmless. Nothing
-- here removes a Storage object or rewrites a previously tombstoned row without an owner action.
create function public.purge_first_release_legacy_sidecars_on_delete()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if old.deleted_at is null and new.deleted_at is not null then
        delete from public.message_attachments where message_id = new.id;
        delete from public.message_mentions where message_id = new.id;
        delete from public.message_reactions where message_id = new.id;
        delete from public.message_poll_votes where message_id = new.id;
        delete from public.message_poll_options where message_id = new.id;
        delete from public.message_polls where message_id = new.id;
        delete from public.encrypted_poll_ballots where message_id = new.id;
    end if;
    return new;
end;
$$;
create trigger messages_first_release_erase_sidecars
    after update of deleted_at on public.messages
    for each row execute function public.purge_first_release_legacy_sidecars_on_delete();
revoke execute on function public.purge_first_release_legacy_sidecars_on_delete()
    from public, anon, authenticated;

notify pgrst, 'reload schema';
