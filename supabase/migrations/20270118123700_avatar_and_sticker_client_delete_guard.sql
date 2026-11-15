-- P06-069, second half: the avatar and sticker delete policies get the same registry guard as chat media.
--
-- WHY NOW, AND WHY NOT BEFORE
--   `20270118123100:25-27` left these two buckets alone on purpose: "their clients still delete replaced objects directly, and
--   narrowing their policies now would break avatar and sticker replacement in a way nobody has tested." The clients no longer
--   delete:
--     * stickers — all four `deleteRemoteObject` call sites are gone (compose tombstone, pack removed elsewhere, both relocations),
--       and a device delete on 2026-11-11 left the object's bytes in place while the four the OLD client deleted stay `missing`
--       (AUDIT-164). The contrast is in one column of one table.
--     * avatars — `deletePreviousAvatar` is gone from both paths (replace and remove). Measured 2026-11-11: a replacement moved the
--       `profile_avatar` reference to the new object and left the previous one `uploaded` with its bytes intact and no reference.
--   So the guard no longer breaks a working flow; it only stops a client that *would* delete from erasing lifecycle-owned bytes.
--
-- WHAT STAYS POSSIBLE
--   The one legitimate client cleanup survives by construction: an object with **no registry row** is one no lifecycle path has
--   claimed. That is exactly a cancelled or failed upload — including the avatar path's own cleanup when `updateAvatarUrl` fails, since
--   the capture trigger never ran and therefore never registered the object. Every other delete returns zero rows, silently, as an RLS
--   refusal does; that is why the client goes first and the policy second, per class.
--
-- WHAT THIS DOES NOT DO
--   It does not erase anything, does not touch `chat-media`, and does not change the worker, which runs as `service_role` and bypasses
--   RLS entirely. It also does not repair the objects the old client already deleted: those rows are `uploaded` with `physical_state =
--   missing`, and their honest resolution is the worker's confirmation, not a policy.

drop policy if exists "Users can delete their own avatar" on storage.objects;

create policy "Users can delete their own avatar"
    on storage.objects for delete
    to authenticated
    using (
        bucket_id = 'avatars'
        and (storage.foldername(name))[1] = (select auth.uid())::text
        -- P06-069: a registered avatar belongs to the lifecycle. Replacing or removing a photo drops the reference; the worker
        -- erases the bytes once the registry says they should go.
        and not public.catalog_object_is_registered(bucket_id, name)
    );

drop policy if exists "Users can delete their own sticker files" on storage.objects;

create policy "Users can delete their own sticker files"
    on storage.objects for delete
    to authenticated
    using (
        bucket_id = 'sticker-library'
        and (storage.foldername(name))[1] = (select auth.uid())::text
        -- P06-069 / P06-062: a tombstone ends the reference, and the object then leaves the registry's care the normal way. A
        -- client delete here would erase bytes behind the registry's back — the exact defect AUDIT-164 measured.
        and not public.catalog_object_is_registered(bucket_id, name)
    );

comment on policy "Users can delete their own avatar" on storage.objects is
    'P06-069: owner-scoped, and only for objects with no registry row (an uncommitted or cancelled upload). A registered avatar is '
    'lifecycle-managed; replacing it drops the reference and the worker erases the bytes.';

comment on policy "Users can delete their own sticker files" on storage.objects is
    'P06-069/P06-062: owner-scoped, and only for objects with no registry row. A registered sticker is lifecycle-managed; a tombstone '
    'releases its reference and the worker erases the bytes.';
