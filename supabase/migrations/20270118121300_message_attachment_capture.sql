-- =============================================================================================
-- P06-009 — message_attachment capture: register the object and attach its reference in the SAME
--           server transaction as the `message_attachments` insert that uses them.
-- =============================================================================================
-- VALIDATION STATUS: WRITTEN, NOT EXECUTED ANYWHERE. Static checks and their limits are recorded in
-- the roadmap box and the change log; this file has not been applied to any database. Applying it is a
-- separate owner-approved deploy step, and the capture it adds stays INERT until the gate
-- `attachment_lifecycle_config.attachment_reference_guard_enabled` is opened — itself a further
-- owner-approved step after isolated verification (runbook probe I).
--
-- WHY THIS FILE EXISTS
--   P06-009's first artifact 20270118120700 built the capture PRIMITIVES (register_attachment_object,
--   attach_object_reference, drop_object_references) and the DEFERRABLE INITIALLY DEFERRED guard
--   `message_attachment_registration_guard`, which verifies at COMMIT that a committed message
--   attachment points at a registered, non-deletable, `uploaded`, evidence-backed object that has a
--   reference row. But the guard only REFUSES; it never CREATES the registration. The five other holder
--   classes each got a capture trigger wiring the primitives into their writer's transaction
--   (group_photo 20270118120900; avatar, sticker, dsar_export, link_preview 20270118121000).
--   `message_attachments` is the one holder with NO capture: today `public.send_message` inserts the row
--   (20261106120000_link_previews.sql:660) and nothing registers the object or attaches the reference.
--   So with the gate open the guard would refuse EVERY message attachment (`missing_registry`), and with
--   it closed a committed message can still point at an object the registry has never heard of. This
--   file adds the missing capture so that opening the gate refuses only the illegitimate.
--
-- WHAT IT ADDS (nothing else)
--   1. `public.capture_message_attachment_reference()` — a gated, SECURITY DEFINER trigger function
--      (`set search_path = ''`) that, for each new `message_attachments` row, registers the primary
--      object and (when present) the thumbnail object and attaches both references, in the same
--      transaction as the insert.
--   2. one trigger `message_attachment_reference_capture`, AFTER INSERT ON message_attachments FOR EACH
--      ROW. `create trigger` has no IF NOT EXISTS, so it is dropped first to keep this file re-runnable
--      (the pattern 20270118120700 and 20270118120900 use).
--   3. EXECUTE revoked from every role including service_role — a trigger function is invoked by the
--      trigger mechanism, not by callers, so no path can call it directly and bypass the row context.
--
-- DESIGN DECISIONS (read out of the deployed code, not assumed)
--   * Trigger, not a rewrite of `send_message`. Every other capture in this series is a trigger on the
--     holder table and does NOT modify the writer RPC (P06-005's group-photo capture explicitly leaves
--     `set_group_photo` untouched), and 20270118120700 designed the guard to be "order-independent for
--     whoever wires the writer later". `send_message` has eight historical definitions and nine
--     parameters; a capture trigger fires inside its transaction for any writer, present or future,
--     without touching that body. The owner chose this approach.
--   * AFTER INSERT, immediate (NOT deferrable). The guard is the deferred one and fires at COMMIT; this
--     capture fires at the statement, so the registration and reference exist before the guard checks
--     them. `message_attachments` is insert-only — no migration ever issues `update message_attachments`
--     (recorded in the 20270118120700 box) — so INSERT is the only direction a capture is needed; the
--     DELETE direction is already covered by `message_attachment_reference_cleanup` (20270118120700).
--   * register then attach, i.e. CALL THE PRIMITIVES. `register_attachment_object` creates the row
--     `reserved` (it cannot mark anything `uploaded`), then `attach_object_reference` — which P06-008
--     turned into the publish chokepoint — promotes it to `uploaded` because the catalog evidence exists,
--     and refuses `upload_not_confirmed` if it does not. This is deliberately NOT the direct-`uploaded`
--     insert group_photo uses: a message attachment goes through the same evidence gate P06-008 built.
--   * The evidence is already there. `send_message` calls `public.verified_chat_media` on the path
--     (20261009120000_media_messages.sql:229) and on a video thumbnail BEFORE the insert, which raises
--     `attachment_missing` (MC009) unless a live `chat-media` catalog row exists. So at capture time the
--     upload is confirmed and attach's promotion succeeds; a path that somehow lost its catalog row
--     between the check and the capture makes attach refuse and the whole send roll back — fail-closed.
--   * owner = the message sender: `select sender_id from public.messages where id = new.message_id`, the
--     same fact the backfill registers with (20270118120800:238 and :261) and equal to path segment 2
--     because `verified_chat_media` pins the path to the folder `<conversation>/<sender>/<client_id>/`.
--     It is read from the messages row rather than parsed from the path because sender_id is NOT NULL and
--     authoritative; inside `send_message` it also equals auth.uid(), so attach's owner-bound promotion
--     sees actor = owner and promotes rather than falling through to P06-007's owner guard.
--   * object_class is `message_attachment` for BOTH the primary and the thumbnail — there is no
--     `message_attachment_thumbnail` object class (20270118120500:112 admits eight and that is not one);
--     the thumbnail is distinguished by its reference_class `message_attachment_thumbnail`, exactly as
--     the backfill registers it (20270118120800:261 object, :221 reference) and as the guard's thumbnail
--     branch looks it up (20270118121200).
--   * subject key = `<message_id>/<position>`, byte-identical to the guard's
--     `new.message_id::text || '/' || new.position::text` and to attach_object_reference's documented
--     format, so the reference the capture writes is the one the guard reads.
--   * No drop-before-attach. group_photo drops the previous reference because a conversation has ONE
--     replaceable photo; a message attachment's subject `<message_id>/<position>` is unique and
--     insert-only, so there is never a previous reference for it. attach is idempotent
--     (`on conflict ... do nothing`), so a re-run registers nothing twice.
--   * mime/size: the primary passes the row's own `mime_type`/`size_bytes` (send_message filled them from
--     the catalog); the thumbnail passes NULL because message_attachments has no thumbnail mime/size
--     columns and a thumbnail with unknown metadata is legal (20270118120800:99) — attach's promotion
--     fills both from the catalog evidence anyway.
--
-- PRIVACY: the only `raise` this file can produce comes from the primitives it calls
-- (register_attachment_object, attach_object_reference) and carries a reason phrase and a class, never a
-- path, message id or account id, because a trigger's raise reaches the client through PostgREST — the
-- rule 20270118120700:355 set and P06-008 extended.
--
-- SCOPE BOUNDARIES: P06-007 owns reservation/expiry/owner-bound paths, P06-008 owns reserved→uploaded,
-- P06-010 owns the typed client failure. This file changes no existing function, table, column, policy or
-- trigger; the only change to an existing object is attaching ONE new trigger to message_attachments. It
-- does not open the gate, does not fix the INC-002 erasure paths, leaves SR-21 unmet and ADR 0070
-- Proposed.
--
-- RUNTIME ASSUMPTIONS listed for isolated verification (probe I), unverifiable without a server:
--   (a) an immediate AFTER INSERT trigger fires before a DEFERRABLE INITIALLY DEFERRED constraint trigger
--       on the same table, so the capture lands before the guard checks;
--   (b) a trigger fires for a row inserted by a SECURITY DEFINER function (send_message) regardless of
--       EXECUTE being revoked from every role — the same assumption class as the journal's P00-099 and
--       the guard's own;
--   (c) register then attach inside the capture promotes the row to `uploaded` within the same
--       transaction, so the deferred guard sees `uploaded` at commit.
-- =============================================================================================

-- 0. Fail closed if the gate is already open. The capture must be deployed INERT and verified before the
--    guard it feeds is switched on; applying it into a live gate would activate an unverified capture on
--    the next message sent.
do $$
declare
    v_gate text;
begin
    select cfg.value into v_gate
    from public.attachment_lifecycle_config cfg
    where cfg.key = 'attachment_reference_guard_enabled';

    if v_gate = 'true' then
        raise exception
            'P06-009: attachment_reference_guard_enabled is ''true''. Close the gate before applying '
            'this file, because it adds the message-attachment capture the live guard depends on and '
            'that capture must be verified inert first.';
    end if;
end;
$$;

-- 1. The capture.
create or replace function public.capture_message_attachment_reference()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_gate    text;
    v_subject text;
    v_owner   uuid;
    v_id      uuid;
    v_thumb   uuid;
begin
    select cfg.value into v_gate
    from public.attachment_lifecycle_config cfg
    where cfg.key = 'attachment_reference_guard_enabled';

    -- Closed unless explicitly 'true'; a missing row is also closed. Inert until the owner opens it.
    if v_gate is distinct from 'true' then
        return null;
    end if;

    -- The subject key the guard reads, byte-identical to enforce_message_attachment_registration.
    v_subject := new.message_id::text || '/' || new.position::text;

    -- The uploader is the message sender: NOT NULL, authoritative, and equal to path segment 2 because
    -- verified_chat_media pins the path to <conversation>/<sender>/<client_id>/.
    select m.sender_id into v_owner
    from public.messages m
    where m.id = new.message_id;

    -- Primary object: register (creates `reserved`), then attach — P06-008 promotes it to `uploaded`
    -- because verified_chat_media already proved the catalog row exists, and refuses if it does not.
    v_id := public.register_attachment_object(
        'chat-media', new.storage_path, 'message_attachment', v_owner,
        new.mime_type, new.size_bytes);
    perform public.attach_object_reference(v_id, 'message_attachment', v_subject);

    -- Thumbnail object, when present (a video poster frame). Same object_class; distinguished by its
    -- reference_class. NULL mime/size is legal and promotion fills them from the catalog evidence.
    if new.thumbnail_path is not null then
        v_thumb := public.register_attachment_object(
            'chat-media', new.thumbnail_path, 'message_attachment', v_owner, null, null);
        perform public.attach_object_reference(v_thumb, 'message_attachment_thumbnail', v_subject);
    end if;

    -- AFTER trigger: the return value is ignored, and null is the documented convention.
    return null;
end;
$$;

comment on function public.capture_message_attachment_reference() is
    'P06-009: registers a new message_attachments row''s object and thumbnail and attaches both '
    'references in the same transaction as the insert, so the deferred guard has something to verify. '
    'Gated by attachment_reference_guard_enabled (inert until opened); owner is the message sender; '
    'object_class message_attachment for both, reference_class message_attachment and '
    'message_attachment_thumbnail; subject <message_id>/<position>. Calls the P06-009 primitives, and '
    'P06-008''s attach promotes reserved to uploaded on confirmed evidence.';

-- 2. The trigger. `create trigger` has no IF NOT EXISTS, so drop first to stay re-runnable.
drop trigger if exists message_attachment_reference_capture on public.message_attachments;
create trigger message_attachment_reference_capture
    after insert on public.message_attachments
    for each row
    execute function public.capture_message_attachment_reference();

-- 3. Privileges. A trigger function is invoked by the trigger mechanism, not by callers; EXECUTE is
--    revoked from every role so no path can call it directly and bypass the row context. This relies on
--    PostgreSQL firing triggers regardless of EXECUTE privilege on the trigger function — assumption (b).
revoke execute on function public.capture_message_attachment_reference()
    from public, anon, authenticated, service_role;
