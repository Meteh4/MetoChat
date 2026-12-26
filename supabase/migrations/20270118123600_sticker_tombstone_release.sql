-- P06-062: a sticker tombstone ends the reference (owner decision, 2026-11-11 — option A).
--
-- WHAT THE SYSTEM USED TO SAY, IN TWO PLACES AT ONCE
--   * The client deleted the object when it wrote a tombstone (`StickerLibraryBackupSynchronizer`,
--     four call sites), because a deleted sticker's bytes should stop existing.
--   * The capture function promised the opposite — `20270118121000:406-408`: "A soft delete
--     (is_deleted = true) deliberately does NOT drop the reference: the tombstone row is permanent and
--     is still the owner."
--   The measured consequence (P06-060): four tombstoned items, all four still referenced, their bytes
--   already gone, their registry rows still `uploaded`. A permanent claim that absent bytes are present.
--
-- WHAT CHANGES, AND WHAT DOES NOT
--   * A transition `is_deleted = false → true` now drops that item's `sticker_pack_item` reference, in
--     the same transaction as the tombstone. The object loses its last reference and becomes a deletion
--     candidate like any other unreferenced object — subject to the worker's grace, not deleted here.
--   * An item that is already tombstoned is inert: further updates neither attach nor drop.
--   * A row hard-deleted still drops its references (unchanged), and a row that flips BACK from
--     tombstoned to live re-registers through the normal path — which will refuse if the object is on a
--     deletion path, because you cannot revive a sticker whose bytes the worker already erased.
--   * No Storage call, no registry row deletion, no lifecycle-state write, no eligibility transition.
--     `drop_object_references` returns a count and nothing else (`20270118120700:253-257`).
--
-- THE TRIGGER WAS THE REAL GAP
--   `20270118121000:473-474` fires on `insert or update of storage_path or delete`. A write that only
--   flips `is_deleted` never reached the function at all, so the "deliberately keeps the reference"
--   comment described an outcome no code produced — the reference was simply never re-examined. The
--   trigger is recreated below with `is_deleted` in its update column list; without that, the function
--   change would have been dead code.
--
-- WHY THE REPAIR BELOW IS SAFE
--   It drops references held by items that are ALREADY tombstoned, which are exactly the rows whose
--   bytes the client deleted and whose registry rows therefore assert something false today. It does not
--   touch live packs, does not queue anything, and is idempotent — a second run finds nothing to drop.

create or replace function public.capture_sticker_item_reference()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_gate    text;
    v_state   text;
    v_type    text;
    v_size    bigint;
    v_uploaded timestamptz;
    v_id      uuid;
begin
    select cfg.value into v_gate
    from public.attachment_lifecycle_config cfg
    where cfg.key = 'attachment_reference_guard_enabled';

    if v_gate is distinct from 'true' then
        return null;
    end if;

    if tg_op = 'DELETE' then
        -- Hard deletion of the row is the only other thing that ends a sticker reference. Only the
        -- account-deletion, DSAR and QR-restore paths do this; clients have no delete grant.
        perform public.drop_object_references('sticker_pack_item', old.id::text);
        return null;
    end if;

    -- P06-062: the tombstone is the clean-up, so it ends the reference. Same transaction as the
    -- tombstone, so no window exists in which a deleted sticker still looks alive to the registry.
    if new.is_deleted and not coalesce(old.is_deleted, false) then
        perform public.drop_object_references('sticker_pack_item', new.id::text);
        return null;
    end if;

    -- Already tombstoned: inert. Nothing to attach, nothing left to drop, and a stale interim update
    -- (position, name) must not resurrect the reference.
    if new.is_deleted then
        return null;
    end if;

    -- An update that changes neither the path nor the tombstone is inert — but a row flipping BACK from
    -- tombstoned must fall through to registration, or the revival would be silently ignored and the
    -- object would stay unreferenced (a sweep candidate) while the row says it is live.
    if tg_op = 'UPDATE'
       and new.storage_path is not distinct from old.storage_path
       and not coalesce(old.is_deleted, false) then
        return null;
    end if;

    if tg_op = 'UPDATE' then
        perform public.drop_object_references('sticker_pack_item', new.id::text);
    end if;

    select existing.lifecycle_state into v_state
    from public.attachment_objects existing
    where existing.bucket_id = 'sticker-library'
      and existing.object_path = new.storage_path;

    if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                   'deleted_confirmed', 'quarantined') then
        raise exception 'sticker capture: deletable_state (sticker_pack_item)';
    end if;

    -- Metadata from the holder row, which is NOT NULL and CHECKed (image/png or image/webp, 1..5242880):
    -- stronger evidence than a catalog read, so no catalog lookup is needed for these two columns.
    v_type := new.mime_type;
    v_size := new.size_bytes;

    -- updated_at_millis is a CLIENT clock and is not used as a timestamp source.
    select object.created_at into v_uploaded
    from storage.objects object
    where object.bucket_id = 'sticker-library'
      and object.name = new.storage_path;

    insert into public.attachment_objects (
        bucket_id, object_path, object_class, owner_uuid,
        content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
    ) values (
        'sticker-library', new.storage_path, 'sticker', new.user_id,
        v_type, v_size, 'uploaded', 'unknown', coalesce(v_uploaded, now())
    )
    on conflict on constraint attachment_objects_bucket_path_key do nothing;

    select registered.id into v_id
    from public.attachment_objects registered
    where registered.bucket_id = 'sticker-library'
      and registered.object_path = new.storage_path;

    perform public.attach_object_reference(v_id, 'sticker_pack_item', new.id::text);

    return null;
end;
$$;

comment on function public.capture_sticker_item_reference() is
    'P06-006 sticker capture, P06-062 tombstone release. Reference owner: the sticker_pack_items row;
    subject <item id>. The reference ends when the row is HARD-deleted or when is_deleted flips false→true,
    in the same transaction, because a deleted sticker must not keep its bytes alive forever. An already
    tombstoned row is inert; a row that flips back to live re-registers through the normal path, which
    refuses an object on a deletion path. content_type and size_bytes come from the row itself (NOT NULL,
    CHECKed) rather than the catalog; updated_at_millis is a client clock and is deliberately not used as
    a timestamp. Gated and closed by default; never deletes, never marks eligible, never queues.';

-- The update column list is the part that was missing: a tombstone-only write never reached the function.
drop trigger if exists sticker_pack_items_reference_capture on public.sticker_pack_items;
create trigger sticker_pack_items_reference_capture
    after insert or update of storage_path, is_deleted or delete on public.sticker_pack_items
    for each row
    execute function public.capture_sticker_item_reference();

-- One-time repair: items already tombstoned whose reference outlived their bytes. Idempotent, and it
-- queues nothing — it only stops the registry from claiming that those four objects are still in use.
delete from public.attachment_object_references r
using public.sticker_pack_items i
where r.reference_class = 'sticker_pack_item'
  and r.reference_id = i.id::text
  and i.is_deleted;
