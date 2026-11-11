-- P06-010, fourth diagnosis — the one the guard never reaches and the client therefore never sees typed.
--
-- FOUND BY MEASUREMENT, 2026-11-11, while building the reachability matrix for the eleven MC032 raises. The matrix was not the
-- point; the surprise was. Of the five diagnoses the guard enumerates, only **two** are reachable through a normal
-- `message_attachments` insert, because `capture_message_attachment_reference()` registers the object itself before the deferred
-- guard runs:
--
--   * `upload_not_confirmed` — typed, measured live at the deferred guard (MC032).
--   * `deletable_state` on the message path — reaches the client as **`P0001: register_attachment_object: path is in a deletion or
--     held state`**, because registration refuses before the guard is consulted.
--   * `missing_registry`, `not_uploaded`, `missing_reference` — shadowed on this path by registration and by
--     `attach_object_reference`'s own refusal; they remain live for writers that bypass the capture trigger (backfills, a replica
--     role, a row deleted between insert and commit).
--
-- THE GAP THAT MATTERS. The untyped one is not an edge case: it is what a user hits when the object they reserved has meanwhile
-- moved into a deletion state — precisely the retry-during-cleanup situation P06-011 exists for. A client that maps MC032 and falls
-- back to a generic error for everything else would show the wrong message for the most likely failure.
--
-- WHAT THIS DOES — exactly two clauses, nothing else. The body is byte-identical to the deployed one read out of
-- 20270118121100 apart from `using errcode = 'MC032'` on both occurrences (the idempotent return and the lost-race re-read). The
-- test proves that by stripping the clauses and diffing against that migration.
--
-- WHY NOT THE THIRD RAISE. `register_attachment_object: bucket, path and class are required` stays untyped on purpose: it is a
-- programming error in a caller, not a condition a client can act on. The same line was drawn in 20270118123200 for
-- `attach_object_reference: ... required`.
--
-- GRANTS. Unchanged, and deliberately not restated: 20270118120700:412-415 revokes this function from public/anon/authenticated and
-- grants it to service_role, and repeating that here would only create a second place to drift.

create or replace function public.register_attachment_object(
    p_bucket_id    text,
    p_object_path  text,
    p_object_class text,
    p_owner_uuid   uuid,
    p_content_type text   default null,
    p_size_bytes   bigint default null
) returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_id    uuid;
    v_state text;
begin
    if p_bucket_id is null or p_object_path is null or p_object_class is null then
        raise exception 'register_attachment_object: bucket, path and class are required';
    end if;

    -- Idempotent: an existing registration is returned, not duplicated. A path already in a deletion or
    -- held state is refused, because re-registering it would resurrect an identity that a worker may be
    -- in the middle of erasing.
    select id, lifecycle_state into v_id, v_state
    from public.attachment_objects
    where bucket_id = p_bucket_id
      and object_path = p_object_path;

    if v_id is not null then
        if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                       'deleted_confirmed', 'quarantined') then
            raise exception 'register_attachment_object: path is in a deletion or held state'
            using errcode = 'MC032';
        end if;
        return v_id;
    end if;

    -- New registrations start at `reserved` only. This function cannot mark anything `uploaded`: that
    -- transition is P06-008's and requires confirmed ciphertext upload completion. Since P06-007 a
    -- reservation always expires, so no code path can create an immortal `reserved` row.
    begin
        insert into public.attachment_objects (
            bucket_id, object_path, object_class, owner_uuid,
            content_type, size_bytes, lifecycle_state, reservation_expires_at
        ) values (
            p_bucket_id, p_object_path, p_object_class, p_owner_uuid,
            p_content_type, p_size_bytes, 'reserved',
            now() + public.upload_reservation_ttl()
        )
        returning id into v_id;
        return v_id;
    exception
        when unique_violation then
            -- Lost a race with a concurrent registration of the same path. Re-read and return the winner,
            -- applying the same refusal if it has already moved into a deletion state.
            select id, lifecycle_state into v_id, v_state
            from public.attachment_objects
            where bucket_id = p_bucket_id
              and object_path = p_object_path;
            if v_id is null then
                raise;
            end if;
            if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                           'deleted_confirmed', 'quarantined') then
                raise exception 'register_attachment_object: path is in a deletion or held state'
            using errcode = 'MC032';
            end if;
            return v_id;
    end;
end;
$$;
comment on function public.register_attachment_object(text, text, text, uuid, text, bigint) is
    'P06-009 idempotent registration; P06-010 types its deletion/held-state refusal as MC032 so a client can tell "pick another path" '
    'from an internal failure. Returns an existing registration rather than duplicating it, and refuses a path that is already on a '
    'deletion path — which is the retry-during-cleanup case, not an edge case.';
