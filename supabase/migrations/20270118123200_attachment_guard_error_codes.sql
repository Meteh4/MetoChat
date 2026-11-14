-- P06-010: the attachment commit boundary must fail with a **typed** error, not a sentence.
--
-- THE GAP, MEASURED. P06-010 asks that the client receive a typed failure rather than discovering afterwards that a message went out
-- with an unusable attachment. The guard itself is correct and deployed — a probe on 2026-11-11 inserted a `message_attachments` row
-- whose object was never registered and was stopped inside the transaction, before the row could be seen as sent. What the client
-- received was `P0001` with the text `attach_object_reference: upload_not_confirmed (message_attachment)`. The Kotlin side maps error
-- **codes** (`RemoteErrorCodes`, `MC001`–`MC031`); it has no mapping for a sentence, so the failure reached the user as whatever the
-- generic path does with an unknown error.
--
-- PROVENANCE, CHECKED BEFORE REWRITING. Both functions exist deployed; `md5(prosrc)` matched the repository bodies exactly once the two
-- newlines that live inside `prosrc` are accounted for — `attach_object_reference` 2312 + 2 = 2314 chars, `f0fac502188e61683ad3c6502929dcad`,
-- and `enforce_message_attachment_registration` 3879 + 2 = 3881 chars, `a31ae38c125c4f40faa4a7d22d9d34c2`. The bodies below are therefore
-- the deployed bodies with one clause added; nothing else changed, and the accompanying test asserts that by stripping the new clause and
-- comparing to the previous migration text.
--
-- WHY ONE CODE AND NOT SIX. The six reasons (`missing_registry`, `deletable_state`, `not_uploaded`, `upload_not_confirmed`,
-- `missing_reference`, and their thumbnail variants) are different diagnoses with the same client obligation: this attachment cannot be
-- committed, retry only after the upload is confirmed, do not mark the message sent. A single `MC032` keeps the client contract stable
-- while the diagnosis stays visible in the message text for an operator reading logs. `MC032` is new: `MC001`–`MC031` are already taken
-- and `MC401` is used for auth.
--
-- The privilege surface is untouched: `create or replace function` preserves the existing ACL, both functions stay `security definer` with
-- `search_path = ''`, and no grant or revoke is re-issued here.

create or replace function public.attach_object_reference(
    p_object_id       uuid,
    p_reference_class text,
    p_reference_id    text
) returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_state  text;
    v_owner  uuid;
    v_bucket text;
    v_path   text;
    v_actor  uuid;
begin
    if p_object_id is null or p_reference_class is null or p_reference_id is null then
        raise exception 'attach_object_reference: object, class and reference id are required';
    end if;

    select o.lifecycle_state, o.owner_uuid, o.bucket_id, o.object_path
      into v_state, v_owner, v_bucket, v_path
    from public.attachment_objects o
    where o.id = p_object_id;

    -- Attaching a reference is what makes an object reachable, so this is where "published" happens
    -- for every live capture. Only a reservation is this function's business: a row already
    -- `uploaded` is left exactly as P06-009's guard and the worker's states define it, which is also
    -- what keeps the five registry rows that have no catalog row (backfilled thumbnails and their
    -- kind) publishable and undeleted.
    if v_state = 'reserved' then
        v_actor := (select auth.uid());

        -- Same three-way rule as 20270118121100:530-556, so the two functions cannot disagree. A
        -- different account is left to P06-007's AFTER INSERT trigger, which already refuses with
        -- `reservation guard: owner_mismatch` — adding a second refusal text here would create a way
        -- to distinguish "not yours" from "not confirmed".
        if v_actor is null or v_owner is null or v_actor = v_owner then
            if public.upload_completion_confirmed(v_bucket, v_path) then
                perform public.promote_reserved_upload(p_object_id);
            else
                -- The acceptance criterion, at the moment of publication: the bytes are not confirmed
                -- present, so no reference may make this object reachable.
                raise exception 'attach_object_reference: upload_not_confirmed (%)', p_reference_class
            using errcode = 'MC032';
            end if;
        end if;
    end if;

    -- The foreign key on object_id is the fail-closed part: a reference to an unregistered object raises
    -- here rather than creating a dangling claim.
    insert into public.attachment_object_references (object_id, reference_class, reference_id)
    values (p_object_id, p_reference_class, p_reference_id)
    on conflict on constraint attachment_object_references_key do nothing;
end;
$$;

create or replace function public.enforce_message_attachment_registration()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_guard   text;
    v_subject text;
    v_id      uuid;
    v_state   text;
    v_ref     uuid;
begin
    select value into v_guard
    from public.attachment_lifecycle_config
    where key = 'attachment_reference_guard_enabled';

    -- Closed unless explicitly 'true'. A missing row is also closed.
    if v_guard is distinct from 'true' then
        return null;
    end if;

    -- Message attachments live in the `chat-media` bucket (see the table comment added by
    -- 20261009120000_media_messages.sql). The subject key format must match
    -- attach_object_reference's documented format exactly.
    v_subject := new.message_id::text || '/' || new.position::text;

    select id, lifecycle_state into v_id, v_state
    from public.attachment_objects
    where bucket_id = 'chat-media'
      and object_path = new.storage_path;

    if v_id is null then
        raise exception 'attachment guard: missing_registry (message_attachment)'
        using errcode = 'MC032';
    end if;
    if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                   'deleted_confirmed', 'quarantined') then
        raise exception 'attachment guard: deletable_state (message_attachment)'
        using errcode = 'MC032';
    end if;
    -- P06-008: the latitude 20270118120700:299-301 recorded is now removed. A message may not commit
    -- against a reservation, because a reservation is by definition an object whose ciphertext upload
    -- was never confirmed. Promotion is the only way past this, and promotion requires evidence.
    if v_state is distinct from 'uploaded' then
        raise exception 'attachment guard: not_uploaded (message_attachment)'
        using errcode = 'MC032';
    end if;
    -- And `uploaded` alone is not enough: the row must still be backed by a committed catalog object.
    -- This is the acceptance criterion at the commit boundary, which is where "published" happens.
    if not public.upload_completion_confirmed('chat-media', new.storage_path) then
        raise exception 'attachment guard: upload_not_confirmed (message_attachment)'
        using errcode = 'MC032';
    end if;

    select id into v_ref
    from public.attachment_object_references
    where object_id = v_id
      and reference_class = 'message_attachment'
      and reference_id = v_subject;
    if v_ref is null then
        raise exception 'attachment guard: missing_reference (message_attachment)'
        using errcode = 'MC032';
    end if;

    if new.thumbnail_path is not null then
        v_id := null;
        v_state := null;
        v_ref := null;

        select id, lifecycle_state into v_id, v_state
        from public.attachment_objects
        where bucket_id = 'chat-media'
          and object_path = new.thumbnail_path;

        if v_id is null then
            raise exception 'attachment guard: missing_registry (message_attachment_thumbnail)'
        using errcode = 'MC032';
        end if;
        if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                       'deleted_confirmed', 'quarantined') then
            raise exception 'attachment guard: deletable_state (message_attachment_thumbnail)'
        using errcode = 'MC032';
        end if;
        if v_state is distinct from 'uploaded' then
            raise exception 'attachment guard: not_uploaded (message_attachment_thumbnail)'
        using errcode = 'MC032';
        end if;
        if not public.upload_completion_confirmed('chat-media', new.thumbnail_path) then
            raise exception 'attachment guard: upload_not_confirmed (message_attachment_thumbnail)'
        using errcode = 'MC032';
        end if;

        select id into v_ref
        from public.attachment_object_references
        where object_id = v_id
          and reference_class = 'message_attachment_thumbnail'
          and reference_id = v_subject;
        if v_ref is null then
            raise exception 'attachment guard: missing_reference (message_attachment_thumbnail)'
        using errcode = 'MC032';
        end if;
    end if;

    -- AFTER trigger: the return value is ignored, and null is the documented convention.
    return null;
end;
$$;

comment on function public.attach_object_reference(uuid, text, text) is
    'P06-009/P06-010: links an object to a holder subject, refusing an unconfirmed upload. Raises MC032 so a client can distinguish an '
    'uncommittable attachment from a generic database error.';

comment on function public.enforce_message_attachment_registration() is
    'P06-009/P06-010 commit-time invariant for message attachments: a committed attachment row must point at a registered object that is '
    'not in a deletion or held state, and a reference row must exist for it (and for its thumbnail when present). Runs as a DEFERRABLE '
    'INITIALLY DEFERRED constraint trigger. Every failure raises MC032 with the specific reason in the message text.';
