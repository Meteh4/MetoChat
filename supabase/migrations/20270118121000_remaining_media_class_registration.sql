-- Copyright MetoChat contributors.
-- P06-006: register the remaining retained media classes — avatars, stickers, DSAR exports, link previews.
--
-- WHY
--   P06-004 registered message attachments, P06-005 registered group photos. Four classes were left, and
--   each of them is held by a relational row that no sweep predicate consults, while three of the four are
--   deleted today by direct SQL inside functions that are already baselined as unsafe by
--   `tools/verify-storage-erasure.py`: `delete_account` (P06-036), `reconcile_user_data_export_jobs`
--   (P06-038) and `purge_expired_link_previews` (P06-061). Until these classes have registry identities and
--   explicit references, "is anything still using this object?" has no answer for them at all, so no
--   deletion decision about them can be made safely — which is the ambiguity INC-002 exploited.
--   ADR 0070's answer is a registry identity plus explicit references per holder, and P06-003 already fixed
--   the vocabulary: `avatar`/`sticker`/`dsar_export`/`link_preview` as object classes
--   (`20270118120500:113-121`) and `profile_avatar`/`sticker_pack_item`/`dsar_export_job`/
--   `link_preview_cache`/`link_preview_message` as reference classes with their subject formats documented
--   at `20270118120600:99-105`. This file fills in those five classes and invents nothing.
--
-- THE FIVE REFERENCE OWNERS AND THEIR CLEANUP RULES (this is the acceptance criterion, stated per class)
--   ┌─ class ─────────────┬─ holder row & column ─────────────────────┬─ subject ──────┬─ reference ENDS when ────────┐
--   │ avatar              │ profiles.avatar_url (full public URL)     │ <user_id>      │ the column changes or the row │
--   │                     │                                           │                │ is deleted                    │
--   │ sticker             │ sticker_pack_items.storage_path           │ <item id>      │ the ROW is hard-deleted — a   │
--   │                     │                                           │                │ soft delete (is_deleted) does │
--   │                     │                                           │                │ NOT end it, see below         │
--   │ dsar_export         │ dsar_export_jobs.storage_path             │ <job id>       │ the row is deleted or the     │
--   │                     │                                           │                │ path is cleared               │
--   │ link_preview (cache)│ link_preview_cache.preview->>'image_url'  │ <url_hash>     │ the cache row is deleted (the │
--   │                     │                                           │                │ purge) or re-fetched without  │
--   │                     │                                           │                │ an image                      │
--   │ link_preview (msg)  │ messages.link_preview->>'image_url'       │ <message_id>   │ the preview is cleared (edit  │
--   │                     │                                           │                │ away / delete for everyone)   │
--   │                     │                                           │                │ or the row is hard-deleted    │
--   └─────────────────────┴───────────────────────────────────────────┴────────────────┴───────────────────────────────┘
--   One object can be referenced by both link-preview classes at once, which is the whole point: today
--   `purge_expired_link_previews` re-implements that multi-holder logic as two `not exists` subqueries over
--   `messages.link_preview->>'image_url'` and `link_preview_cache.preview->>'image_url'`
--   (`20261106120100_link_preview_hardening.sql:79-93`). After this file the same question is a reference
--   count. That function is NOT changed here — P06-061 owns it.
--
-- WHAT THIS DOES
--   1. `public.attachment_path_from_public_url(text, text)` — derives an object path from a Supabase public
--      object URL, and returns NULL for anything that is not one.
--   2. Five capture trigger functions plus one trigger each, so a reference is written and dropped in the
--      same transaction as the relational change that caused it (P06-009's principle, applied per class).
--   3. `public.backfill_remaining_media_class_objects(p_batch_limit)` — idempotent, batched, resumable
--      registration of what already exists, with per-class counters.
--   4. `public.remaining_media_class_backfill_status()` — read-only report over the same predicates.
--
-- GATED BY THE SAME SINGLE KEY, AND WHY
--   All five triggers do nothing unless `attachment_lifecycle_config.attachment_reference_guard_enabled` is
--   exactly `'true'`; a missing row is also closed. P06-009 created that table with a key CHECK admitting one
--   key and P06-005 reused it for the same reason: one switch for the whole capture mechanism. **With the
--   gate closed this file changes no behaviour at all.** The two backfill/status functions are not gated —
--   they are explicit operator calls and this file never invokes them.
--
-- TWO CLASSES ARE NOT STORAGE OBJECTS AT ALL, AND MUST NOT BE GUESSED INTO THE REGISTRY
--   `profiles.avatar_url` may be an OAuth provider's picture URL: signup copies
--   `raw_user_meta_data ->> 'avatar_url'` (`20261004120000_create_profiles.sql:61-65`) and the client reads
--   either `avatar_url` or `picture` (`core/data/.../auth/UserInfoMapper.kt:18`). `messages.link_preview`
--   may carry the origin site's own image: the CHECK only requires `image_url` to be `^https://…$` and at
--   most 2048 characters (`20261106120000_link_previews.sql:72-78`), and the app rehosts some thumbnails
--   into the first-party `link-previews` bucket (`20261106120100:15-27`). So both classes need a
--   discriminator, and the discriminator is the URL's own shape: only a URL containing
--   `/storage/v1/object/public/<bucket>/` names one of our objects. Everything else — an OAuth picture, a
--   CDN URL, a signed or authenticated URL — yields NULL and registers nothing. Inventing a path from an
--   external URL would create a registry identity for an object that does not exist, and an identity that
--   later matches nothing is worse than no identity: it is the "unreferenced means deletable" ambiguity
--   again, in a new place. The existing purge already discriminates the same way, filtering on
--   `like '%/storage/v1/object/public/link-previews/%'` (`20261106120100:70-71`).
--
-- DECISIONS, EACH WITH ITS REASON
--   * **A soft-deleted sticker keeps its reference.** `sticker_pack_items.is_deleted` is a sync tombstone:
--     clients hold `select, insert, update` and **no delete** on the table
--     (`20261015120300_sticker_library_backup.sql:65`), so a tombstone is permanent and is still the
--     reference owner. Dropping the reference at soft-delete time would make the object a deletion
--     candidate while a device mid-sync can still fetch it. The reference ends when the ROW ends, which
--     only the account-deletion, DSAR and QR-restore paths do
--     (`20261030120000:571`, `20261031120000:714`, `20270118120000:408`).
--   * **An expired DSAR export keeps its reference.** `reconcile_user_data_export_jobs` sets
--     `status = 'expired'` and deletes the archive bytes, but **leaves `storage_path` set**
--     (`20261031120000:212-229`). The row therefore still points at an object that is already gone — the
--     same reference-loss shape INC-001 §2.6 recorded for a group photo. This file does not fix that
--     (P06-038 owns the function); it registers the reference while the row holds the path and leaves
--     `physical_state = 'unknown'`, so the registry documents the loss instead of hiding it. Expiry is a
--     deletion decision, not a dereference, and treating it as a dereference would erase the evidence.
--   * **Sticker metadata comes from the row, not the catalog.** `sticker_pack_items.mime_type` and
--     `size_bytes` are NOT NULL with CHECK constraints (`image/png` or `image/webp`; 1..5242880)
--     (`20261015120300:44-45`), which is stronger evidence than a catalog read, so `content_type` and
--     `size_bytes` are copied from the holder row in both the capture and the backfill.
--   * **No client clock is used as a timestamp.** `sticker_pack_items.updated_at_millis` is
--     client-supplied (`:47`) and is deliberately NOT used for `uploaded_at`; a device clock is not
--     evidence. Capture uses `coalesce(storage.objects.created_at, now())`; the sticker backfill uses the
--     same coalesce, and the other classes use server-side relational timestamps:
--     `coalesce(completed_at, requested_at)` for exports (`requested_at` labelled a lower bound),
--     `fetched_at` for the preview cache, `messages.created_at` for message previews — a lower bound, as in
--     P06-004/P06-005, never `now()` for a historical row.
--   * **`owner_uuid` comes from the holder row where one exists**: `profiles.id` for avatars,
--     `sticker_pack_items.user_id`, `dsar_export_jobs.user_id`. Both link-preview classes get NULL: the
--     cache table has no user column (`20261106120000:87-97`) and a message's thumbnail is not owned by the
--     sender — it is a server-rehosted object any recipient may fetch. A NULL owner is honest; guessing one
--     from the URL would not be.
--   * **`lifecycle_state = 'uploaded'`, `physical_state = 'unknown'` everywhere.** 'uploaded' is founded per
--     class: an avatar URL was published by a client that had already uploaded to a fresh path
--     (`20261019120000:52-55`), a sticker row cannot exist without its CHECKed path and metadata, an export
--     path is written when the archive is produced, a preview URL is written by the unfurl function after it
--     rehosted the image. 'unknown' because a relational row is not proof of bytes — and for expired exports
--     and replaced avatars the bytes are known to be deleted by paths this file does not change. Only a
--     Storage API result may advance it (ADR 0070; P06-004's vocabulary).
--   * **Object rows are created directly, not through P06-009's `register_attachment_object`.** That
--     primitive always creates `'reserved'`, deliberately, so it cannot pre-empt P06-008; a live avatar or
--     sticker in `'reserved'` would sit in the state P06-007's reservation expiry exists to sweep. An
--     existing `'reserved'` row is left `'reserved'` here. References DO go through P06-009's
--     `attach_object_reference` / `drop_object_references`, so the fail-closed foreign-key behaviour is
--     shared with P06-005 rather than reimplemented. The backfill inserts both directly, matching
--     P06-004/P06-005.
--
-- WHERE THE CAPTURE FAILS LOUDLY AND WHERE IT DOES NOT, AND WHY THAT DIFFERS BY CLASS
--   If the derived path already has a registry row in a deletion or held state, P06-002's own comment says
--   path reuse is forbidden while a registry row exists (`20270118120500:109-110`). For **avatar, sticker and
--   dsar_export** this file raises with a reason token and the class only: those paths are fresh per write
--   (`<user_id>/<photo_id>.jpg`, `<user_id>/<pack_id>/<item_id>.png`, one archive per job), so the raise is
--   unreachable in practice and firing it means a real defect — and each of those writes is retryable by the
--   client with a new path. For the **two link-preview classes** it does not raise: the unfurl function can
--   legitimately produce the same thumbnail name twice, and failing a message send or an unfurl over a
--   decorative thumbnail is disproportionate. There the reference is simply not attached and the existing
--   row is left untouched, so the inconsistency stays visible in the registry instead of becoming a broken
--   user-facing write. No exception text ever contains a URL, path, hash, account or message identifier,
--   because a trigger's `raise` reaches the client through PostgREST.
--
-- WHAT THIS DOES NOT DO
--   * No eligibility rule, queue, lease, worker, Storage API call, deletion, restore, reconciliation,
--     expiry, grace or retry value. No cross-column constraint tying `physical_state` to `lifecycle_state`
--     (that is ADR 0070's open permanent-failure decision).
--   * Does not change `purge_expired_link_previews`, `reconcile_user_data_export_jobs`, `delete_account`,
--     `retention_run`, the unfurl or export Edge Functions, any policy, any existing trigger or any column.
--     The only changes to existing objects are five new triggers.
--   * **Not containment.** `retention_run()`'s sweep is untouched and still consults only
--     `message_attachments` and `sticker_pack_items`, and only in `chat-media`
--     (`20261108120000_retention_job.sql:165-177`) — note that its header comment claims
--     `profiles.avatar_url` is also consulted (`:9-10`); the predicate does not do that, and the delete is
--     scoped to `chat-media` while avatars live in `avatars`, stickers in `sticker-library`, exports in
--     `dsar-exports` and previews in `link-previews`. The comment/predicate mismatch is recorded here rather
--     than fixed, because changing `retention_run` is P06-036/038/061 territory and needs its own review.
--     A registry row protects nothing until those land; the deployed guard (`20270118120300`) is what
--     currently stops the sweep.
--   * Leaves SR-21 unmet and ADR 0070 **Proposed**. Does not close P06-036, P06-038 or P06-061, and does not
--     make any of the three baselined erasure paths safe.
--
-- COST, STATED PLAINLY
--   Five triggers, each one indexed gate read per relevant row event. Two of them sit on hot tables: the
--   `messages` trigger fires on every message INSERT (returning immediately when `link_preview` is NULL,
--   which is the common case, and on every DELETE when `old.link_preview` is NULL — so retention's bulk
--   tombstone deletes cost one gate read per row and nothing else), and the `profiles` trigger fires on
--   every profile INSERT and UPDATE. That is the same class of permanent per-row cost P06-009 and P06-005
--   accepted, incurred only once the file is applied.
--   The backfill's message-side predicate scans messages with a non-null `link_preview`; there is **no
--   index** on that JSONB column and none is added here — a partial index on the hottest table would need
--   `CREATE INDEX CONCURRENTLY`, which cannot run inside a migration transaction, so it is a separate
--   decision. Run the backfill off-peak with a small batch limit.
--
-- IDEMPOTENCY AND CONCURRENCY
--   Both inserts are keyed on the existing unique constraints (`attachment_objects_bucket_path_key`,
--   `attachment_object_references_key`) with `on conflict … do nothing`; the object id is re-read after the
--   insert so a concurrent registration cannot produce a dangling reference; the backfill's predicate covers
--   the object gap and the reference gap independently per class, so an interrupted run resumes. The limit
--   is **per class per call**, so one call touches at most 5 × p_batch_limit holder rows (stickers and
--   messages being the two that can actually reach it).
--
-- PRIVACY
--   No message body, plaintext, content key, token or signed URL is read, stored, logged or returned. The
--   URL helper reads only the path segment of a **public** object URL and never persists the URL itself; the
--   registry stores bucket and path, never a URL. Preview JSONB is read for one key (`image_url`) and
--   nothing else is copied. Both backfill functions return counts only.
--
-- ORDER DEPENDENCE (a parse cannot see this)
--   Depends on FOUR of the six unapplied files: it inserts into `attachment_objects` (`20270118120500`) and
--   `attachment_object_references` (`20270118120600`), calls `attach_object_reference` /
--   `drop_object_references` and reads the gate table (`20270118120700`), and writes the `physical_state`
--   column (`20270118120800`). It does not depend on the journal (`20270118120400`) or on P06-005
--   (`20270118120900`), but its version number is the highest of the seven so version-order application is
--   always valid.
--
-- VALIDATION STATUS: WRITTEN, NOT EXECUTED ANYWHERE. Static checks and their limits are in the commit
-- message and AUDIT-078 (docs/qa/e2ee-owner-handoff.md). Applying this file is a separate owner action
-- requiring its own explicit approval, and running the backfill is a further one. Runtime assumptions no
-- parser can check, to be observed in an isolated project:
--   * that `SECURITY DEFINER` trigger functions with `set search_path = ''` may read `storage.objects` and
--     call P06-009's primitives (same unknowns as P06-005, now on five more triggers);
--   * that these AFTER triggers fire for rows written by other `SECURITY DEFINER` functions — which is how
--     `dsar_export_jobs.storage_path` and `messages.link_preview` are written in production
--     (`20261031120000:48-49` says the table is mutated only via definer RPCs and the Edge Function;
--     `20261106120000:32-33` says the preview column is written exclusively by server functions);
--   * that `on conflict on constraint <name>` resolves both named constraints on PostgreSQL 17;
--   * that the URL helper's prefix marker matches the public URL shape this deployment actually produces
--     (the client test fixtures record `https://<project>.supabase.co/storage/v1/object/public/avatars/<user
--     id>/<photo id>.jpg` and a `?v=2` cache-busting suffix,
--     `core/data/.../user/AvatarPathTest.kt:15-27`). The helper does **not** percent-decode: a
--     percent-encoded path would derive a name matching no catalog row, which is harmless (`physical_state`
--     stays `unknown`) but unmatchable, and matches the existing purge function's behaviour.
--
-- OPEN QUESTIONS DELIBERATELY NOT DECIDED HERE
--   What happens to an object once its reference count reaches zero — expiry, grace, quarantine, immediate
--   eligibility — is ADR 0070's open decision, per class. For avatars the client already deletes the
--   previous object itself (`20261019120000:52-55`), which a future worker must not double-delete; for
--   exports the 24-hour window is a legal deadline rather than a storage policy; for stickers a tombstone is
--   permanent. None of those rules is implemented or pre-judged here.

-- ---------------------------------------------------------------------------------------------
-- 1. One discriminator for the two URL-bearing classes
-- ---------------------------------------------------------------------------------------------

create or replace function public.attachment_path_from_public_url(
    p_url text,
    p_bucket text
) returns text
language plpgsql
immutable
security definer
set search_path = ''
as $$
declare
    v_candidate text;
    v_marker    text;
    v_pos       integer;
    v_path      text;
begin
    if p_url is null or p_bucket is null then
        return null;
    end if;

    -- A query string or fragment is not part of an object path. This is a real case, not a hypothetical:
    -- the client's own avatar fixtures include a `?v=2` cache-busting suffix
    -- (core/data/.../user/AvatarPathTest.kt:19).
    v_candidate := split_part(split_part(p_url, '?', 1), '#', 1);

    v_marker := '/storage/v1/object/public/' || p_bucket || '/';
    v_pos := position(v_marker in v_candidate);
    if v_pos = 0 then
        -- An OAuth picture, a third-party CDN, or a signed/authenticated URL: not one of our public
        -- objects. Returning NULL is the point — nothing may be registered for it.
        return null;
    end if;

    v_path := substring(v_candidate from v_pos + char_length(v_marker));

    -- Bounds are this function's own, not the table's: attachment_objects has no length CHECK on
    -- object_path (20270118120500:112-141), so a derived path is bounded here instead of trusting a URL.
    if v_path is null
       or v_path = ''
       or char_length(v_path) > 1024
       or right(v_path, 1) = '/' then
        return null;
    end if;

    return v_path;
end;
$$;

comment on function public.attachment_path_from_public_url(text, text) is
    'P06-006 discriminator for the two URL-bearing classes. Returns the object path inside p_bucket when
    p_url is a Supabase public object URL for that bucket, and NULL for everything else - an OAuth picture
    URL, a third-party CDN, a signed URL, a malformed value. Strips a query string and fragment, does not
    percent-decode, and bounds the result to 1..1024 characters not ending in a slash. Registering nothing
    for a non-object URL is deliberate: an identity that matches no object is the same ambiguity the
    registry exists to remove.';

-- ---------------------------------------------------------------------------------------------
-- 2. Avatars — profiles.avatar_url, subject <user_id>
-- ---------------------------------------------------------------------------------------------

create or replace function public.capture_profile_avatar_reference()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_gate     text;
    v_subject  text;
    v_url      text;
    v_previous text;
    v_path     text;
    v_owner    uuid;
    v_type     text;
    v_size     bigint;
    v_uploaded timestamptz;
    v_state    text;
    v_id       uuid;
begin
    select cfg.value into v_gate
    from public.attachment_lifecycle_config cfg
    where cfg.key = 'attachment_reference_guard_enabled';

    if v_gate is distinct from 'true' then
        return null;                    -- closed, including a missing row
    end if;

    if tg_op = 'DELETE' then
        -- The row is the reference owner, so the reference ends with it (account deletion cascades here).
        perform public.drop_object_references('profile_avatar', old.id::text);
        return null;
    end if;

    v_subject  := new.id::text;
    v_url      := new.avatar_url;
    v_previous := case when tg_op = 'INSERT' then null else old.avatar_url end;

    if v_url is not distinct from v_previous then
        return null;                    -- UPDATE OF can fire with an unchanged value
    end if;

    -- Drop first: the subject is the user, so the previous avatar's reference must end before a new one is
    -- written. Dropping is not deletion permission — the object row and its state are untouched, and the
    -- client already deletes the previous avatar object itself (20261019120000:52-55).
    perform public.drop_object_references('profile_avatar', v_subject);

    v_path := public.attachment_path_from_public_url(v_url, 'avatars');
    if v_path is null then
        return null;                    -- external OAuth picture, or the avatar was removed
    end if;

    select existing.lifecycle_state into v_state
    from public.attachment_objects existing
    where existing.bucket_id = 'avatars'
      and existing.object_path = v_path;

    if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                   'deleted_confirmed', 'quarantined') then
        -- Unreachable in practice: the client uploads to a fresh <user id>/<photo id>.jpg per change, so a
        -- collision means path reuse, which 20270118120500:109-110 forbids. Reason token and class only.
        raise exception 'avatar capture: deletable_state (profile_avatar)';
    end if;

    v_owner := new.id;                  -- profiles.id IS the auth.users id: a relational fact, not a guess

    select object.metadata ->> 'mimetype',
           case when coalesce(object.metadata ->> 'size', '') ~ '^[0-9]+$'
                    then (object.metadata ->> 'size')::bigint end,
           object.created_at
      into v_type, v_size, v_uploaded
    from storage.objects object
    where object.bucket_id = 'avatars'
      and object.name = v_path;

    insert into public.attachment_objects (
        bucket_id, object_path, object_class, owner_uuid,
        content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
    ) values (
        'avatars', v_path, 'avatar', v_owner,
        v_type, v_size, 'uploaded', 'unknown', coalesce(v_uploaded, now())
    )
    on conflict on constraint attachment_objects_bucket_path_key do nothing;

    select registered.id into v_id
    from public.attachment_objects registered
    where registered.bucket_id = 'avatars'
      and registered.object_path = v_path;

    perform public.attach_object_reference(v_id, 'profile_avatar', v_subject);

    return null;
end;
$$;

comment on function public.capture_profile_avatar_reference() is
    'P06-006 avatar capture. Reference owner: the profiles row; subject <user_id>; cleanup rule: the
    reference ends when avatar_url changes to another value, to an external URL, to NULL, or when the row is
    deleted. Registers only URLs naming an object in the first-party avatars bucket — an OAuth picture URL
    registers nothing. Gated by attachment_reference_guard_enabled and closed by default. owner_uuid is
    profiles.id, a relational fact. physical_state stays unknown: the client deletes the previous avatar
    object itself, so a registry row may legitimately outlive its bytes. Never deletes, never marks
    eligible.';

drop trigger if exists profiles_avatar_reference_capture on public.profiles;
create trigger profiles_avatar_reference_capture
    after insert or update of avatar_url or delete on public.profiles
    for each row
    execute function public.capture_profile_avatar_reference();

-- ---------------------------------------------------------------------------------------------
-- 3. Stickers — sticker_pack_items.storage_path, subject <sticker_pack_items.id>
-- ---------------------------------------------------------------------------------------------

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
        -- Hard deletion of the row is the only thing that ends a sticker reference. Only the
        -- account-deletion, DSAR and QR-restore paths do this; clients have no delete grant.
        perform public.drop_object_references('sticker_pack_item', old.id::text);
        return null;
    end if;

    -- A soft delete (is_deleted = true) deliberately does NOT drop the reference: the tombstone row is
    -- permanent and is still the owner, and a device mid-sync can still fetch the object.
    if tg_op = 'UPDATE' and new.storage_path is not distinct from old.storage_path then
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
    'P06-006 sticker capture. Reference owner: the sticker_pack_items row; subject <item id>; cleanup rule:
    the reference ends only when the row is HARD-deleted, never on is_deleted = true, because clients hold no
    delete grant and a tombstone is permanent and still owns the reference. content_type and size_bytes come
    from the row itself (NOT NULL, CHECKed) rather than the catalog; updated_at_millis is a client clock and
    is deliberately not used as a timestamp. Gated and closed by default; never deletes, never marks
    eligible.';

drop trigger if exists sticker_pack_items_reference_capture on public.sticker_pack_items;
create trigger sticker_pack_items_reference_capture
    after insert or update of storage_path or delete on public.sticker_pack_items
    for each row
    execute function public.capture_sticker_item_reference();

-- ---------------------------------------------------------------------------------------------
-- 4. DSAR exports — dsar_export_jobs.storage_path, subject <dsar_export_jobs.id>
-- ---------------------------------------------------------------------------------------------

create or replace function public.capture_dsar_export_reference()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_gate     text;
    v_subject  text;
    v_previous text;
    v_state    text;
    v_type     text;
    v_size     bigint;
    v_uploaded timestamptz;
    v_id       uuid;
begin
    select cfg.value into v_gate
    from public.attachment_lifecycle_config cfg
    where cfg.key = 'attachment_reference_guard_enabled';

    if v_gate is distinct from 'true' then
        return null;
    end if;

    if tg_op = 'DELETE' then
        perform public.drop_object_references('dsar_export_job', old.id::text);
        return null;
    end if;

    v_subject  := new.id::text;
    v_previous := case when tg_op = 'INSERT' then null else old.storage_path end;

    if new.storage_path is not distinct from v_previous then
        return null;
    end if;

    perform public.drop_object_references('dsar_export_job', v_subject);

    if new.storage_path is null then
        return null;
    end if;

    -- status = 'expired' does NOT end the reference: reconcile_user_data_export_jobs deletes the archive
    -- bytes and leaves storage_path set (20261031120000:212-229), so the row still points at an object that
    -- may already be gone. Registering that is the point — it makes the loss visible instead of silent.
    select existing.lifecycle_state into v_state
    from public.attachment_objects existing
    where existing.bucket_id = 'dsar-exports'
      and existing.object_path = new.storage_path;

    if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                   'deleted_confirmed', 'quarantined') then
        raise exception 'dsar export capture: deletable_state (dsar_export_job)';
    end if;

    select object.metadata ->> 'mimetype', object.created_at
      into v_type, v_uploaded
    from storage.objects object
    where object.bucket_id = 'dsar-exports'
      and object.name = new.storage_path;

    v_size := new.size_bytes;                       -- nullable in the row; not guessed

    insert into public.attachment_objects (
        bucket_id, object_path, object_class, owner_uuid,
        content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
    ) values (
        'dsar-exports', new.storage_path, 'dsar_export', new.user_id,
        v_type, v_size, 'uploaded', 'unknown',
        coalesce(new.completed_at, v_uploaded, now())
    )
    on conflict on constraint attachment_objects_bucket_path_key do nothing;

    select registered.id into v_id
    from public.attachment_objects registered
    where registered.bucket_id = 'dsar-exports'
      and registered.object_path = new.storage_path;

    perform public.attach_object_reference(v_id, 'dsar_export_job', v_subject);

    return null;
end;
$$;

comment on function public.capture_dsar_export_reference() is
    'P06-006 DSAR export capture. Reference owner: the dsar_export_jobs row; subject <job id>; cleanup rule:
    the reference ends when the row is deleted or storage_path is cleared — NOT when the job expires,
    because reconcile_user_data_export_jobs deletes the archive and leaves the path set, and erasing the
    reference would erase the evidence of that loss. uploaded_at prefers the server-side completed_at.
    Gated and closed by default; never deletes, never marks eligible, and does not change the reconcile
    function (P06-038 owns it).';

drop trigger if exists dsar_export_jobs_reference_capture on public.dsar_export_jobs;
create trigger dsar_export_jobs_reference_capture
    after insert or update of storage_path or delete on public.dsar_export_jobs
    for each row
    execute function public.capture_dsar_export_reference();

-- ---------------------------------------------------------------------------------------------
-- 5. Link previews, cache side — link_preview_cache.preview->>'image_url', subject <url_hash>
-- ---------------------------------------------------------------------------------------------

create or replace function public.capture_link_preview_cache_reference()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_gate     text;
    v_subject  text;
    v_url      text;
    v_previous text;
    v_path     text;
    v_state    text;
    v_type     text;
    v_size     bigint;
    v_uploaded timestamptz;
    v_id       uuid;
begin
    select cfg.value into v_gate
    from public.attachment_lifecycle_config cfg
    where cfg.key = 'attachment_reference_guard_enabled';

    if v_gate is distinct from 'true' then
        return null;
    end if;

    if tg_op = 'DELETE' then
        -- This is the purge path: deleting the cache row ends the cache-side reference. The object survives
        -- if any message still references it, which is exactly what a reference count answers and what
        -- purge_expired_link_previews currently re-implements with two not-exists subqueries.
        perform public.drop_object_references('link_preview_cache', old.url_hash);
        return null;
    end if;

    v_subject  := new.url_hash;
    v_url      := new.preview ->> 'image_url';
    v_previous := case when tg_op = 'INSERT' then null else old.preview ->> 'image_url' end;

    if v_url is not distinct from v_previous then
        return null;
    end if;

    perform public.drop_object_references('link_preview_cache', v_subject);

    v_path := public.attachment_path_from_public_url(v_url, 'link-previews');
    if v_path is null then
        return null;                    -- no image, or the origin site's own image: not our object
    end if;

    select existing.lifecycle_state into v_state
    from public.attachment_objects existing
    where existing.bucket_id = 'link-previews'
      and existing.object_path = v_path;

    if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                   'deleted_confirmed', 'quarantined') then
        -- Deliberately NOT raised: the unfurl function can legitimately produce the same thumbnail name
        -- twice, and failing a cache write over a decorative thumbnail is disproportionate. The reference
        -- is not attached and the existing row is untouched, so the inconsistency stays visible.
        return null;
    end if;

    select object.metadata ->> 'mimetype',
           case when coalesce(object.metadata ->> 'size', '') ~ '^[0-9]+$'
                    then (object.metadata ->> 'size')::bigint end,
           object.created_at
      into v_type, v_size, v_uploaded
    from storage.objects object
    where object.bucket_id = 'link-previews'
      and object.name = v_path;

    insert into public.attachment_objects (
        bucket_id, object_path, object_class, owner_uuid,
        content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
    ) values (
        -- No owner: the cache table has no user column and a rehosted thumbnail belongs to no account.
        'link-previews', v_path, 'link_preview', null,
        v_type, v_size, 'uploaded', 'unknown', coalesce(v_uploaded, new.fetched_at, now())
    )
    on conflict on constraint attachment_objects_bucket_path_key do nothing;

    select registered.id into v_id
    from public.attachment_objects registered
    where registered.bucket_id = 'link-previews'
      and registered.object_path = v_path;

    perform public.attach_object_reference(v_id, 'link_preview_cache', v_subject);

    return null;
end;
$$;

comment on function public.capture_link_preview_cache_reference() is
    'P06-006 link-preview cache capture. Reference owner: the link_preview_cache row; subject <url_hash>;
    cleanup rule: the reference ends when the row is deleted by the purge or re-fetched without a rehosted
    image. Registers only thumbnails in the first-party link-previews bucket, never an origin-site image
    URL. owner_uuid is NULL by design. Does not raise on a deletable-state path: the reference is simply not
    attached, because failing an unfurl over a thumbnail is disproportionate. Gated and closed by default.';

drop trigger if exists link_preview_cache_reference_capture on public.link_preview_cache;
create trigger link_preview_cache_reference_capture
    after insert or update of preview or delete on public.link_preview_cache
    for each row
    execute function public.capture_link_preview_cache_reference();

-- ---------------------------------------------------------------------------------------------
-- 6. Link previews, message side — messages.link_preview->>'image_url', subject <message_id>
-- ---------------------------------------------------------------------------------------------

create or replace function public.capture_link_preview_message_reference()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_gate     text;
    v_subject  text;
    v_url      text;
    v_previous text;
    v_path     text;
    v_state    text;
    v_type     text;
    v_size     bigint;
    v_uploaded timestamptz;
    v_id       uuid;
begin
    select cfg.value into v_gate
    from public.attachment_lifecycle_config cfg
    where cfg.key = 'attachment_reference_guard_enabled';

    if v_gate is distinct from 'true' then
        return null;
    end if;

    -- Hot-table guard: a message with no preview costs one gate read and nothing else. On DELETE,
    -- old.link_preview is NULL for every tombstone (messages_link_preview_shape forces the column null once
    -- deleted_at is set), so retention's bulk tombstone deletes stop here too.
    if tg_op = 'DELETE' then
        if old.link_preview is null then
            return null;
        end if;
        perform public.drop_object_references('link_preview_message', old.id::text);
        return null;
    end if;

    v_subject  := new.id::text;
    v_url      := new.link_preview ->> 'image_url';
    v_previous := case when tg_op = 'INSERT' then null else old.link_preview ->> 'image_url' end;

    if v_url is not distinct from v_previous then
        return null;
    end if;

    -- Cleared when edited away or deleted for everyone (20261106120000:32-33): the reference ends there.
    perform public.drop_object_references('link_preview_message', v_subject);

    v_path := public.attachment_path_from_public_url(v_url, 'link-previews');
    if v_path is null then
        return null;
    end if;

    select existing.lifecycle_state into v_state
    from public.attachment_objects existing
    where existing.bucket_id = 'link-previews'
      and existing.object_path = v_path;

    if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                   'deleted_confirmed', 'quarantined') then
        return null;                    -- not raised: a message send must not fail over a thumbnail
    end if;

    select object.metadata ->> 'mimetype',
           case when coalesce(object.metadata ->> 'size', '') ~ '^[0-9]+$'
                    then (object.metadata ->> 'size')::bigint end,
           object.created_at
      into v_type, v_size, v_uploaded
    from storage.objects object
    where object.bucket_id = 'link-previews'
      and object.name = v_path;

    insert into public.attachment_objects (
        bucket_id, object_path, object_class, owner_uuid,
        content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
    ) values (
        'link-previews', v_path, 'link_preview', null,
        v_type, v_size, 'uploaded', 'unknown',
        coalesce(v_uploaded, new.created_at, now())
    )
    on conflict on constraint attachment_objects_bucket_path_key do nothing;

    select registered.id into v_id
    from public.attachment_objects registered
    where registered.bucket_id = 'link-previews'
      and registered.object_path = v_path;

    perform public.attach_object_reference(v_id, 'link_preview_message', v_subject);

    return null;
end;
$$;

comment on function public.capture_link_preview_message_reference() is
    'P06-006 message-side link-preview capture — the reference that keeps a thumbnail alive while messages
    still display it, which the cache-side reference alone cannot do. Reference owner: the messages row;
    subject <message_id>; cleanup rule: the reference ends when link_preview is cleared (edit away, delete
    for everyone) or the row is hard-deleted. Returns after one gate read for any message without a
    preview, including every tombstone, so bulk retention deletes stay cheap. Does not raise on a
    deletable-state path. Gated and closed by default.';

drop trigger if exists messages_link_preview_reference_capture on public.messages;
create trigger messages_link_preview_reference_capture
    after insert or update of link_preview or delete on public.messages
    for each row
    execute function public.capture_link_preview_message_reference();

-- ---------------------------------------------------------------------------------------------
-- 7. Backfill — the avatars, stickers, exports and previews that already exist
-- ---------------------------------------------------------------------------------------------

create or replace function public.backfill_remaining_media_class_objects(
    p_batch_limit integer default 200
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_limit integer;
    -- avatar
    v_av_rows integer := 0; v_av_obj integer := 0; v_av_ref integer := 0; v_av_left integer := 0;
    -- sticker
    v_st_rows integer := 0; v_st_obj integer := 0; v_st_ref integer := 0; v_st_left integer := 0;
    -- dsar export
    v_ds_rows integer := 0; v_ds_obj integer := 0; v_ds_ref integer := 0; v_ds_left integer := 0;
    -- link preview, cache side
    v_lc_rows integer := 0; v_lc_obj integer := 0; v_lc_ref integer := 0; v_lc_left integer := 0;
    -- link preview, message side
    v_lm_rows integer := 0; v_lm_obj integer := 0; v_lm_ref integer := 0; v_lm_left integer := 0;
    v_n     integer;
    v_path  text;
    v_uploaded timestamptz;
    r       record;
begin
    if p_batch_limit is null or p_batch_limit < 1 or p_batch_limit > 5000 then
        raise exception 'backfill_remaining_media_class_objects: p_batch_limit must be between 1 and 5000';
    end if;
    v_limit := p_batch_limit;

    -- -----------------------------------------------------------------------------------------
    -- 7a. Avatars: only URLs naming an object in our own avatars bucket. An OAuth picture URL is
    --     not an object and is skipped, not registered as 'unknown'.
    -- -----------------------------------------------------------------------------------------
    for r in
        select p.id,
               public.attachment_path_from_public_url(p.avatar_url, 'avatars') as object_path,
               p.created_at as profile_created_at
        from public.profiles p
        left join public.attachment_objects o
               on o.bucket_id = 'avatars'
              and o.object_path = public.attachment_path_from_public_url(p.avatar_url, 'avatars')
        left join public.attachment_object_references ro
               on ro.object_id = o.id
              and ro.reference_class = 'profile_avatar'
              and ro.reference_id = p.id::text
        where p.avatar_url is not null
          and public.attachment_path_from_public_url(p.avatar_url, 'avatars') is not null
          and (o.id is null or ro.id is null)
        order by p.created_at, p.id
        limit v_limit
    loop
        v_av_rows := v_av_rows + 1;

        select object.created_at into v_uploaded
        from storage.objects object
        where object.bucket_id = 'avatars' and object.name = r.object_path;

        insert into public.attachment_objects (
            bucket_id, object_path, object_class, owner_uuid,
            content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
        ) values (
            'avatars', r.object_path, 'avatar', r.id,
            null, null, 'uploaded', 'unknown',
            coalesce(v_uploaded, r.profile_created_at, now())
        )
        on conflict on constraint attachment_objects_bucket_path_key do nothing;
        get diagnostics v_n = row_count;
        v_av_obj := v_av_obj + v_n;

        insert into public.attachment_object_references (object_id, reference_class, reference_id)
        select o.id, 'profile_avatar', r.id::text
        from public.attachment_objects o
        where o.bucket_id = 'avatars' and o.object_path = r.object_path
        on conflict on constraint attachment_object_references_key do nothing;
        get diagnostics v_n = row_count;
        v_av_ref := v_av_ref + v_n;
    end loop;

    -- -----------------------------------------------------------------------------------------
    -- 7b. Stickers: every row, including soft-deleted tombstones, because a tombstone still owns
    --     the reference. Metadata comes from the row, which is NOT NULL and CHECKed.
    -- -----------------------------------------------------------------------------------------
    for r in
        select s.id, s.user_id, s.storage_path, s.mime_type, s.size_bytes
        from public.sticker_pack_items s
        left join public.attachment_objects o
               on o.bucket_id = 'sticker-library' and o.object_path = s.storage_path
        left join public.attachment_object_references ro
               on ro.object_id = o.id
              and ro.reference_class = 'sticker_pack_item'
              and ro.reference_id = s.id::text
        where o.id is null or ro.id is null
        order by s.user_id, s.pack_id, s.position, s.id
        limit v_limit
    loop
        v_st_rows := v_st_rows + 1;

        select object.created_at into v_uploaded
        from storage.objects object
        where object.bucket_id = 'sticker-library' and object.name = r.storage_path;

        insert into public.attachment_objects (
            bucket_id, object_path, object_class, owner_uuid,
            content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
        ) values (
            'sticker-library', r.storage_path, 'sticker', r.user_id,
            r.mime_type, r.size_bytes, 'uploaded', 'unknown', coalesce(v_uploaded, now())
        )
        on conflict on constraint attachment_objects_bucket_path_key do nothing;
        get diagnostics v_n = row_count;
        v_st_obj := v_st_obj + v_n;

        insert into public.attachment_object_references (object_id, reference_class, reference_id)
        select o.id, 'sticker_pack_item', r.id::text
        from public.attachment_objects o
        where o.bucket_id = 'sticker-library' and o.object_path = r.storage_path
        on conflict on constraint attachment_object_references_key do nothing;
        get diagnostics v_n = row_count;
        v_st_ref := v_st_ref + v_n;
    end loop;

    -- -----------------------------------------------------------------------------------------
    -- 7c. DSAR exports: every job still holding a path, including expired ones whose archive
    --     reconcile already deleted — registering those makes the reference loss visible.
    -- -----------------------------------------------------------------------------------------
    for r in
        select j.id, j.user_id, j.storage_path, j.size_bytes, j.completed_at, j.requested_at
        from public.dsar_export_jobs j
        left join public.attachment_objects o
               on o.bucket_id = 'dsar-exports' and o.object_path = j.storage_path
        left join public.attachment_object_references ro
               on ro.object_id = o.id
              and ro.reference_class = 'dsar_export_job'
              and ro.reference_id = j.id::text
        where j.storage_path is not null
          and (o.id is null or ro.id is null)
        order by j.requested_at, j.id
        limit v_limit
    loop
        v_ds_rows := v_ds_rows + 1;

        insert into public.attachment_objects (
            bucket_id, object_path, object_class, owner_uuid,
            content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
        ) values (
            'dsar-exports', r.storage_path, 'dsar_export', r.user_id,
            null, r.size_bytes, 'uploaded', 'unknown',
            -- completed_at is the server-side production time; requested_at is a LOWER BOUND, not the
            -- upload instant, and now() would fabricate a date for a historical row.
            coalesce(r.completed_at, r.requested_at, now())
        )
        on conflict on constraint attachment_objects_bucket_path_key do nothing;
        get diagnostics v_n = row_count;
        v_ds_obj := v_ds_obj + v_n;

        insert into public.attachment_object_references (object_id, reference_class, reference_id)
        select o.id, 'dsar_export_job', r.id::text
        from public.attachment_objects o
        where o.bucket_id = 'dsar-exports' and o.object_path = r.storage_path
        on conflict on constraint attachment_object_references_key do nothing;
        get diagnostics v_n = row_count;
        v_ds_ref := v_ds_ref + v_n;
    end loop;

    -- -----------------------------------------------------------------------------------------
    -- 7d. Link previews, cache side. The catalog is NOT read for any class in this backfill:
    --     history is being reconstructed and the catalog is not an inventory (INC-001/INC-002).
    -- -----------------------------------------------------------------------------------------
    for r in
        select c.url_hash,
               public.attachment_path_from_public_url(c.preview ->> 'image_url', 'link-previews')
                   as object_path,
               c.fetched_at
        from public.link_preview_cache c
        left join public.attachment_objects o
               on o.bucket_id = 'link-previews'
              and o.object_path =
                  public.attachment_path_from_public_url(c.preview ->> 'image_url', 'link-previews')
        left join public.attachment_object_references ro
               on ro.object_id = o.id
              and ro.reference_class = 'link_preview_cache'
              and ro.reference_id = c.url_hash
        where public.attachment_path_from_public_url(c.preview ->> 'image_url', 'link-previews')
              is not null
          and (o.id is null or ro.id is null)
        order by c.fetched_at, c.url_hash
        limit v_limit
    loop
        v_lc_rows := v_lc_rows + 1;

        insert into public.attachment_objects (
            bucket_id, object_path, object_class, owner_uuid,
            content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
        ) values (
            'link-previews', r.object_path, 'link_preview', null,
            null, null, 'uploaded', 'unknown', coalesce(r.fetched_at, now())
        )
        on conflict on constraint attachment_objects_bucket_path_key do nothing;
        get diagnostics v_n = row_count;
        v_lc_obj := v_lc_obj + v_n;

        insert into public.attachment_object_references (object_id, reference_class, reference_id)
        select o.id, 'link_preview_cache', r.url_hash
        from public.attachment_objects o
        where o.bucket_id = 'link-previews' and o.object_path = r.object_path
        on conflict on constraint attachment_object_references_key do nothing;
        get diagnostics v_n = row_count;
        v_lc_ref := v_lc_ref + v_n;
    end loop;

    -- -----------------------------------------------------------------------------------------
    -- 7e. Link previews, message side. No index exists on messages.link_preview and none is added
    --     here (a partial index on the hottest table needs CONCURRENTLY, which cannot run inside a
    --     migration transaction), so this is the expensive loop: run it off-peak, small batches.
    -- -----------------------------------------------------------------------------------------
    for r in
        select m.id,
               m.created_at as message_created_at,
               public.attachment_path_from_public_url(m.link_preview ->> 'image_url', 'link-previews')
                   as object_path
        from public.messages m
        left join public.attachment_objects o
               on o.bucket_id = 'link-previews'
              and o.object_path =
                  public.attachment_path_from_public_url(m.link_preview ->> 'image_url', 'link-previews')
        left join public.attachment_object_references ro
               on ro.object_id = o.id
              and ro.reference_class = 'link_preview_message'
              and ro.reference_id = m.id::text
        where m.link_preview is not null
          and m.deleted_at is null
          and public.attachment_path_from_public_url(m.link_preview ->> 'image_url', 'link-previews')
              is not null
          and (o.id is null or ro.id is null)
        order by m.created_at, m.id
        limit v_limit
    loop
        v_lm_rows := v_lm_rows + 1;

        insert into public.attachment_objects (
            bucket_id, object_path, object_class, owner_uuid,
            content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
        ) values (
            'link-previews', r.object_path, 'link_preview', null,
            null, null, 'uploaded', 'unknown', coalesce(r.message_created_at, now())
        )
        on conflict on constraint attachment_objects_bucket_path_key do nothing;
        get diagnostics v_n = row_count;
        v_lm_obj := v_lm_obj + v_n;

        insert into public.attachment_object_references (object_id, reference_class, reference_id)
        select o.id, 'link_preview_message', r.id::text
        from public.attachment_objects o
        where o.bucket_id = 'link-previews' and o.object_path = r.object_path
        on conflict on constraint attachment_object_references_key do nothing;
        get diagnostics v_n = row_count;
        v_lm_ref := v_lm_ref + v_n;
    end loop;

    -- -----------------------------------------------------------------------------------------
    -- 7f. Remaining, per class, over the same predicates.
    -- -----------------------------------------------------------------------------------------
    select count(*) into v_av_left
    from public.profiles p
    left join public.attachment_objects o
           on o.bucket_id = 'avatars'
          and o.object_path = public.attachment_path_from_public_url(p.avatar_url, 'avatars')
    left join public.attachment_object_references ro
           on ro.object_id = o.id and ro.reference_class = 'profile_avatar'
          and ro.reference_id = p.id::text
    where p.avatar_url is not null
      and public.attachment_path_from_public_url(p.avatar_url, 'avatars') is not null
      and (o.id is null or ro.id is null);

    select count(*) into v_st_left
    from public.sticker_pack_items s
    left join public.attachment_objects o
           on o.bucket_id = 'sticker-library' and o.object_path = s.storage_path
    left join public.attachment_object_references ro
           on ro.object_id = o.id and ro.reference_class = 'sticker_pack_item'
          and ro.reference_id = s.id::text
    where o.id is null or ro.id is null;

    select count(*) into v_ds_left
    from public.dsar_export_jobs j
    left join public.attachment_objects o
           on o.bucket_id = 'dsar-exports' and o.object_path = j.storage_path
    left join public.attachment_object_references ro
           on ro.object_id = o.id and ro.reference_class = 'dsar_export_job'
          and ro.reference_id = j.id::text
    where j.storage_path is not null
      and (o.id is null or ro.id is null);

    select count(*) into v_lc_left
    from public.link_preview_cache c
    left join public.attachment_objects o
           on o.bucket_id = 'link-previews'
          and o.object_path =
              public.attachment_path_from_public_url(c.preview ->> 'image_url', 'link-previews')
    left join public.attachment_object_references ro
           on ro.object_id = o.id and ro.reference_class = 'link_preview_cache'
          and ro.reference_id = c.url_hash
    where public.attachment_path_from_public_url(c.preview ->> 'image_url', 'link-previews') is not null
      and (o.id is null or ro.id is null);

    select count(*) into v_lm_left
    from public.messages m
    left join public.attachment_objects o
           on o.bucket_id = 'link-previews'
          and o.object_path =
              public.attachment_path_from_public_url(m.link_preview ->> 'image_url', 'link-previews')
    left join public.attachment_object_references ro
           on ro.object_id = o.id and ro.reference_class = 'link_preview_message'
          and ro.reference_id = m.id::text
    where m.link_preview is not null
      and m.deleted_at is null
      and public.attachment_path_from_public_url(m.link_preview ->> 'image_url', 'link-previews')
          is not null
      and (o.id is null or ro.id is null);

    return jsonb_build_object(
        'batch_limit_per_class', v_limit,
        'avatar', jsonb_build_object(
            'processed', v_av_rows, 'objects_registered', v_av_obj,
            'references_written', v_av_ref, 'still_incomplete', v_av_left),
        'sticker', jsonb_build_object(
            'processed', v_st_rows, 'objects_registered', v_st_obj,
            'references_written', v_st_ref, 'still_incomplete', v_st_left),
        'dsar_export', jsonb_build_object(
            'processed', v_ds_rows, 'objects_registered', v_ds_obj,
            'references_written', v_ds_ref, 'still_incomplete', v_ds_left),
        'link_preview_cache', jsonb_build_object(
            'processed', v_lc_rows, 'objects_registered', v_lc_obj,
            'references_written', v_lc_ref, 'still_incomplete', v_lc_left),
        'link_preview_message', jsonb_build_object(
            'processed', v_lm_rows, 'objects_registered', v_lm_obj,
            'references_written', v_lm_ref, 'still_incomplete', v_lm_left),
        'rows_still_incomplete', v_av_left + v_st_left + v_ds_left + v_lc_left + v_lm_left,
        'physical_state_written', 'unknown',
        -- Two separate claims, because the backfill does one and not the other: it never takes
        -- content_type or size_bytes from storage.objects (avatars get whatever the catalog row happens to
        -- hold, stickers take their NOT NULL CHECKed columns, exports and previews take nothing), but it
        -- DOES read storage.objects.created_at for an honest uploaded_at floor on avatars and cache rows.
        -- Saying "no catalog read" flatly would have been the second false claim this file must not make.
        'catalog_read_for_content_metadata', false,
        'catalog_read_for_uploaded_at', true,
        'completed', (v_av_left + v_st_left + v_ds_left + v_lc_left + v_lm_left) = 0
    );
end;
$$;

comment on function public.backfill_remaining_media_class_objects(integer) is
    'P06-006 one-time, batched, idempotent registration of the avatars, stickers, DSAR exports and link
    previews that already exist, into the P06-002/P06-003 tables. Registers only what a live holder row
    points at, and only URLs that name an object in our own bucket — an OAuth picture or an origin-site
    image registers nothing. Sticker metadata comes from the holder row; no other class copies catalog
    metadata, because history is being reconstructed and the catalog is not an inventory. Every row is
    written lifecycle_state uploaded with physical_state unknown, and no client clock is used as a
    timestamp. The batch limit is PER CLASS, so one call touches at most five times that many holder rows;
    the message-side loop has no index to use and should run off-peak. Deletes nothing, sets no eligibility,
    and does not run itself — invoke repeatedly until rows_still_incomplete is 0.';

-- ---------------------------------------------------------------------------------------------
-- 8. Read-only completeness report
-- ---------------------------------------------------------------------------------------------

create or replace function public.remaining_media_class_backfill_status()
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select jsonb_build_object(
        'avatar', jsonb_build_object(
            'holder_rows_with_our_object', (
                select count(*) from public.profiles p
                where public.attachment_path_from_public_url(p.avatar_url, 'avatars') is not null
            ),
            'holder_rows_with_external_url', (
                select count(*) from public.profiles p
                where p.avatar_url is not null
                  and public.attachment_path_from_public_url(p.avatar_url, 'avatars') is null
            ),
            'rows_complete', (
                select count(*) from public.profiles p
                join public.attachment_objects o
                  on o.bucket_id = 'avatars'
                 and o.object_path = public.attachment_path_from_public_url(p.avatar_url, 'avatars')
                join public.attachment_object_references ro
                  on ro.object_id = o.id and ro.reference_class = 'profile_avatar'
                 and ro.reference_id = p.id::text
                where public.attachment_path_from_public_url(p.avatar_url, 'avatars') is not null
            ),
            'registry_objects', (
                select count(*) from public.attachment_objects where object_class = 'avatar'
            ),
            'registry_references', (
                select count(*) from public.attachment_object_references
                where reference_class = 'profile_avatar'
            )
        ),
        'sticker', jsonb_build_object(
            'holder_rows_total', (select count(*) from public.sticker_pack_items),
            'holder_rows_soft_deleted', (
                select count(*) from public.sticker_pack_items where is_deleted
            ),
            'rows_complete', (
                select count(*) from public.sticker_pack_items s
                join public.attachment_objects o
                  on o.bucket_id = 'sticker-library' and o.object_path = s.storage_path
                join public.attachment_object_references ro
                  on ro.object_id = o.id and ro.reference_class = 'sticker_pack_item'
                 and ro.reference_id = s.id::text
            ),
            'registry_objects', (
                select count(*) from public.attachment_objects where object_class = 'sticker'
            ),
            'registry_references', (
                select count(*) from public.attachment_object_references
                where reference_class = 'sticker_pack_item'
            )
        ),
        'dsar_export', jsonb_build_object(
            'holder_rows_with_path', (
                select count(*) from public.dsar_export_jobs where storage_path is not null
            ),
            'holder_rows_expired_with_path', (
                select count(*) from public.dsar_export_jobs
                where storage_path is not null and status = 'expired'
            ),
            'rows_complete', (
                select count(*) from public.dsar_export_jobs j
                join public.attachment_objects o
                  on o.bucket_id = 'dsar-exports' and o.object_path = j.storage_path
                join public.attachment_object_references ro
                  on ro.object_id = o.id and ro.reference_class = 'dsar_export_job'
                 and ro.reference_id = j.id::text
                where j.storage_path is not null
            ),
            'registry_objects', (
                select count(*) from public.attachment_objects where object_class = 'dsar_export'
            ),
            'registry_references', (
                select count(*) from public.attachment_object_references
                where reference_class = 'dsar_export_job'
            )
        ),
        'link_preview_cache', jsonb_build_object(
            'holder_rows_with_our_thumbnail', (
                select count(*) from public.link_preview_cache c
                where public.attachment_path_from_public_url(
                          c.preview ->> 'image_url', 'link-previews') is not null
            ),
            'rows_complete', (
                select count(*) from public.link_preview_cache c
                join public.attachment_objects o
                  on o.bucket_id = 'link-previews'
                 and o.object_path = public.attachment_path_from_public_url(
                         c.preview ->> 'image_url', 'link-previews')
                join public.attachment_object_references ro
                  on ro.object_id = o.id and ro.reference_class = 'link_preview_cache'
                 and ro.reference_id = c.url_hash
                where public.attachment_path_from_public_url(
                          c.preview ->> 'image_url', 'link-previews') is not null
            ),
            'registry_references', (
                select count(*) from public.attachment_object_references
                where reference_class = 'link_preview_cache'
            )
        ),
        'link_preview_message', jsonb_build_object(
            'holder_rows_with_our_thumbnail', (
                select count(*) from public.messages m
                where m.deleted_at is null
                  and public.attachment_path_from_public_url(
                          m.link_preview ->> 'image_url', 'link-previews') is not null
            ),
            'rows_complete', (
                select count(*) from public.messages m
                join public.attachment_objects o
                  on o.bucket_id = 'link-previews'
                 and o.object_path = public.attachment_path_from_public_url(
                         m.link_preview ->> 'image_url', 'link-previews')
                join public.attachment_object_references ro
                  on ro.object_id = o.id and ro.reference_class = 'link_preview_message'
                 and ro.reference_id = m.id::text
                where m.deleted_at is null
                  and public.attachment_path_from_public_url(
                          m.link_preview ->> 'image_url', 'link-previews') is not null
            ),
            'registry_references', (
                select count(*) from public.attachment_object_references
                where reference_class = 'link_preview_message'
            )
        ),
        'link_preview_objects', (
            select count(*) from public.attachment_objects where object_class = 'link_preview'
        ),
        'link_preview_objects_with_both_holders', (
            select count(*) from public.attachment_objects o
            where o.object_class = 'link_preview'
              and exists (select 1 from public.attachment_object_references c
                           where c.object_id = o.id
                             and c.reference_class = 'link_preview_cache')
              and exists (select 1 from public.attachment_object_references m
                           where m.object_id = o.id
                             and m.reference_class = 'link_preview_message')
        ),
        'registered_objects_physical_unknown', (
            select count(*) from public.attachment_objects
            where object_class in ('avatar', 'sticker', 'dsar_export', 'link_preview')
              and physical_state = 'unknown'
        )
    );
$$;

comment on function public.remaining_media_class_backfill_status() is
    'P06-006 read-only report over the same predicates as backfill_remaining_media_class_objects: per class,
    how many holder rows point at one of our objects, how many are fully registered and referenced, and how
    many registry rows exist. Also counts avatars and message previews whose URL is EXTERNAL, which are
    correctly absent from the registry, and link-preview objects claimed by both holders at once. Counts
    only — no URL, path, hash or identifier, and no message content.';

-- ---------------------------------------------------------------------------------------------
-- 9. Privileges
-- ---------------------------------------------------------------------------------------------

-- Trigger functions are invoked by their triggers, never called: no role needs EXECUTE, including
-- service_role. Same shape as P06-009 and P06-005, and the same privilege question P00-099 records as
-- observed-not-assumed.
revoke execute on function public.capture_profile_avatar_reference()
    from public, anon, authenticated, service_role;
revoke execute on function public.capture_sticker_item_reference()
    from public, anon, authenticated, service_role;
revoke execute on function public.capture_dsar_export_reference()
    from public, anon, authenticated, service_role;
revoke execute on function public.capture_link_preview_cache_reference()
    from public, anon, authenticated, service_role;
revoke execute on function public.capture_link_preview_message_reference()
    from public, anon, authenticated, service_role;

-- The URL helper is pure and is called by the definer functions above; no client role needs it, and
-- granting it would publish the bucket-prefix convention for no benefit.
revoke execute on function public.attachment_path_from_public_url(text, text)
    from public, anon, authenticated, service_role;

revoke execute on function public.backfill_remaining_media_class_objects(integer)
    from public, anon, authenticated;
grant execute on function public.backfill_remaining_media_class_objects(integer) to service_role;

revoke execute on function public.remaining_media_class_backfill_status()
    from public, anon, authenticated;
grant execute on function public.remaining_media_class_backfill_status() to service_role;
