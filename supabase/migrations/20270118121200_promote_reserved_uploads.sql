-- =============================================================================================
-- P06-008 — Transition a reservation to `uploaded` only after ciphertext upload completion is
--           confirmed, and narrow P06-009's commit guard to `uploaded` as 20270118120700:299-301
--           requires
-- =============================================================================================
-- Acceptance this file is written against: **a partial upload is not published as a complete
-- attachment.** ADR 0070's lifecycle step 1 is the requirement behind it: "Create an owner-bound
-- upload reservation with a fresh, non-reused path. **Upload completion and metadata verification
-- transition it to uploaded; a partial upload is not a committed attachment.**"
--
-- THE TWO HOLES THIS FILE CLOSES, AND HOW EACH WAS FOUND
--   1. **A `reserved` row can never become `uploaded` today.** `register_attachment_object`
--      (20270118121100:168) says so in its own comment — "This function cannot mark anything
--      `uploaded`" — and every class capture inserts a *new* row as `'uploaded'` but leaves an
--      *existing* `reserved` row untouched (`on conflict ... do nothing`, with
--      20270118120900:280 recording "An existing reserved row is left reserved, because reserved to
--      uploaded is P06-008"). So once a client reserves a path, uploads to it and then triggers a
--      capture, the registry row stays `reserved` forever: it pollutes `upload_reservation_status()`
--      as a fake reservation, and P06-009's guard — which 20270118120700:299-301 tells us to narrow
--      to `uploaded` — would then refuse the very message whose bytes are already in Storage.
--   2. **`uploaded` is written without any completion evidence.** Every capture derives
--      `content_type`/`size_bytes`/`uploaded_at` from `storage.objects` and then writes
--      `'uploaded'` with `coalesce(v_uploaded, now())`, so a path with **no catalog row at all** is
--      still registered as a complete upload with NULL metadata (20270118120900:250-258,
--      20270118121000:345-353 and the four siblings). 20270118120800:255-262 does the same for
--      thumbnails on purpose, recording NULL mime and NULL size because "the poster frame's MIME type
--      and size are not recorded anywhere". That is precisely "a partial upload published as a
--      complete attachment".
--
-- WHAT "UPLOAD COMPLETION IS CONFIRMED" MEANS HERE, AND WHAT IT DELIBERATELY DOES NOT MEAN
--   Confirmed = **a live catalog row exists for that exact `(bucket_id, object_path)` carrying a
--   numeric, strictly positive size**, and — when the caller states the size it intended to upload —
--   that size equals the stated one. `storage.objects` is written by the Storage API when an object
--   is committed, so its presence with a real size is the only completion evidence this database
--   holds today. The metadata shape is not invented: it is the one every deployed capture already
--   reads — `metadata ->> 'mimetype'`, `metadata ->> 'size'` behind a `~ '^[0-9]+$'` guard, and
--   `created_at` (20270118120900:229-238).
--   Two catalog columns this deployment has but no deployed code reads are also part of the
--   predicate, because both mean "this row is not a live object": `archived_at is null` and
--   `not coalesce(is_delete_marker, false)`.
--   **Not** confirmed by a digest, a chunk count or a finalization tag. Those are P06-011 (idempotent
--   retry by reservation/object digest) and P06-012 (versioned manifest with digest, size, chunk
--   count, finalization tag); nothing here adds a column, a table or a vocabulary they own. The
--   optional expected-size parameter is the only forward-compatible hook, and it is additive.
--   **Evidence this predicate is not too strict for the data that exists** (measured read-only on
--   2026-11-10, project `wflcfgmqwymgqnuuxwqc`, 37 catalog rows): 37/37 have `metadata`, 37/37 have
--   a numeric `size`, **37/37 have size > 0**, 0 have size = 0, 37/37 have a mimetype, 37/37 have
--   `created_at`, `archived_at` is NULL on all 37, `is_delete_marker` is false on all 37, and there
--   are **0** duplicate `(bucket_id, name)` groups — per bucket avatars 4/4, chat-media 13/13,
--   link-previews 4/4, sticker-library 16/16. So the rule would not have downgraded or refused a
--   single object that exists in this database.
--
-- WHAT THIS FILE ADDS
--   1. `public.upload_completion_confirmed(text, text, bigint)` — read-only, the single home of the
--      predicate above, so there is no second copy to drift (the same reason P06-007 put the TTL in
--      `upload_reservation_ttl()`).
--   2. `public.promote_reserved_upload(uuid, bigint)` — the transition itself: owner-bound,
--      evidence-gated, idempotent, race-safe, returns a jsonb document and writes no other column.
--   3. `public.attach_object_reference(uuid, text, text)` **replaced** — same signature, same
--      idempotency, same fail-closed foreign key, one new step: when the object it is about to
--      publish is still `reserved`, it promotes it if completion is confirmed and **refuses** if it
--      is not. This is the publish chokepoint, chosen because it is the only function all six live
--      captures call (20270118120900:267, 20270118121000:359, :458, :560, :670, :780) and because
--      **no backfill calls it** — 20270118120800:245 and :268, 20270118120900:360 and
--      20270118121000:873-1054 all insert references directly, so no historical or reconciliation
--      path changes behaviour.
--   4. `public.enforce_message_attachment_registration()` **replaced and narrowed** — the change
--      20270118120700:299-301 assigned to this task: a committed message attachment must point at an
--      `uploaded` object (new token `not_uploaded`), and completion must be confirmed for the object
--      and for its thumbnail (new token `upload_not_confirmed`). Every existing token, the gate read,
--      the subject-key format, the reference checks and the deferred-trigger semantics are preserved
--      verbatim.
--
-- WHAT THIS FILE DELIBERATELY DOES **NOT** DO
--   * **No blanket "every `uploaded` row needs catalog evidence" trigger.** That was designed and
--     rejected, for two concrete reasons. (a) 20270118120800:255-262 registers backfilled thumbnails
--     as `uploaded` with NULL mime and NULL size *by design*, and 19 of the 37 live catalog rows have
--     no registry row while 5 registry rows have no catalog row — registry and catalog genuinely
--     diverge here, so a blanket rule would fight the backfill's documented intent. (b) A BEFORE
--     trigger that downgraded such a row to `reserved` would hand it to
--     `sweep_expired_upload_reservations`, which deletes expired `reserved` rows that have neither a
--     reference nor a catalog row — i.e. it would **delete registry rows**, against
--     20270118120500:143-149's "Rows are never deleted by design". The evidence rule is therefore
--     applied exactly where publication happens (attach, and the message commit guard) and only to
--     rows that are still `reserved`, never to rows already `uploaded`.
--   * **No rewrite of the six capture functions.** They keep writing `'uploaded'` for a new path;
--     §3 and §4 are what stop an unconfirmed object from being *published*. Rewriting ~600 lines of
--     deployed definer bodies to move one literal would add far more risk than it removes.
--   * **No new client-callable function.** `authenticated` still has EXECUTE on exactly two functions
--     — `reserve_upload_path` and `release_upload_reservation` — because promotion happens inside the
--     server-side capture that publishes the object, so no client needs to call it. Whether a client
--     should be able to promote eagerly (to stop the TTL clock before sending) is P06-011's design
--     question, not a grant added silently here.
--   * **No eligibility, no queue, no lease, no worker, no Storage API call, no cron, no digest, no
--     manifest, no chunk logic, no new lifecycle state and no new column.** Nothing here marks
--     anything `deletion_eligible`, nothing deletes a byte, and `attachment_objects_state_check`
--     (20270118120500:122-131) is untouched.
--   * **`object_generation` stays NULL** even though `storage.objects.version` is populated on all 37
--     live rows: 20270118120500:151-153 forbids enabling a worker on a guessed format, and copying a
--     column whose semantics are unverified into an "immutable Storage version identity" field would
--     be exactly that guess. `physical_state` is likewise never written — that is the worker's.
--   * **`reservation_expires_at` is kept, not cleared, on promotion.** The CHECK added by P06-007 is
--     one-directional (`lifecycle_state <> 'reserved' or reservation_expires_at is not null`), so an
--     `uploaded` row may carry the window it was granted — observed live on 2026-11-10 as probe G's
--     G38a. Keeping it preserves the audit trail, and nothing can misread it: the sweeper iterates
--     `lifecycle_state = 'reserved'` rows only (20270118121100:676, :706) and every counter in
--     `upload_reservation_status()` filters on `reserved` (:589-631), so a promoted row leaves the
--     reservation report the moment it is promoted.
--
-- WHO MAY PROMOTE, AND WHY IT IS NOT AN ORACLE
--   Owner-bound with the same three-way rule the deployed P06-007 reference guard uses
--   (20270118121100:530-556), so the two functions can never disagree about a row:
--     * `auth.uid()` NULL — a service_role call from an Edge Function, a definer capture trigger or
--       operator SQL — may promote (the acceptance is about accounts, not about server-side writes);
--     * `owner_uuid` NULL — an ownerless row, which both link-preview classes are by design — may be
--       promoted, because there is no account to violate;
--     * a **different** account may not, and gets the *same* text as a non-existent id
--       (`unknown_or_not_yours`), so promotion is no more an existence oracle than
--       `release_upload_reservation` is — the property probe G verified as G42 = G43.
--   §3 deliberately does **not** raise for a cross-account caller: it leaves the row `reserved` and
--   lets P06-007's `AFTER INSERT` trigger produce its existing `reservation guard: owner_mismatch`
--   token (observed live as G36), so this file adds neither a second refusal text for the same act
--   nor a way to distinguish "not yours" from "not confirmed".
--   Consequence worth recording for P06-009: because promotion is owner-bound, an admin publishing
--   **somebody else's** still-reserved upload (for example setting a group photo that another member
--   reserved and uploaded) is refused by P06-007's trigger. That is the deployed acceptance working,
--   not a regression — but it does mean a "one member uploads, another publishes" flow needs either
--   the uploader to publish, or a server-side promotion first. No such policy is invented here.
--
-- EVERY CONSTRAINT ON `attachment_objects` WAS READ BEFORE THE UPDATE IN §2 WAS WRITTEN, because a
-- CHECK another migration owns is exactly how a new primitive breaks an existing one (P06-007 hit
-- this: its own new CHECK would have made every `register_attachment_object` insert fail). All eight
-- live CHECKs, and why a promotion satisfies each:
--   * `attachment_objects_state_check` — `'uploaded'` is one of the 7 published values; no value is
--     added, renamed or removed here.
--   * `attachment_objects_uploaded_at_check` (`lifecycle_state = 'reserved' or uploaded_at is not
--     null`) — §2 always writes `uploaded_at`, with `now()` as the last coalesce arm, so the promoted
--     row can never violate it. This is the constraint that makes "transition to uploaded" a two-column
--     write rather than a one-column one.
--   * `attachment_objects_reservation_expiry_check` — one-directional, so keeping the expiry on an
--     `uploaded` row is legal (observed live as probe G's G38a).
--   * `attachment_objects_confirmed_at_check` — `deleted_confirmed` is false and
--     `deletion_confirmed_at` stays NULL, so both sides remain false.
--   * `attachment_objects_physical_state_check` — constrains the **value set** only
--     (`unknown`/`confirmed`/`missing`/`failed`), not its relation to `lifecycle_state`, so leaving
--     `physical_state` untouched cannot violate it. It stays `'unknown'`: confirming a physical state
--     is the worker's, and a catalog row is not a physical confirmation.
--   * `attachment_objects_size_check` — the evidence predicate requires size > 0, so the value written
--     satisfies `>= 0` strictly.
--   * `attachment_objects_class_check` and `attachment_objects_max_size_check` — neither column is
--     written.
-- `public.attachment_objects` also carries **no trigger at all** (0 non-internal triggers, measured
-- live on 2026-11-10), so §2's UPDATE cannot re-enter §3, and the only trigger this file interacts
-- with is P06-007's `AFTER INSERT` on `attachment_object_references`, which §3 fires by design.
--
-- PRIVACY OF ERROR TEXT. Every `raise` below carries a reason token and at most a reference class —
-- never a path, an object id, a size, a conversation id or a user id — because a trigger's or a
-- definer function's `raise` reaches the client verbatim through PostgREST. That is the rule
-- 20270118120700:355 states, and probe G confirmed live that `pg_exception_detail` and
-- `pg_exception_hint` are empty on every refusal, so nothing is emitted here either.
--
-- GATED BY THE SAME SINGLE KEY as P06-005/006/007/009
-- (`attachment_lifecycle_config.attachment_reference_guard_enabled`, read as `is distinct from
-- 'true'`, so a missing row is also closed). §4's narrowing lives inside the already-gated guard, so
-- it changes nothing while the gate is closed. §3 is **not** gated, exactly like the P06-007 reference
-- trigger's owner check is not: it can only act on a `reserved` row, and the only way to create one
-- is `reserve_upload_path` or `register_attachment_object`, neither of which any deployed caller
-- invokes yet — so there is no `reserved` row for it to act on until a client is wired up. Live on
-- 2026-11-10: registry 23 rows, **all `uploaded`**, `reserved` count **0**, `message_attachments`
-- **0 rows**, gate `'false'`. Applying this file therefore changes no observable behaviour of
-- anything deployed, and it is the precondition 20270118120700:299-301 demands **before** the gate is
-- opened. Expand → compatible clients → controlled new writes → contract: this is still the expand
-- step, and the contract step (deleting the "reserved is accepted for now" latitude) is §4.
--
-- PRE-APPLY CHECK (read-only; run all three before `supabase db push`). Expected on 2026-11-10:
--     select value from public.attachment_lifecycle_config
--      where key = 'attachment_reference_guard_enabled';                        -- 'false'
--     select count(*) from public.attachment_objects
--      where lifecycle_state = 'reserved';                                      -- 0
--     select count(*) from public.message_attachments;                          -- 0
-- All three name only objects that already exist. A `'true'` gate means the guard is live and §4
-- would start refusing message commits immediately, which is why §0 fails closed rather than
-- narrowing behind an open gate.
--
-- IDEMPOTENCY AND DEPLOYMENT. This file contains **no `create trigger` and no `add constraint`** —
-- only four `create or replace function` statements and `revoke`/`grant` pairs — so unlike
-- 20270118121100 every statement in it is idempotent and a push that fails part-way can be re-run
-- after reading the error. `create or replace function` preserves an existing ACL, so the deployed
-- grants on `attach_object_reference` and on the guard are not disturbed; the two new functions get
-- explicit ACLs in §5. Applying this file is still a separate, explicitly owner-approved
-- `supabase db push`: a migration file in this repository is never evidence of live state.
-- =============================================================================================


-- ---------------------------------------------------------------------------------------------
-- 0. Fail closed: do not narrow a guard that is currently enabled
-- ---------------------------------------------------------------------------------------------
-- Narrowing §4 while the gate is open would begin refusing message commits in the same instant the
-- migration lands, with no observation in between. The owner can open the gate afterwards as its own
-- approved step (and 20270118120700:299-301 makes this file the precondition for doing so).

do $$
declare
    v_gate text;
begin
    select cfg.value into v_gate
    from public.attachment_lifecycle_config cfg
    where cfg.key = 'attachment_reference_guard_enabled';

    if v_gate = 'true' then
        raise exception
            'P06-008: attachment_reference_guard_enabled is ''true''. Close the gate before applying '
            'this file, because it narrows the live message-attachment guard to lifecycle_state = '
            '''uploaded'' plus confirmed completion evidence.';
    end if;
end;
$$;


-- ---------------------------------------------------------------------------------------------
-- 1. The completion predicate, in exactly one place
-- ---------------------------------------------------------------------------------------------
-- SQL rather than plpgsql because it is a pure read with no branching: one `exists`, no writes, and
-- no row leaves this function except as a boolean. SECURITY DEFINER with an empty search_path like
-- every other primitive here, because `storage.objects` is read by captures that already run as the
-- function owner and because an unqualified name must never resolve through a caller's path.

create or replace function public.upload_completion_confirmed(
    p_bucket_id           text,
    p_object_path         text,
    p_expected_size_bytes bigint default null
) returns boolean
language sql
security definer
set search_path = ''
stable
as $$
    select exists (
        select 1
        from storage.objects object
        where object.bucket_id = p_bucket_id
          and object.name      = p_object_path
          -- Both mean "not a live object" in this deployment; no deployed code reads them yet, and
          -- both are NULL/false on all 37 live rows (measured 2026-11-10).
          and object.archived_at is null
          and not coalesce(object.is_delete_marker, false)
          -- The same numeric guard every capture uses before casting (20270118120900:230-232).
          and coalesce(object.metadata ->> 'size', '') ~ '^[0-9]+$'
          and (object.metadata ->> 'size')::bigint > 0
          and (p_expected_size_bytes is null
               or (object.metadata ->> 'size')::bigint = p_expected_size_bytes)
    );
$$;

comment on function public.upload_completion_confirmed(text, text, bigint) is
    'P06-008: the single definition of "this ciphertext upload is confirmed complete". True iff a live
    storage.objects row exists for that exact (bucket_id, object_path) — not archived, not a delete
    marker — carrying a numeric size strictly greater than zero, and equal to p_expected_size_bytes
    when the caller states one. Reads the catalog and nothing else; writes nothing; exposes no path,
    id or account. Not a digest, chunk-count or manifest check: those are P06-011 and P06-012.';


-- ---------------------------------------------------------------------------------------------
-- 2. The transition itself
-- ---------------------------------------------------------------------------------------------

create or replace function public.promote_reserved_upload(
    p_object_id           uuid,
    p_expected_size_bytes bigint default null
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_bucket   text;
    v_path     text;
    v_state    text;
    v_owner    uuid;
    v_uploaded timestamptz;
    v_size     bigint;
    v_type     text;
    v_actor    uuid;
    v_evidence_size bigint;
    v_evidence_type text;
    v_evidence_at   timestamptz;
    v_rows     integer;
    v_kept     timestamptz;
begin
    if p_object_id is null then
        raise exception 'promote_reserved_upload: object id is required';
    end if;

    select o.bucket_id, o.object_path, o.lifecycle_state, o.owner_uuid,
           o.uploaded_at, o.size_bytes, o.content_type
      into v_bucket, v_path, v_state, v_owner, v_uploaded, v_size, v_type
    from public.attachment_objects o
    where o.id = p_object_id;

    -- `found` is read before anything else runs: a later assignment is not supposed to disturb it, but
    -- relying on that subtlety in a security check is not worth saving two lines.
    if not found then
        raise exception 'promote_reserved_upload: unknown_or_not_yours';
    end if;

    -- One token for "does not exist" and "is not yours", so this function is not an existence oracle
    -- for object ids. The same decision release_upload_reservation made, which probe G verified as
    -- G42 = G43 (byte-identical text).
    v_actor := (select auth.uid());
    if v_actor is not null and v_owner is not null and v_actor <> v_owner then
        raise exception 'promote_reserved_upload: unknown_or_not_yours';
    end if;

    if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                   'deleted_confirmed', 'quarantined') then
        raise exception 'promote_reserved_upload: deletable_state';
    end if;

    -- Idempotent: a second call reports the row it finds instead of failing or re-writing it.
    if v_state = 'uploaded' then
        return jsonb_build_object(
            'promoted', false,
            'reason', 'already_uploaded',
            'object_id', p_object_id,
            'lifecycle_state', v_state,
            'uploaded_at', v_uploaded
        );
    end if;

    if v_state <> 'reserved' then
        -- Unreachable while attachment_objects_state_check holds the published vocabulary: every
        -- other value is a deletion or held state and was refused above. Written anyway so a future
        -- state cannot be silently promoted by this function.
        return jsonb_build_object(
            'promoted', false,
            'reason', 'state_not_promotable',
            'object_id', p_object_id,
            'lifecycle_state', v_state
        );
    end if;

    -- The evidence read. Kept separate from upload_completion_confirmed only to carry the observed
    -- values into the row and the report; the accept/refuse decision is the same predicate, and the
    -- filters below must stay identical to it or the two would drift.
    select case when coalesce(object.metadata ->> 'size', '') ~ '^[0-9]+$'
                    then (object.metadata ->> 'size')::bigint end,
           object.metadata ->> 'mimetype',
           object.created_at
      into v_evidence_size, v_evidence_type, v_evidence_at
    from storage.objects object
    where object.bucket_id = v_bucket
      and object.name      = v_path
      and object.archived_at is null
      and not coalesce(object.is_delete_marker, false)
    order by object.created_at desc
    limit 1;

    if v_evidence_size is null or v_evidence_size <= 0 then
        -- No committed object, or one recorded as zero bytes: a partial or absent upload. This is the
        -- refusal the acceptance criterion is about, so it is a distinct token from a size mismatch.
        raise exception 'promote_reserved_upload: upload_not_confirmed';
    end if;

    if p_expected_size_bytes is not null and p_expected_size_bytes <> v_evidence_size then
        -- The caller stated how many bytes it uploaded and the catalog disagrees: truncated, appended
        -- or replaced. Reason token only — the sizes themselves stay inside the database.
        raise exception 'promote_reserved_upload: size_mismatch';
    end if;

    -- `and lifecycle_state = ''reserved''` makes a concurrent promotion lose cleanly instead of
    -- overwriting the winner: the second caller updates zero rows and then reports what it finds.
    update public.attachment_objects
       set lifecycle_state = 'uploaded',
           -- A capture may already have recorded the catalog's own creation time; never move it
           -- backwards, and never invent one.
           uploaded_at     = coalesce(v_uploaded, v_evidence_at, now()),
           -- Fill only what is missing. An observed value already on the row was written by a capture
           -- that read the same catalog, so overwriting it would lose nothing but add a second
           -- opinion of the same fact.
           size_bytes      = coalesce(v_size, v_evidence_size),
           content_type    = coalesce(nullif(v_type, ''), v_evidence_type),
           state_changed_at = now(),
           -- reservation_expires_at is deliberately NOT cleared: the P06-007 CHECK is
           -- one-directional, the sweeper and every status counter filter on `reserved`, and the
           -- window that was granted is part of the row's history.
           reservation_expires_at = reservation_expires_at
     where id = p_object_id
       and lifecycle_state = 'reserved';

    get diagnostics v_rows = row_count;

    if v_rows = 0 then
        select o.lifecycle_state, o.uploaded_at into v_state, v_uploaded
        from public.attachment_objects o
        where o.id = p_object_id;
        return jsonb_build_object(
            'promoted', false,
            'reason', 'promoted_concurrently',
            'object_id', p_object_id,
            'lifecycle_state', v_state,
            'uploaded_at', v_uploaded
        );
    end if;

    -- Re-read rather than report what we intended to write: the row is the authority, and it is also
    -- the only way `uploaded_at` in the report can match the value that was actually stored.
    select o.uploaded_at, o.reservation_expires_at into v_uploaded, v_kept
    from public.attachment_objects o
    where o.id = p_object_id;

    return jsonb_build_object(
        'promoted', true,
        'object_id', p_object_id,
        'lifecycle_state', 'uploaded',
        'uploaded_at', v_uploaded,
        'evidence_size_bytes', v_evidence_size,
        'expected_size_bytes', p_expected_size_bytes,
        'evidence_content_type', v_evidence_type,
        'reservation_expires_at_kept', v_kept
    );
end;
$$;

comment on function public.promote_reserved_upload(uuid, bigint) is
    'P06-008: the reserved -> uploaded transition. Owner-bound exactly like the P06-007 reference
    guard (a NULL auth.uid() or a NULL owner_uuid may promote, a different account may not and cannot
    tell "not yours" from "does not exist"). Refuses unless upload_completion_confirmed''s evidence
    exists, and refuses a stated size the catalog contradicts. Writes lifecycle_state, uploaded_at,
    size_bytes, content_type and state_changed_at only — never object_generation (format unverified,
    20270118120500:151-153), never physical_state (the worker''s), never reservation_expires_at.
    Idempotent and race-safe. Marks nothing deletion_eligible, calls no Storage API, deletes nothing.';


-- ---------------------------------------------------------------------------------------------
-- 3. The publish chokepoint: a reference is never attached to an unconfirmed reservation
-- ---------------------------------------------------------------------------------------------
-- Faithful reproduction of 20270118120700:201-221 — same signature, same null refusal, same
-- idempotent insert, same fail-closed foreign key — with one new step before the insert.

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
                raise exception 'attach_object_reference: upload_not_confirmed (%)', p_reference_class;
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

comment on function public.attach_object_reference(uuid, text, text) is
    'P06-009 capture primitive. Idempotent reference insert for the same transaction as the relational
    change. For a message attachment the reference id is ''<message_id>/<position>'', matching the format
    documented on attachment_object_references.reference_id, and the thumbnail is a separate row with
    class message_attachment_thumbnail.
    P06-008 addition: when the object being published is still `reserved`, the reference is attached
    only after the row has been promoted on confirmed completion evidence, and is refused with
    `upload_not_confirmed` when that evidence is absent — so a partial upload cannot become reachable.
    Acts on `reserved` rows only, promotes only for the owner or for a write with no client identity,
    and leaves a cross-account attempt to P06-007''s owner_mismatch trigger. No backfill calls this
    function, so no historical or reconciliation path changes.';


-- ---------------------------------------------------------------------------------------------
-- 4. The narrowing 20270118120700:299-301 assigned to this task
-- ---------------------------------------------------------------------------------------------
-- Faithful reproduction of 20270118120700:264-347 with the "reserved is accepted for now" latitude
-- removed. Gate read, subject-key format, deletable-state tokens, reference checks, thumbnail branch
-- and `return null` are unchanged; `not_uploaded` is raised only after `deletable_state`, so every
-- previously published token still means what it meant.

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
    if v_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                   'deleted_confirmed', 'quarantined') then
        raise exception 'attachment guard: deletable_state (message_attachment)';
    end if;
    -- P06-008: the latitude 20270118120700:299-301 recorded is now removed. A message may not commit
    -- against a reservation, because a reservation is by definition an object whose ciphertext upload
    -- was never confirmed. Promotion is the only way past this, and promotion requires evidence.
    if v_state is distinct from 'uploaded' then
        raise exception 'attachment guard: not_uploaded (message_attachment)';
    end if;
    -- And `uploaded` alone is not enough: the row must still be backed by a committed catalog object.
    -- This is the acceptance criterion at the commit boundary, which is where "published" happens.
    if not public.upload_completion_confirmed('chat-media', new.storage_path) then
        raise exception 'attachment guard: upload_not_confirmed (message_attachment)';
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
        if v_state is distinct from 'uploaded' then
            raise exception 'attachment guard: not_uploaded (message_attachment_thumbnail)';
        end if;
        if not public.upload_completion_confirmed('chat-media', new.thumbnail_path) then
            raise exception 'attachment guard: upload_not_confirmed (message_attachment_thumbnail)';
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
    client through PostgREST. Ownership checking and the typed client failure are P06-010, not this.
    P06-008 narrowing: `reserved` is no longer accepted. The object and its thumbnail must both be
    `uploaded` (token not_uploaded) and both be backed by a committed storage.objects row with a
    positive size (token upload_not_confirmed), so a partial upload cannot be published as a complete
    attachment. This is the narrowing 20270118120700:299-301 required before the gate is enabled.';


-- ---------------------------------------------------------------------------------------------
-- 5. Privileges
-- ---------------------------------------------------------------------------------------------
-- The same shape as 20270118120700:412-420: capture primitives are not client-callable. Note that
-- `create or replace function` preserves an existing ACL, so the deployed grants on
-- attach_object_reference (service_role only) and on the guard are untouched by §3 and §4; only the
-- two new functions need one, and both get the narrowest useful ACL.

revoke execute on function public.upload_completion_confirmed(text, text, bigint)
    from public, anon, authenticated;
grant execute on function public.upload_completion_confirmed(text, text, bigint)
    to service_role;

revoke execute on function public.promote_reserved_upload(uuid, bigint)
    from public, anon, authenticated;
grant execute on function public.promote_reserved_upload(uuid, bigint)
    to service_role;

-- Re-asserted, not changed: attach_object_reference stays a server-side primitive, and P06-008 adds
-- no client-callable function. `authenticated` keeps EXECUTE on exactly reserve_upload_path and
-- release_upload_reservation.
revoke execute on function public.attach_object_reference(uuid, text, text)
    from public, anon, authenticated;
grant execute on function public.attach_object_reference(uuid, text, text)
    to service_role;
