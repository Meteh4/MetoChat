-- Copyright MetoChat contributors.
-- P06-004: backfill registry entries for discoverable existing protected message objects.
--
-- WHY
--   P06-002 and P06-003 created an empty identity model, and P06-009 added a capture path that is gated
--   closed. Nothing in that stack protects a single object that already exists: every media message ever
--   sent has a `message_attachments` row and no registry row. Until those are registered, no reference
--   count can be computed for them, so no eligibility decision about them can ever be made safely — and
--   an empty registry is exactly the state in which "no references found" and "nothing registered yet"
--   are indistinguishable. That ambiguity is the defect INC-002 exploited.
--
-- SCOPE — MESSAGE ATTACHMENTS ONLY
--   This backfills `message_attachments.storage_path` and `message_attachments.thumbnail_path` in the
--   `chat-media` bucket. Group photos are P06-005 (`conversations.group_photo_path`), and avatars,
--   stickers, exports and link previews are P06-006. Those classes are deliberately NOT touched here, so
--   this file can be reviewed and applied without deciding anything about them.
--
-- WHAT THIS DOES
--   1. Adds `physical_state` (and `physical_checked_at`) to `attachment_objects`, reusing the journal's
--      exact vocabulary — `unknown`/`confirmed`/`missing`/`failed`, default `unknown`, advanced only by a
--      Storage API result. See WHY A COLUMN IS ADDED below.
--   2. Defines `public.backfill_message_attachment_objects(p_batch_limit)`: an idempotent, batched,
--      read-then-insert procedure that registers each discoverable attachment object and writes its
--      reference row, returning a jsonb summary including how many rows are still incomplete.
--   3. Defines `public.attachment_backfill_status()`: a read-only completeness report over the same
--      predicate, so "is the backfill finished?" is a query rather than an assumption.
--
-- IT DOES NOT RUN ITSELF
--   The migration defines the procedure and stops. It is not invoked at the end of this file, and no
--   cron job or trigger calls it. The row count is not known in advance, a single unbounded transaction
--   over every attachment ever sent would hold locks for an unpredictable duration, and the owner should
--   see each batch's counts before the next one. Running it is a deliberate, separately approved step,
--   repeated until `attachment_backfill_status()` reports zero incomplete rows.
--
-- WHY A COLUMN IS ADDED TO A TABLE ANOTHER MIGRATION CREATES
--   Migrations in this repository are immutable and replayed in filename order, so `20270118120500` is not
--   edited. The column is needed now because the backfill is the first thing that populates the registry
--   from **history**, and history cannot support a physical-existence claim: INC-001 §2.6 records that a
--   *referenced* group photo had already been destroyed by the live sweep, so a relational reference is
--   proof that an object was uploaded, not proof that its bytes still exist. `lifecycle_state` records the
--   relational lifecycle; `physical_state` records what is known about the bytes. The interim journal
--   (`20270118120400`) already established exactly this split with exactly these four values, so the
--   future worker advances both with one vocabulary instead of two.
--
-- WHAT IS ASSERTED, AND WHAT IS DELIBERATELY NOT
--   * `lifecycle_state = 'uploaded'` — founded: an attachment row exists, and `mime_type`/`size_bytes`
--     were copied from Storage's metadata by `send_message` at send time, so the object existed then.
--   * `physical_state = 'unknown'` — honest: nobody has verified the bytes since. Only a Storage API
--     result may advance this, and nothing in this file does.
--   * `uploaded_at = messages.created_at` — evidence-derived, NOT the true upload instant, which is
--     recorded nowhere. The message timestamp is the best available bound and is labelled as such in the
--     column comment. It is not `now()`: stamping the backfill time would fabricate an upload date.
--     P06-002 already forces a timestamp here: `attachment_objects_uploaded_at_check` requires
--     `uploaded_at is not null` for every lifecycle state except `reserved`, so writing `uploaded`
--     without one would fail on insert. `messages.created_at` is `not null`, so it is satisfied.
--   * `owner_uuid = messages.sender_id` — the sender of the message that carries the attachment.
--   * Thumbnails are registered with `content_type` and `size_bytes` **NULL**, because
--     `message_attachments` stores one MIME type and one size for the attachment, not for its poster
--     frame. Inventing values for the thumbnail would be a guess.
--
-- UNKNOWN OBJECTS ARE NOT GUESSED INTO DELETION
--   This backfill registers only objects that a live relational row references. It does **not** enumerate
--   the bucket or read `storage.objects`, so an object with no relational reference is registered as
--   nothing at all. That is the fail-safe direction: the worker can only act on registry rows, so an
--   unregistered object is unreachable by deletion. Discovering and quarantining genuinely unreferenced
--   objects needs an independent physical inventory, which is P00-092 — and per INC-001/INC-002 the
--   catalog itself is not that inventory, because deleted catalog rows are precisely what orphaned the
--   bytes. No `unknown`-class or `quarantined`-state row is created here.
--
-- WHAT THIS DOES NOT DO
--   * Deletes, restores, moves or reconciles nothing. No object, byte, catalog row or reference is
--     removed. No physical object is touched and `storage.objects` is never read or written.
--   * No eligibility rule, queue, lease, worker, Storage API call or expiry/grace/retry value. A
--     registered object with zero references is still not deletable by anything in this file.
--   * Does not fix the three INC-002 erasure paths (P06-036/P06-038/P06-061), does not make account
--     deletion an erasure, leaves SR-21 unmet, and leaves ADR 0070 Proposed.
--   * Does not enable P06-009's guard or modify `send_message`.
--
-- IDEMPOTENCY AND CONCURRENCY
--   Both the batch selection and every insert are keyed on the unique constraints P06-002/P06-003 already
--   created, so re-running is harmless, a partially completed run can be resumed, and two concurrent runs
--   cannot create duplicate identities (`on conflict … do nothing`). The completeness predicate covers
--   four independent gaps — missing object, missing reference, missing thumbnail object, missing thumbnail
--   reference — so a run interrupted between the object insert and the reference insert is picked up again
--   rather than silently left half-done.
--
-- EVERY COLUMN, CONSTRAINT AND SUBJECT FORMAT NAMED HERE WAS READ, NOT ASSUMED
--   A syntax parse cannot see whether a column exists or whether a constraint name resolves, so each was
--   checked against its defining migration before this file was written:
--   * `message_attachments` (`20261009120000_media_messages.sql:68-92`): composite PK
--     `(message_id, position smallint 0..9)`; `storage_path text not null` with its own unique
--     constraint; `mime_type text not null` and `size_bytes bigint not null check (size_bytes > 0)`,
--     commented there as "copied from Storage's metadata by send_message", which is the whole basis for
--     asserting `uploaded`; `thumbnail_path text` nullable, the poster frame of a video in the same
--     folder; and `message_id ... references public.messages (id) on delete cascade`, so an attachment
--     row cannot outlive its message and the join below always resolves.
--   * `attachment_objects` (`20270118120500:87,102,111,131`): `owner_uuid`, `content_type`, `size_bytes`
--     and `uploaded_at` are all nullable; `attachment_objects_size_check` explicitly permits NULL, so a
--     thumbnail with unknown metadata is legal; the unique identity is
--     `attachment_objects_bucket_path_key (bucket_id, object_path)`.
--   * `attachment_object_references` (`20270118120600:116-117,123-125`): the unique identity is
--     `attachment_object_references_key (object_id, reference_class, reference_id)`, and both
--     `message_attachment` and `message_attachment_thumbnail` are already in its `reference_class` list,
--     so no class is invented here.
--   The subject is `message_id::text || '/' || position::text` because that primary key is composite and
--   cannot be expressed as one uuid. This is not a local convention: `20270118120600:99` already documents
--   `'<message_id>/<position>'` as the subject format for exactly these two classes, and it is the same
--   reason that file made `reference_id` polymorphic text rather than a foreign key.
--
-- COST
--   Each call scans for incomplete rows using the unique indexes on `(bucket_id, object_path)` and
--   `(object_id, reference_class, reference_id)`. The completeness count in
--   `attachment_backfill_status()` is a full pass over `message_attachments` and is meant to be run a
--   handful of times, not in a loop.
--
-- PRIVACY
--   No message body, plaintext, content key, token or signed URL is read, stored, logged or returned. The
--   returned jsonb contains counts only. Owner uuids are written to `attachment_objects.owner_uuid`, which
--   is operator-only (no client role holds any privilege on that table).
--
-- VALIDATION STATUS: WRITTEN, NOT EXECUTED ANYWHERE. Static checks and their limits are in the commit
-- message and AUDIT-076 (docs/qa/e2ee-owner-handoff.md). Applying this file is a separate owner action
-- requiring its own explicit approval, and it DEPENDS ON P06-002 and P06-003: it alters a table the first
-- creates and inserts into a table the second creates, so applying it alone fails on unresolved relations.
-- Running the backfill itself is a further separate step.
--
-- OPEN QUESTION DELIBERATELY NOT DECIDED HERE
--   How `physical_state` values `missing` and `failed` relate to `lifecycle_state` — in particular whether
--   an object found already absent should become `deleted_confirmed`, and what happens to a permanently
--   failing deletion — is ADR 0070's permanent-failure decision, which is still open. This file therefore
--   adds NO cross-column constraint tying the two vocabularies together, so that the decision is not
--   smuggled in as a default.

-- ---------------------------------------------------------------------------------------------
-- 1. Physical-state vocabulary, matching the interim journal exactly
-- ---------------------------------------------------------------------------------------------

alter table public.attachment_objects
    add column if not exists physical_state text not null default 'unknown';

alter table public.attachment_objects
    add column if not exists physical_checked_at timestamptz;

alter table public.attachment_objects
    drop constraint if exists attachment_objects_physical_state_check;
alter table public.attachment_objects
    add constraint attachment_objects_physical_state_check
        check (physical_state in ('unknown', 'confirmed', 'missing', 'failed'));

comment on column public.attachment_objects.physical_state is
    'What is known about the BYTES, as distinct from lifecycle_state which records the relational
    lifecycle. Vocabulary and default are identical to storage_deletion_journal.physical_state so one
    worker advances both. unknown = bytes may still exist and nobody has checked. Only a Storage API
    result may advance this; no relational write, backfill or reference change may. Nothing in P06-004
    sets anything but unknown. How missing and failed relate to lifecycle_state is ADR 0070''s open
    permanent-failure decision and is deliberately not constrained here.';

comment on column public.attachment_objects.physical_checked_at is
    'When physical_state was last set from a Storage API result. NULL means never checked, which is the
    state of every row created or backfilled before the P06 worker exists.';

comment on column public.attachment_objects.uploaded_at is
    'When the object became uploaded. For rows created live this is the capture time; for rows written by
    the P06-004 backfill it is messages.created_at — evidence-derived, because the true upload instant is
    recorded nowhere, and explicitly NOT the backfill time.';

-- ---------------------------------------------------------------------------------------------
-- 2. Batched, idempotent backfill for message attachments
-- ---------------------------------------------------------------------------------------------

create or replace function public.backfill_message_attachment_objects(
    p_batch_limit integer default 500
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
    v_thumbs    integer := 0;
    v_trefs     integer := 0;
    v_n         integer;
    v_remaining integer := 0;
    v_subject   text;
    r           record;
begin
    if p_batch_limit is null or p_batch_limit < 1 or p_batch_limit > 5000 then
        raise exception 'backfill_message_attachment_objects: p_batch_limit must be between 1 and 5000';
    end if;
    v_limit := p_batch_limit;

    for r in
        select a.message_id,
               a.position,
               a.storage_path,
               a.thumbnail_path,
               a.mime_type,
               a.size_bytes,
               m.sender_id,
               m.created_at as message_created_at
        from public.message_attachments a
        left join public.messages m
               on m.id = a.message_id
        -- Four independent gaps, so an interrupted run is resumed rather than left half-done.
        left join public.attachment_objects o
               on o.bucket_id = 'chat-media'
              and o.object_path = a.storage_path
        left join public.attachment_object_references ro
               on ro.object_id = o.id
              and ro.reference_class = 'message_attachment'
              and ro.reference_id = a.message_id::text || '/' || a.position::text
        left join public.attachment_objects ot
               on a.thumbnail_path is not null
              and ot.bucket_id = 'chat-media'
              and ot.object_path = a.thumbnail_path
        left join public.attachment_object_references rt
               on rt.object_id = ot.id
              and rt.reference_class = 'message_attachment_thumbnail'
              and rt.reference_id = a.message_id::text || '/' || a.position::text
        where o.id is null
           or ro.id is null
           or (a.thumbnail_path is not null and (ot.id is null or rt.id is null))
        order by a.message_id, a.position
        limit v_limit
    loop
        v_rows := v_rows + 1;
        v_subject := r.message_id::text || '/' || r.position::text;

        -- Primary object. `uploaded` is founded on the attachment row existing with Storage-derived
        -- mime_type/size_bytes; `unknown` physical_state is the honest counterpart.
        insert into public.attachment_objects (
            bucket_id, object_path, object_class, owner_uuid,
            content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
        ) values (
            'chat-media', r.storage_path, 'message_attachment', r.sender_id,
            r.mime_type, r.size_bytes, 'uploaded', 'unknown', r.message_created_at
        )
        on conflict on constraint attachment_objects_bucket_path_key do nothing;
        get diagnostics v_n = row_count;
        v_objects := v_objects + v_n;

        insert into public.attachment_object_references (object_id, reference_class, reference_id)
        select o.id, 'message_attachment', v_subject
        from public.attachment_objects o
        where o.bucket_id = 'chat-media'
          and o.object_path = r.storage_path
        on conflict on constraint attachment_object_references_key do nothing;
        get diagnostics v_n = row_count;
        v_refs := v_refs + v_n;

        if r.thumbnail_path is not null then
            -- The poster frame's MIME type and size are not recorded anywhere, so both stay NULL
            -- rather than being copied from the attachment or invented.
            insert into public.attachment_objects (
                bucket_id, object_path, object_class, owner_uuid,
                content_type, size_bytes, lifecycle_state, physical_state, uploaded_at
            ) values (
                'chat-media', r.thumbnail_path, 'message_attachment', r.sender_id,
                null, null, 'uploaded', 'unknown', r.message_created_at
            )
            on conflict on constraint attachment_objects_bucket_path_key do nothing;
            get diagnostics v_n = row_count;
            v_thumbs := v_thumbs + v_n;

            insert into public.attachment_object_references (object_id, reference_class, reference_id)
            select ot.id, 'message_attachment_thumbnail', v_subject
            from public.attachment_objects ot
            where ot.bucket_id = 'chat-media'
              and ot.object_path = r.thumbnail_path
            on conflict on constraint attachment_object_references_key do nothing;
            get diagnostics v_n = row_count;
            v_trefs := v_trefs + v_n;
        end if;
    end loop;

    select count(*) into v_remaining
    from public.message_attachments a
    left join public.attachment_objects o
           on o.bucket_id = 'chat-media' and o.object_path = a.storage_path
    left join public.attachment_object_references ro
           on ro.object_id = o.id
          and ro.reference_class = 'message_attachment'
          and ro.reference_id = a.message_id::text || '/' || a.position::text
    left join public.attachment_objects ot
           on a.thumbnail_path is not null
          and ot.bucket_id = 'chat-media'
          and ot.object_path = a.thumbnail_path
    left join public.attachment_object_references rt
           on rt.object_id = ot.id
          and rt.reference_class = 'message_attachment_thumbnail'
          and rt.reference_id = a.message_id::text || '/' || a.position::text
    where o.id is null
       or ro.id is null
       or (a.thumbnail_path is not null and (ot.id is null or rt.id is null));

    return jsonb_build_object(
        'attachment_rows_processed', v_rows,
        'objects_registered', v_objects,
        'references_written', v_refs,
        'thumbnail_objects_registered', v_thumbs,
        'thumbnail_references_written', v_trefs,
        'batch_limit', v_limit,
        'rows_still_incomplete', v_remaining,
        'physical_state_written', 'unknown',
        'completed', v_remaining = 0
    );
end;
$$;

comment on function public.backfill_message_attachment_objects(integer) is
    'P06-004 one-time, batched, idempotent backfill of message attachment objects and their references
    into the P06-002/P06-003 tables. Registers only objects a live relational row references, so unknown
    objects are never guessed into deletion; writes lifecycle_state uploaded with physical_state unknown
    and uploaded_at taken from messages.created_at. Deletes nothing, reads no Storage catalog, sets no
    eligibility, and does not run itself — invoke it repeatedly until rows_still_incomplete is 0.';

-- ---------------------------------------------------------------------------------------------
-- 3. Read-only completeness report
-- ---------------------------------------------------------------------------------------------

create or replace function public.attachment_backfill_status()
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select jsonb_build_object(
        'attachment_rows_total', count(*),
        'rows_complete', count(*) filter (
            where o.id is not null
              and ro.id is not null
              and (a.thumbnail_path is null or (ot.id is not null and rt.id is not null))
        ),
        'rows_incomplete', count(*) filter (
            where o.id is null
               or ro.id is null
               or (a.thumbnail_path is not null and (ot.id is null or rt.id is null))
        ),
        'rows_missing_primary_object', count(*) filter (where o.id is null),
        'rows_missing_primary_reference', count(*) filter (where o.id is not null and ro.id is null),
        'rows_with_thumbnail', count(*) filter (where a.thumbnail_path is not null),
        'rows_missing_thumbnail_object', count(*) filter (
            where a.thumbnail_path is not null and ot.id is null
        ),
        'rows_missing_thumbnail_reference', count(*) filter (
            where a.thumbnail_path is not null and ot.id is not null and rt.id is null
        ),
        'registry_objects_total', (select count(*) from public.attachment_objects),
        'registry_physical_state_unknown',
            (select count(*) from public.attachment_objects where physical_state = 'unknown')
    )
    from public.message_attachments a
    left join public.attachment_objects o
           on o.bucket_id = 'chat-media' and o.object_path = a.storage_path
    left join public.attachment_object_references ro
           on ro.object_id = o.id
          and ro.reference_class = 'message_attachment'
          and ro.reference_id = a.message_id::text || '/' || a.position::text
    left join public.attachment_objects ot
           on a.thumbnail_path is not null
          and ot.bucket_id = 'chat-media'
          and ot.object_path = a.thumbnail_path
    left join public.attachment_object_references rt
           on rt.object_id = ot.id
          and rt.reference_class = 'message_attachment_thumbnail'
          and rt.reference_id = a.message_id::text || '/' || a.position::text
$$;

comment on function public.attachment_backfill_status() is
    'P06-004 read-only completeness report over the same four-gap predicate the backfill uses, so
    "is the backfill finished?" is a query rather than an assumption. Full pass over message_attachments;
    run it a handful of times, not in a loop. Returns counts only — no paths, identifiers or content.';

-- ---------------------------------------------------------------------------------------------
-- 4. Privileges
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.backfill_message_attachment_objects(integer)
    from public, anon, authenticated;
grant execute on function public.backfill_message_attachment_objects(integer) to service_role;

revoke execute on function public.attachment_backfill_status()
    from public, anon, authenticated;
grant execute on function public.attachment_backfill_status() to service_role;
