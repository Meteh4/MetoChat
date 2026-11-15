-- Copyright MetoChat contributors.
-- P06-009: capture object references in the same server transaction as the change that uses them.
--
-- PROBLEM
--   P06-002 registered object identity and P06-003 registered references, but nothing yet ties either
--   write to the relational change that makes an object reachable. Until it does, the invariant ADR 0070
--   proposes -- "capture/queue and the relational transition commit together, or neither does" -- is a
--   convention that every future caller has to remember. Conventions are how INC-002 happened: each
--   erasure path re-derived its own notion of "referenced" at call time, and three of them got it wrong.
--
--   The write path this must cover is narrow and verified: every `insert into message_attachments` in the
--   migration history belongs to `public.send_message` (eight successive definitions, latest in
--   `20261106120000_link_previews.sql`), and no migration ever issues `update message_attachments`, so
--   attachment rows are insert-only and their `storage_path`/`thumbnail_path` never change. Deletions of
--   attachment rows do exist (message deletion in four migrations), so the reference must be dropped in
--   the same transaction too, or references leak and objects never become eligible.
--
-- WHAT THIS DOES
--   1. Three primitives that a writer calls INSIDE its own transaction, so their effects commit or roll
--      back atomically with the message row: `register_attachment_object`, `attach_object_reference`,
--      `drop_object_references`. All are idempotent, so a retry of the same transaction cannot create
--      duplicate registry entries or duplicate references.
--   2. A **deferred constraint trigger** on `message_attachments` that verifies the invariant AT COMMIT:
--      every attachment row must point at a registered object that is not in a deletion or held state, and
--      a reference row must exist for it (and for its thumbnail when present). Deferred is deliberate --
--      it makes the check order-independent inside the transaction, so a writer may insert the attachment
--      row before or after registering the object, and it also closes the race where an object is marked
--      deletion-eligible between registration and commit. The acceptance criterion is about a *committed*
--      message, and this checks exactly that.
--   3. An AFTER DELETE trigger that drops the removed subject's reference rows in the same transaction.
--      Dropping a reference is NOT deletion permission: no eligibility transition happens here.
--   4. A dedicated gate table `attachment_lifecycle_config` with one key,
--      `attachment_reference_guard_enabled`, seeded `'false'`. This follows the pattern the deployed
--      retention guard established (an allowed-key CHECK plus a closed default) but does NOT touch
--      `retention_config`, whose key constraint belongs to a deployed migration.
--
-- GATED OFF, AND WHY
--   ADR 0070's rollout order is expand -> compatible clients -> gated writes -> reviewed contract. This
--   file is the expand step plus a gate that is closed. `public.send_message` does not call the primitives
--   yet, so if the guard were enabled today every media message send would fail. Enabling it requires, in
--   order: the writer updated to capture in the same transaction (P06-007/P06-008 own reservation and the
--   uploaded transition), the deferred-trigger behaviour verified in an isolated environment, and separate
--   explicit owner approval. Nothing here enables it and no procedure in this repository flips it.
--
-- WHAT THIS DOES NOT DO
--   * It does not modify `send_message` or any other existing function, table, column or policy. The only
--     change to an existing object is attaching two triggers to `message_attachments`.
--   * It implements no ownership check and no typed client failure -- rejecting a commit when a reference
--     is missing **or owned incorrectly**, with a failure the client sees before "sent", is P06-010.
--   * It implements no reservation, expiry or owner-bound path (P06-007) and no reserved->uploaded
--     transition (P06-008). `register_attachment_object` can therefore only create a row in state
--     `reserved`; it deliberately cannot mark anything uploaded, so it cannot pre-empt P06-008.
--   * No backfill (P06-004), no group-photo or other-class registration (P06-005/P06-006), no queue,
--     lease, worker, Storage API call, eligibility transition or reconciliation.
--   * No expiry, grace, retry or URL-lifetime value. ADR 0070 stays Proposed and its open decisions stay
--     open. The three INC-002 erasure paths are untouched (P06-036/P06-038/P06-061) and SR-21 stays unmet.
--   * It is not evidence that erasure works, and it makes no product claim.
--
-- KNOWN COST OF THE CLOSED GATE, STATED RATHER THAN HIDDEN
--   "Gated off" is not "zero cost". Both triggers are attached as soon as this file is applied, so each
--   inserted attachment row registers a deferred event and each deleted row fires the cleanup trigger, and
--   both do one indexed single-row lookup of the gate before returning. For an album that is at most ten
--   rows per message. The cost is small but it is real and it exists before anyone approves anything.
--
-- ERROR TEXT CARRIES NO PATHS AND NO IDENTIFIERS
--   A `raise exception` inside a trigger propagates to the caller through PostgREST, so the messages below
--   carry only a stable reason token (`missing_registry`, `deletable_state`, `missing_reference`) and the
--   reference class. Object paths, message ids and account ids are deliberately absent: ADR 0070 treats
--   paths as metadata that must not be exported into client-visible output, and an error string is exactly
--   such an export.
--
-- PRIVACY
--   No message content, plaintext, content key, token or signed URL is read, stored, logged or raised
--   here. The guard reads only `storage_path`/`thumbnail_path` metadata that already exists on the row.
--
-- VALIDATION STATUS: WRITTEN, NOT EXECUTED ANYWHERE. Static checks and their limits are in the commit
-- message and AUDIT-075 (docs/qa/e2ee-owner-handoff.md). Applying this file is a separate owner action
-- requiring its own explicit approval, and it DEPENDS ON P06-002 and P06-003 being applied first: the
-- primitives and triggers reference both tables, so applying this alone fails on unresolved relations.
-- A syntax parse cannot detect that ordering.
--
-- ASSUMPTIONS THAT MUST BE VERIFIED IN AN ISOLATED ENVIRONMENT BEFORE ANY ENABLEMENT
--   * that a DEFERRABLE INITIALLY DEFERRED constraint trigger fires at commit and that its failure rolls
--     back the whole transaction, including rows written by a SECURITY DEFINER function;
--   * that revoking EXECUTE on a trigger function does not stop the trigger firing for client-role writes
--     (the same uncertainty the journal migration recorded for P00-099);
--   * that `on conflict on constraint attachment_object_references_key` resolves the named constraint as
--     written on PostgreSQL 17.
-- None of these is verifiable without a server, and none is assumed away below.

-- ---------------------------------------------------------------------------------------------
-- 1. Gate table
-- ---------------------------------------------------------------------------------------------

create table if not exists public.attachment_lifecycle_config (
    key        text primary key check (key in (
        'attachment_reference_guard_enabled'
    )),
    value      text not null,
    updated_at timestamptz not null default now(),
    updated_by uuid references public.profiles (id) on delete set null
);

comment on table public.attachment_lifecycle_config is
    'P06-009 gate for the attachment reference guard. Follows the retention_config pattern (allowed-key
    CHECK plus a closed default) but is a separate table, because retention_config''s key constraint
    belongs to a deployed migration and attachment lifecycle is not a retention setting. Seeded to
    ''false'': the guard is CLOSED until the writer captures references in the same transaction, the
    deferred-trigger behaviour is verified in an isolated environment, and the owner approves enablement.
    A missing row is also treated as closed, so a config accident cannot break message sending; the cost
    is that enablement always requires an explicit row.';

alter table public.attachment_lifecycle_config enable row level security;

revoke all on public.attachment_lifecycle_config from public, anon, authenticated;
grant select, insert, update on public.attachment_lifecycle_config to service_role;
-- No delete: the gate must not be removable, only settable.

insert into public.attachment_lifecycle_config (key, value, updated_by)
values ('attachment_reference_guard_enabled', 'false', null)
on conflict (key) do nothing;

-- ---------------------------------------------------------------------------------------------
-- 2. Capture primitives — called inside the writer's own transaction
-- ---------------------------------------------------------------------------------------------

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
            raise exception 'register_attachment_object: path is in a deletion or held state';
        end if;
        return v_id;
    end if;

    -- New registrations start at `reserved` only. This function cannot mark anything `uploaded`: that
    -- transition is P06-008's and requires confirmed ciphertext upload completion.
    begin
        insert into public.attachment_objects (
            bucket_id, object_path, object_class, owner_uuid,
            content_type, size_bytes, lifecycle_state
        ) values (
            p_bucket_id, p_object_path, p_object_class, p_owner_uuid,
            p_content_type, p_size_bytes, 'reserved'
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
                raise exception 'register_attachment_object: path is in a deletion or held state';
            end if;
            return v_id;
    end;
end;
$$;

comment on function public.register_attachment_object(text, text, text, uuid, text, bigint) is
    'P06-009 capture primitive. Idempotent on (bucket_id, object_path); returns the registry object id.
    Call it INSIDE the same transaction as the relational change that makes the object reachable, so the
    capture commits or rolls back with it. New rows are always `reserved`; marking anything `uploaded` is
    P06-008 and is deliberately impossible here. Refuses paths already in a deletion or held state.';

create or replace function public.attach_object_reference(
    p_object_id       uuid,
    p_reference_class text,
    p_reference_id    text
) returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
    if p_object_id is null or p_reference_class is null or p_reference_id is null then
        raise exception 'attach_object_reference: object, class and reference id are required';
    end if;

    -- The foreign key on object_id is the fail-closed part: a reference to an unregistered object raises
    -- here rather than creating a dangling claim.
    insert into public.attachment_object_references (object_id, reference_class, reference_id)
    values (p_object_id, p_reference_class, p_reference_id)
    on conflict on constraint attachment_object_references_key do nothing;
end;
$$;

comment on function public.attach_object_reference(uuid, text, text) is
    'P06-009 capture primitive. Idempotent reference insert for the same transaction as the relational
    change. For a message attachment the reference id is ''<message_id>/<position>'', matching the format
    documented on attachment_object_references.reference_id, and the thumbnail is a separate row with
    class message_attachment_thumbnail.';

create or replace function public.drop_object_references(
    p_reference_class text,
    p_reference_id    text
) returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_count integer;
begin
    if p_reference_class is null or p_reference_id is null then
        raise exception 'drop_object_references: class and reference id are required';
    end if;

    delete from public.attachment_object_references
    where reference_class = p_reference_class
      and reference_id = p_reference_id;

    get diagnostics v_count = row_count;
    return v_count;
end;
$$;

comment on function public.drop_object_references(text, text) is
    'P06-009 capture primitive for the removal direction: drops every reference held by one subject row,
    in the same transaction as the relational delete that doomed it. Returns the number of rows removed.
    Dropping the last reference is NOT deletion permission -- no eligibility transition, queue entry or
    Storage call happens here, and none may be inferred from a zero reference count without the reviewed
    lifecycle steps that follow.';

-- ---------------------------------------------------------------------------------------------
-- 3. Commit-time invariant on message attachments
-- ---------------------------------------------------------------------------------------------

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
        raise exception 'attachment guard: missing_registry (message_attachment)';
    end if;
    -- `reserved` is accepted for now only because no reserved->uploaded transition exists yet. Narrowing
    -- this to `uploaded` is P06-008's decision and must happen before the gate is enabled, otherwise a
    -- message can commit against an object whose ciphertext upload was never confirmed.
    if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                   'deleted_confirmed', 'quarantined') then
        raise exception 'attachment guard: deletable_state (message_attachment)';
    end if;

    select id into v_ref
    from public.attachment_object_references
    where object_id = v_id
      and reference_class = 'message_attachment'
      and reference_id = v_subject;
    if v_ref is null then
        raise exception 'attachment guard: missing_reference (message_attachment)';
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
            raise exception 'attachment guard: missing_registry (message_attachment_thumbnail)';
        end if;
        if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                       'deleted_confirmed', 'quarantined') then
            raise exception 'attachment guard: deletable_state (message_attachment_thumbnail)';
        end if;

        select id into v_ref
        from public.attachment_object_references
        where object_id = v_id
          and reference_class = 'message_attachment_thumbnail'
          and reference_id = v_subject;
        if v_ref is null then
            raise exception 'attachment guard: missing_reference (message_attachment_thumbnail)';
        end if;
    end if;

    -- AFTER trigger: the return value is ignored, and null is the documented convention.
    return null;
end;
$$;

comment on function public.enforce_message_attachment_registration() is
    'P06-009 commit-time invariant for message attachments: a committed attachment row must point at a
    registered object that is not in a deletion or held state, and a reference row must exist for it (and
    for its thumbnail when present). Runs as a DEFERRABLE INITIALLY DEFERRED constraint trigger, so it is
    order-independent within the transaction and also catches an object marked deletion-eligible between
    registration and commit. Gated by attachment_reference_guard_enabled and closed by default. Raises
    reason tokens only -- no path, message id or account id, because trigger exception text reaches the
    client through PostgREST. Ownership checking and the typed client failure are P06-010, not this.';

create or replace function public.sync_message_attachment_reference_removal()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_guard   text;
    v_subject text;
begin
    select value into v_guard
    from public.attachment_lifecycle_config
    where key = 'attachment_reference_guard_enabled';

    if v_guard is distinct from 'true' then
        return null;
    end if;

    v_subject := old.message_id::text || '/' || old.position::text;

    -- Both classes share one subject key, so one statement covers the attachment and its thumbnail.
    delete from public.attachment_object_references
    where reference_class in ('message_attachment', 'message_attachment_thumbnail')
      and reference_id = v_subject;

    return null;
end;
$$;

comment on function public.sync_message_attachment_reference_removal() is
    'P06-009 removal direction: drops the deleted attachment row''s references in the same transaction as
    the delete, so references cannot outlive the subject that made an object reachable and leak the object
    out of eligibility forever. Does NOT change any lifecycle_state and does NOT make the object deletable.
    Gated by attachment_reference_guard_enabled and closed by default.';

-- `create constraint trigger` has no IF NOT EXISTS, so both are dropped first to keep this file
-- re-runnable in an environment where a previous attempt partially applied.
drop trigger if exists message_attachment_registration_guard on public.message_attachments;
create constraint trigger message_attachment_registration_guard
    after insert on public.message_attachments
    deferrable initially deferred
    for each row
    execute function public.enforce_message_attachment_registration();

drop trigger if exists message_attachment_reference_cleanup on public.message_attachments;
create trigger message_attachment_reference_cleanup
    after delete on public.message_attachments
    for each row
    execute function public.sync_message_attachment_reference_removal();

-- ---------------------------------------------------------------------------------------------
-- 4. Privileges
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.register_attachment_object(text, text, text, uuid, text, bigint)
    from public, anon, authenticated;
grant execute on function public.register_attachment_object(text, text, text, uuid, text, bigint)
    to service_role;

revoke execute on function public.attach_object_reference(uuid, text, text)
    from public, anon, authenticated;
grant execute on function public.attach_object_reference(uuid, text, text)
    to service_role;

revoke execute on function public.drop_object_references(text, text)
    from public, anon, authenticated;
grant execute on function public.drop_object_references(text, text)
    to service_role;

-- Trigger functions are invoked by the trigger mechanism, not by callers. EXECUTE is revoked from every
-- role including service_role so that no path can call them directly and bypass the row context; this
-- relies on PostgreSQL firing triggers regardless of EXECUTE privilege on the trigger function, which is
-- one of the assumptions listed in the header for verification in an isolated environment.
revoke execute on function public.enforce_message_attachment_registration()
    from public, anon, authenticated, service_role;
revoke execute on function public.sync_message_attachment_reference_removal()
    from public, anon, authenticated, service_role;
