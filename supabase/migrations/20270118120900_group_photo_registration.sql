-- Copyright MetoChat contributors.
-- P06-005: register `conversations.group_photo_path` objects explicitly.
--
-- WHY
--   The retention sweep deletes `chat-media` objects that no protected predicate claims. That predicate
--   (`public.retention_run()`, `20261108120000_retention_job.sql:165-177`, step 3c) consults exactly two
--   tables — `message_attachments` (`storage_path` or `thumbnail_path`) and `sticker_pack_items`
--   (`storage_path`). It never consults `conversations.group_photo_path`, and a group photo is never
--   written into `message_attachments`: the client uploads to
--   `<conversation_id>/<user_id>/<photo_id>/group-photo.jpg` and then calls `public.set_group_photo`, which
--   updates the conversation row and nothing else
--   (`core/data/.../group/OfflineFirstGroupRepository.kt:237`, `20261015120800_group_photos_and_membership_events.sql:7-69`).
--   So a group photo's survival has never depended on anything of its own; it depended on a predicate that
--   cannot see it. INC-001 §2.6 is the observed result: one conversation row still pointed at a group photo
--   whose object was already gone from `storage.objects` — reference loss, not orphan cleanup.
--   ADR 0070's answer is that lifetime comes from a registry identity plus explicit references, which is
--   what this file adds for this one class.
--
-- SCOPE — GROUP PHOTOS ONLY
--   `conversations.group_photo_path` in the `chat-media` bucket. Message attachments are P06-004/P06-009,
--   avatars, stickers, exports and link previews are P06-006. Nothing here decides anything about them.
--
-- WHAT THIS DOES
--   1. `public.capture_group_photo_reference()` plus one trigger on `public.conversations`
--      (`AFTER INSERT OR UPDATE OF group_photo_path`): when a group's photo changes, the previous photo's
--      reference is dropped and the new photo is registered and referenced **in the same transaction**, so
--      the conversation row and its registry representation commit together or not at all.
--   2. `public.backfill_group_photo_objects(p_batch_limit)`: an idempotent, batched, resumable registration
--      of the group photos that already exist, returning counts and how many rows are still incomplete.
--   3. `public.group_photo_backfill_status()`: a read-only completeness report over the same predicate, so
--      "are the existing group photos registered?" is a query rather than an assumption.
--
-- GATED BY THE SAME KEY AS P06-009, AND WHY
--   The trigger does nothing unless `attachment_lifecycle_config.attachment_reference_guard_enabled` is
--   exactly `'true'`; a missing row is also closed. One switch for the whole capture mechanism is easier to
--   reason about than two, and `attachment_lifecycle_config`'s key CHECK (in `20270118120700`) admits only
--   that one key — adding a second would mean dropping and re-adding a constraint on a table another
--   migration created, for no gain the owner asked for. Consequence, stated plainly: **with the gate closed
--   this file changes no behaviour at all**, and P06-005's acceptance is not met until the gate is opened
--   after isolated-environment verification. The two backfill/status functions are NOT gated — they are
--   called explicitly by an operator, never by this file.
--
-- WHY THE OBJECT ROW IS CREATED `'uploaded'` AND NOT THROUGH `register_attachment_object`
--   P06-009's primitive always creates `'reserved'`, deliberately, so that it cannot pre-empt P06-008
--   (which owns `reserved` -> `uploaded`). Reusing it here would leave every group photo in `'reserved'`,
--   which is the state P06-007's reservation-expiry logic is meant to sweep: a live, displayed group photo
--   would sit in the same state as an abandoned upload. That is a worse failure than the one being fixed.
--   `'uploaded'` is founded instead: `set_group_photo` refuses unless the catalog holds an object owned by
--   the caller whose `metadata.mimetype` is `image/%` and whose size is 1..52428800
--   (`20261015120800:48-63`), so at capture time the object demonstrably existed. This does not pre-empt
--   P06-008 either: P06-008 owns **transitions of existing rows**, and a row created from direct evidence
--   is the same choice P06-004's backfill made for message attachments. An existing `'reserved'` row is
--   left `'reserved'` here — this file never transitions a state it did not create.
--
-- WHY THE TRIGGER READS `storage.objects` AND THE BACKFILL DOES NOT
--   The trigger copies `metadata.mimetype`, `metadata.size` and `created_at` from the catalog row for the
--   photo `set_group_photo` validated microseconds earlier — one lookup on `(bucket_id, name)`, the same
--   read that function already performs (`20261015120800:48-51`), and `created_at` is the upload instant,
--   which the interim journal also reads (`20270118120400:112`). Absence yields NULLs; the read never
--   raises and never implies the bytes exist.
--   The backfill deliberately does not read the catalog at all. It reconstructs history, and per
--   INC-001/INC-002 the catalog is not an inventory: the one group photo known to exist in production has
--   **no** catalog row, so a catalog-reading backfill would return NULLs anyway while implying it had
--   checked. Its `content_type`/`size_bytes` stay NULL and its `uploaded_at` is a bound, not an instant.
--   In both paths `physical_state` is written `'unknown'`: only a Storage API result may advance it, and
--   nothing in this file makes one.
--
-- WHAT IS ASSERTED, AND WHAT IS DELIBERATELY NOT
--   * `object_class = 'group_photo'`, `reference_class = 'conversation_group_photo'`, subject
--     `<conversation_id>` — both values already exist in the P06-002/P06-003 CHECK lists, and the subject
--     format is the one `20270118120600:100` documents for this class. Nothing is invented.
--   * `owner_uuid` is derived from the **path**, not from the catalog and not from the session:
--     `set_group_photo` requires the path to begin `<conversation_id>/<caller>/` AND the catalog row's
--     `owner_id` to equal the caller, so segment 2 is the uploader by construction. The three flows that
--     clear group photos derive the same fact the same way (`(storage.foldername(path))[2] = me::text`,
--     `20261030120000:425-430`, `20261031120000:575-580`, `20270118120000:269-274`). A segment that is not
--     a uuid yields NULL rather than an exception.
--   * `physical_state = 'unknown'` always. A catalog row is not proof of bytes.
--   * Capture path `uploaded_at = coalesce(storage.objects.created_at, now())`: the catalog's creation time
--     when present, otherwise the moment `set_group_photo` validated the object — a live observation bounded
--     by seconds. Backfill path `uploaded_at = conversations.created_at`: a **lower bound** (a photo can only
--     be set after its conversation exists) and explicitly not the upload instant, which is recorded nowhere
--     relationally. It is not `now()`, which would fabricate a date for a historical row.
--
-- THE OLD PHOTO: DROPPING A REFERENCE IS NOT DELETION PERMISSION
--   When a photo is replaced or cleared, this file drops the `conversation_group_photo` reference for that
--   conversation and stops. The registry row survives (no role holds `delete` on `attachment_objects`, per
--   P06-002), its `lifecycle_state` is untouched, and nothing here marks it eligible, queues it or removes
--   a byte. An object left with zero references is a **candidate for a later reviewed decision**, not a
--   deletion. Three deployed flows clear the path — group photo removal
--   (`20261020120000_group_photo_removal.sql:41`) and the account-deletion/DSAR paths that clear photos
--   pointing into the deleting user's folder — and in each the reference genuinely ends, which is a fact
--   this file records rather than a judgement it makes. Because only this class+subject is dropped, an
--   object that is also referenced by another class keeps that reference: that is P06-003's whole point.
--   The drop happens **before** the new attach, necessarily: old and new share one subject
--   (`<conversation_id>`), so dropping afterwards would remove the reference just written.
--
-- WHAT THIS DOES NOT DO
--   * No eligibility rule, queue, lease, worker, Storage API call, deletion, restore or reconciliation. No
--     expiry, grace, retry or URL-lifetime value.
--   * Does not change `retention_run()` or its predicate. Until P06-036/P06-038/P06-061 replace the three
--     direct-SQL erasure paths with registry transitions and a Storage API worker, the sweep still cannot
--     see group photos — the registry does not protect anything by existing. **This file is not
--     containment.** The deployed guard (`20270118120300`) is what currently stops the sweep.
--   * Does not modify `set_group_photo`, `retention_run`, `delete_account`, any policy, any existing
--     trigger, or any column. The only change to an existing object is attaching one new trigger.
--   * Does not enable P06-009's message-attachment guard, does not transition any lifecycle state, and does
--     not run the backfill.
--   * Leaves SR-21 unmet and ADR 0070 **Proposed**.
--
-- KNOWN LIMITATION, NAMED RATHER THAN HIDDEN
--   The trigger covers `INSERT OR UPDATE OF group_photo_path`. Every deployed writer produces an UPDATE
--   (`set_group_photo` sets, the four clearing flows set NULL); `create_group_conversation` leaves the
--   column NULL, and the INSERT event is covered only so that a future writer cannot slip a photo in
--   uncaptured. What is NOT covered: a photo path written by direct SQL that bypasses row-level triggers
--   (a superuser `session_replication_role = replica` session, or a `COPY`), and any future class of holder
--   (P06-006). Also, the trigger fires for every conversation INSERT including direct chats, where it reads
--   the gate once and returns — the same small, permanent per-row cost P06-009 accepted for attachments.
--
-- IDEMPOTENCY AND CONCURRENCY
--   Both inserts are keyed on the unique constraints P06-002/P06-003 created
--   (`attachment_objects_bucket_path_key`, `attachment_object_references_key`) with `on conflict … do
--   nothing`, the object id is re-read after the insert so a concurrent registration cannot produce a
--   dangling reference, and the backfill's predicate covers both gaps independently (missing object,
--   missing reference) so an interrupted run resumes instead of leaving a row half-registered.
--
-- COST
--   The trigger adds one indexed gate read per conversation INSERT and per `group_photo_path` UPDATE, and —
--   only when the gate is open and the photo actually changed — one catalog lookup plus two inserts. Group
--   photo changes are rare (an admin action). The status function is a full pass over group conversations
--   with a photo and is meant to be run a handful of times, not in a loop.
--
-- PRIVACY
--   No message body, plaintext, content key, token or signed URL is read, stored, logged or returned. The
--   trigger's only exception text is a reason token plus the reference class — never a path, conversation id
--   or account id — because a trigger's `raise` reaches the client through PostgREST. Both backfill
--   functions return counts only. `owner_uuid` is a subject identifier, not content, and
--   `attachment_objects` is operator-only (no client role holds any privilege on it).
--
-- ORDER DEPENDENCE (a parse cannot see this)
--   This file depends on FOUR unapplied migrations: it inserts into `attachment_objects` (`20270118120500`),
--   inserts into `attachment_object_references` (`20270118120600`), calls `attach_object_reference` and
--   `drop_object_references` and reads the gate table (`20270118120700`), and writes the `physical_state`
--   column (`20270118120800`). Applying it before any of them fails on an unresolved relation, function or
--   column. Its version number is deliberately the highest of the five.
--
-- VALIDATION STATUS: WRITTEN, NOT EXECUTED ANYWHERE. Static checks and their limits are in the commit
-- message and AUDIT-077 (docs/qa/e2ee-owner-handoff.md). Applying this file is a separate owner action
-- requiring its own explicit approval, and running the backfill is a further one. Runtime assumptions no
-- parser can check, to be observed in an isolated project:
--   * that a SECURITY DEFINER trigger function with `set search_path = ''` may read `storage.objects`
--     (metadata and created_at) and call `storage.foldername` — `set_group_photo` does both today, but that
--     is a different function and this is a trigger;
--   * that `attach_object_reference` / `drop_object_references` are callable from inside this trigger
--     although EXECUTE on them was revoked from every client role (the definer owns them, so it should be,
--     and P00-099 is the standing reminder that privilege behaviour on this platform is observed, not
--     assumed);
--   * that `on conflict on constraint <name>` resolves both named constraints on PostgreSQL 17;
--   * that an AFTER trigger on `conversations` fires for rows updated by `delete_account` and the DSAR
--     export, both of which are themselves SECURITY DEFINER.
--
-- OPEN QUESTIONS DELIBERATELY NOT DECIDED HERE
--   What should happen to a group photo object once its reference count reaches zero — expiry, grace,
--   quarantine, or immediate eligibility — is ADR 0070's open decision, and so is the permanent-failure
--   handling that would tie `physical_state` `missing`/`failed` to a lifecycle state. This file implements
--   neither, and adds no cross-column constraint that would smuggle one in as a default.

-- ---------------------------------------------------------------------------------------------
-- 1. Capture: the conversation row and its registry representation commit together
-- ---------------------------------------------------------------------------------------------

create or replace function public.capture_group_photo_reference()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_gate     text;
    v_subject  text;
    v_previous text;
    v_path     text;
    v_segment  text;
    v_owner    uuid;
    v_type     text;
    v_size     bigint;
    v_uploaded timestamptz;
    v_state    text;
    v_id       uuid;
begin
    -- Closed unless explicitly 'true'; a missing row is also closed. Same key, same semantics as P06-009.
    select cfg.value into v_gate
    from public.attachment_lifecycle_config cfg
    where cfg.key = 'attachment_reference_guard_enabled';

    if v_gate is distinct from 'true' then
        return null;
    end if;

    if new.kind is distinct from 'group' then
        return null;                    -- direct chats have no group photo
    end if;

    v_subject  := new.id::text;
    v_path     := new.group_photo_path;
    v_previous := case when tg_op = 'INSERT' then null else old.group_photo_path end;

    if v_path is not distinct from v_previous then
        return null;                    -- UPDATE OF can fire with an unchanged value
    end if;

    -- The previous photo's reference ends here, and it must end BEFORE the new one is written: both use
    -- the same subject, so dropping afterwards would delete the reference just attached. Only this
    -- class+subject is dropped, so an object referenced by another class keeps that reference.
    perform public.drop_object_references('conversation_group_photo', v_subject);

    if v_path is null then
        return null;                    -- photo cleared; the object row stays, with zero references
    end if;

    -- Uploader, derived from the path (see header). Invalid shapes become NULL, never an exception.
    v_segment := (storage.foldername(v_path))[2];
    if v_segment ~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$' then
        v_owner := v_segment::uuid;
    end if;

    -- Metadata for the object set_group_photo just validated. Absence yields NULLs; this read never
    -- raises and never implies the bytes exist, which is why physical_state stays 'unknown' below.
    select object.metadata ->> 'mimetype',
           case
               when coalesce(object.metadata ->> 'size', '') ~ '^[0-9]+$'
                   then (object.metadata ->> 'size')::bigint
           end,
           object.created_at
      into v_type, v_size, v_uploaded
    from storage.objects object
    where object.bucket_id = 'chat-media'
      and object.name = v_path;

    -- An object already on a deletion path must not become a group's current photo. Reason token and
    -- class only: this text can reach the client through PostgREST.
    select existing.lifecycle_state into v_state
    from public.attachment_objects existing
    where existing.bucket_id = 'chat-media'
      and existing.object_path = v_path;

    if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                   'deleted_confirmed', 'quarantined') then
        raise exception 'group photo capture: deletable_state (conversation_group_photo)';
    end if;

    insert into public.attachment_objects (
        bucket_id, object_path, object_class, owner_uuid,
        content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
    ) values (
        'chat-media', v_path, 'group_photo', v_owner,
        v_type, v_size, 'uploaded', 'unknown', coalesce(v_uploaded, now())
    )
    on conflict on constraint attachment_objects_bucket_path_key do nothing;

    -- Re-read rather than assume: a concurrent registration is the reason this is not returning_id.
    select registered.id into v_id
    from public.attachment_objects registered
    where registered.bucket_id = 'chat-media'
      and registered.object_path = v_path;

    perform public.attach_object_reference(v_id, 'conversation_group_photo', v_subject);

    return null;                        -- AFTER trigger: the row is already written
end;
$$;

comment on function public.capture_group_photo_reference() is
    'P06-005 capture. Keeps a group conversation''s photo and its registry representation in one
    transaction: drops the previous conversation_group_photo reference, registers the new object as
    class group_photo with lifecycle_state uploaded and physical_state unknown, and attaches the new
    reference. Gated by attachment_reference_guard_enabled and closed by default, so applying this file
    changes no behaviour until the gate is opened. Reads storage.objects only for metadata the caller has
    already validated; never deletes, never marks eligible, never advances a physical state. An existing
    reserved row is left reserved, because reserved to uploaded is P06-008.';

-- One trigger for both events: every deployed writer produces an UPDATE, and covering INSERT too means a
-- future writer cannot create a group conversation that already carries an uncaptured photo path.
-- `create trigger` has no IF NOT EXISTS, so it is dropped first to keep this file re-runnable.
drop trigger if exists conversations_group_photo_reference_capture on public.conversations;
create trigger conversations_group_photo_reference_capture
    after insert or update of group_photo_path on public.conversations
    for each row
    execute function public.capture_group_photo_reference();

-- ---------------------------------------------------------------------------------------------
-- 2. Backfill: the group photos that already exist
-- ---------------------------------------------------------------------------------------------

create or replace function public.backfill_group_photo_objects(
    p_batch_limit integer default 200
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_limit     integer;
    v_rows      integer := 0;
    v_objects   integer := 0;
    v_refs      integer := 0;
    v_n         integer;
    v_remaining integer := 0;
    v_segment   text;
    v_owner     uuid;
    r           record;
begin
    if p_batch_limit is null or p_batch_limit < 1 or p_batch_limit > 5000 then
        raise exception 'backfill_group_photo_objects: p_batch_limit must be between 1 and 5000';
    end if;
    v_limit := p_batch_limit;

    for r in
        select c.id,
               c.group_photo_path,
               c.created_at as conversation_created_at
        from public.conversations c
        -- Two independent gaps, so an interrupted run resumes rather than staying half-done.
        left join public.attachment_objects o
               on o.bucket_id = 'chat-media'
              and o.object_path = c.group_photo_path
        left join public.attachment_object_references ro
               on ro.object_id = o.id
              and ro.reference_class = 'conversation_group_photo'
              and ro.reference_id = c.id::text
        where c.kind = 'group'
          and c.group_photo_path is not null
          and (o.id is null or ro.id is null)
        order by c.created_at, c.id
        limit v_limit
    loop
        v_rows := v_rows + 1;

        v_owner   := null;
        v_segment := (storage.foldername(r.group_photo_path))[2];
        if v_segment ~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$' then
            v_owner := v_segment::uuid;
        end if;

        -- `uploaded` is founded on the row existing at all: the only writer that can put a path here
        -- validated an image object of 1..52428800 bytes owned by the caller. Metadata is NOT copied from
        -- the catalog (see header): for the one group photo known to exist in production there is no
        -- catalog row left, and a NULL that admits it beats a value that implies a check.
        insert into public.attachment_objects (
            bucket_id, object_path, object_class, owner_uuid,
            content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
        ) values (
            'chat-media', r.group_photo_path, 'group_photo', v_owner,
            null, null, 'uploaded', 'unknown', r.conversation_created_at
        )
        on conflict on constraint attachment_objects_bucket_path_key do nothing;
        get diagnostics v_n = row_count;
        v_objects := v_objects + v_n;

        insert into public.attachment_object_references (object_id, reference_class, reference_id)
        select o.id, 'conversation_group_photo', r.id::text
        from public.attachment_objects o
        where o.bucket_id = 'chat-media'
          and o.object_path = r.group_photo_path
        on conflict on constraint attachment_object_references_key do nothing;
        get diagnostics v_n = row_count;
        v_refs := v_refs + v_n;
    end loop;

    select count(*) into v_remaining
    from public.conversations c
    left join public.attachment_objects o
           on o.bucket_id = 'chat-media' and o.object_path = c.group_photo_path
    left join public.attachment_object_references ro
           on ro.object_id = o.id
          and ro.reference_class = 'conversation_group_photo'
          and ro.reference_id = c.id::text
    where c.kind = 'group'
      and c.group_photo_path is not null
      and (o.id is null or ro.id is null);

    return jsonb_build_object(
        'conversations_processed', v_rows,
        'objects_registered', v_objects,
        'references_written', v_refs,
        'batch_limit', v_limit,
        'rows_still_incomplete', v_remaining,
        'physical_state_written', 'unknown',
        'catalog_read', false,
        'completed', v_remaining = 0
    );
end;
$$;

comment on function public.backfill_group_photo_objects(integer) is
    'P06-005 one-time, batched, idempotent registration of the group photos that already exist, into the
    P06-002/P06-003 tables. Registers only photos a live conversation row points at, so nothing is guessed;
    writes lifecycle_state uploaded with physical_state unknown, owner_uuid derived from the path segment
    set_group_photo enforces, and uploaded_at taken from conversations.created_at as a lower bound rather
    than the upload instant. Reads no Storage catalog, deletes nothing, sets no eligibility, and does not
    run itself - invoke it repeatedly until rows_still_incomplete is 0.';

-- ---------------------------------------------------------------------------------------------
-- 3. Read-only completeness report
-- ---------------------------------------------------------------------------------------------

create or replace function public.group_photo_backfill_status()
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select jsonb_build_object(
        'group_conversations_with_photo', count(*),
        'rows_complete', count(*) filter (
            where o.id is not null and ro.id is not null
        ),
        'rows_incomplete', count(*) filter (
            where o.id is null or ro.id is null
        ),
        'rows_missing_object', count(*) filter (where o.id is null),
        'rows_missing_reference', count(*) filter (
            where o.id is not null and ro.id is null
        ),
        'registry_group_photo_objects', (
            select count(*) from public.attachment_objects
            where object_class = 'group_photo'
        ),
        'registry_group_photo_physical_unknown', (
            select count(*) from public.attachment_objects
            where object_class = 'group_photo' and physical_state = 'unknown'
        ),
        'registry_group_photo_references', (
            select count(*) from public.attachment_object_references
            where reference_class = 'conversation_group_photo'
        )
    )
    from public.conversations c
    left join public.attachment_objects o
           on o.bucket_id = 'chat-media' and o.object_path = c.group_photo_path
    left join public.attachment_object_references ro
           on ro.object_id = o.id
          and ro.reference_class = 'conversation_group_photo'
          and ro.reference_id = c.id::text
    where c.kind = 'group'
      and c.group_photo_path is not null;
$$;

comment on function public.group_photo_backfill_status() is
    'P06-005 read-only report over the same predicate as backfill_group_photo_objects: how many group
    conversations point at a photo, how many of those are fully registered and referenced, which gap each
    incomplete row has, and how many group_photo registry rows and references exist. Counts only - no
    path, identifier or content. Reads nothing outside the public schema.';

-- ---------------------------------------------------------------------------------------------
-- 4. Privileges
-- ---------------------------------------------------------------------------------------------

-- The trigger function is invoked by the trigger, never called: no role needs EXECUTE, including
-- service_role. This mirrors P06-009's trigger functions and is the same privilege question P00-099
-- records as observed-not-assumed.
revoke execute on function public.capture_group_photo_reference()
    from public, anon, authenticated, service_role;

revoke execute on function public.backfill_group_photo_objects(integer)
    from public, anon, authenticated;
grant execute on function public.backfill_group_photo_objects(integer) to service_role;

revoke execute on function public.group_photo_backfill_status()
    from public, anon, authenticated;
grant execute on function public.group_photo_backfill_status() to service_role;
