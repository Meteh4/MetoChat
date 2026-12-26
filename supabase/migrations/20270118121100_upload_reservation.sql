-- =============================================================================================
-- P06-007 — Upload reservation with expiry and an owner-bound object path
-- =============================================================================================
-- Acceptance this file is written against: **another account cannot claim or reference the
-- reservation.** ADR 0070's lifecycle step 1 is the requirement: "Create an owner-bound upload
-- reservation with a fresh, non-reused path. Upload completion and metadata verification
-- transition it to uploaded; a partial upload is not a committed attachment."
--
-- SCOPE, AND THE TWO OWNER DECISIONS IT RESTS ON (both 2026-11-10)
--   * **Classes in this first artifact: `chat-media` (`message_attachment`, `group_photo`) and
--     `avatars` (`avatar`) only.** Stickers, DSAR exports and link previews come later: sticker and
--     export paths are already fully determined by their holder rows (`<user>/<pack>/<item>.png`,
--     `<user>/<job>/<file>.zip`), and link-preview thumbnails are produced **server-side** by the
--     `unfurl-link` worker, so a client reservation would be meaningless for them.
--   * **Expiry (TTL) default: 1 hour.** ADR 0070:168 makes expiry/grace values an owner decision, so
--     this value is not invented here — it is the owner's, it lives in exactly one place
--     (`public.upload_reservation_ttl()`), and changing it is a new owner decision.
--
-- WHAT THIS FILE ADDS (all of it additive; nothing existing is renamed, dropped or narrowed)
--   1. `attachment_objects.reservation_expires_at` (nullable) plus a one-directional CHECK that a
--      `reserved` row always has an expiry, and a partial index the sweeper can use.
--   2. `public.upload_reservation_ttl()` — the single home of the ratified TTL.
--   3. `public.register_attachment_object(...)` **replaced**, not redefined in spirit: same
--      signature, same idempotency, same refusals, one additive column in its INSERT so that the only
--      code path that creates `reserved` rows also stamps their expiry. Nothing calls that primitive
--      today (every capture and backfill in P06-004/005/006 inserts `'uploaded'` rows directly, and
--      `20270118120900:43` and `20270118121000:109` both say why), so this replacement changes no
--      observable behaviour of anything deployed — it keeps the primitive usable for P06-008 instead
--      of leaving it able to create a reservation that can never expire.
--   4. `public.reserve_upload_path(...)` — the client-callable reservation call.
--   5. `public.release_upload_reservation(uuid)` — the owner's own non-destructive cancel.
--   6. `public.enforce_reservation_reference_owner()` + one `AFTER INSERT` trigger on
--      `attachment_object_references` — the "cannot reference" half of the acceptance.
--   7. `public.upload_reservation_status()` (read-only) and
--      `public.sweep_expired_upload_reservations(integer)` (operator-callable, never invoked here).
--
-- WHAT THIS FILE DELIBERATELY DOES **NOT** DO
--   * **No `reserved -> uploaded` transition.** That is P06-008 and it requires confirmed ciphertext
--     upload completion. `20270118120700:299-301` already records that P06-009's guard accepts
--     `reserved` *for now* and that narrowing it to `uploaded` is P06-008's decision; this file does
--     not narrow it, so no existing capture path changes behaviour.
--   * **No eligibility, no queue, no lease, no worker, no Storage API call, no cron.** Nothing here
--     marks anything `deletion_eligible` and nothing here deletes a byte. The sweeper deletes
--     **registry rows only**, and only when no catalog row exists (see §8).
--   * **No change to how clients upload today.** Bytes still go straight to Storage under the
--     deployed owner-bound policies (`20270118120000:606-613` for `chat-media`,
--     `20261019120000:71-78` for `avatars`), and those policies are untouched. Until a client calls
--     `reserve_upload_path`, this file is inert: the gate is closed, no trigger fires on any table a
--     client writes, and the two new client functions have no caller. That is the expand → compatible
--     clients → controlled new writes → contract order, and this file is the expand step.
--   * **No new lifecycle state.** `'expired'` is not in `attachment_objects_state_check`
--     (`20270118120500:122-131`) and adding a value would mean operating a constraint another
--     migration created — the same reason P06-005 refused to add a second config key. Expiry is
--     therefore a **timestamp comparison**, never a state, and an expired reservation is still
--     `reserved` until P06-008 promotes it or the sweeper removes the row.
--   * **`object_class` is the class the object will have**, not `'upload_reservation'`, even though
--     `attachment_objects_class_check` (`20270118120500:145-155`) already admits that value. Reason:
--     every capture trigger and every status function looks objects up by `(bucket_id, object_path)`
--     and groups them by `object_class`, so a reservation stored under a class of its own would be
--     found by the avatar/photo capture and referenced as a foreign class, and P06-008 would have to
--     rewrite `object_class` to fix it. One identity, one row, one class. `'upload_reservation'`
--     stays available for a reservation whose eventual class cannot be determined; this file never
--     writes it.
--
-- HOW "ANOTHER ACCOUNT CANNOT CLAIM OR REFERENCE" IS ACTUALLY ENFORCED (four independent layers)
--   1. **The owner is never a parameter.** `reserve_upload_path` derives the account from
--      `auth.uid()` and builds the path server-side, so a caller cannot ask for a path inside somebody
--      else's folder. This mirrors what the deployed Storage policies already require at write time
--      (`(storage.foldername(name))[2] = auth.uid()` for `chat-media`, `[1]` for `avatars`), which
--      means a reservation can never be created for a path the same account could not upload to.
--   2. **The path is fresh and non-reused.** The identifying segment is a new `gen_random_uuid()`, and
--      `attachment_objects_bucket_path_key` (`20270118120500:111`) forbids a second row for the same
--      `(bucket_id, object_path)` — so "claiming" an existing reservation is a uniqueness violation,
--      not a takeover. ADR 0070 step 3's "a new upload uses a new path" holds by construction.
--   3. **Reference is refused across accounts** by the new trigger, which compares the object's
--      `owner_uuid` with the acting `auth.uid()` for rows still in `reserved`.
--   4. **Release and re-reserve are owner-bound** and, for anybody else, indistinguishable from a
--      non-existent id, so neither function is an existence oracle for object ids.
--
-- PRIVACY OF ERROR TEXT. Every `raise` below carries a reason token and at most a bucket id or an
-- object class — never a path, an object id, a conversation id or a user id — because a trigger's or
-- a definer function's `raise` reaches the client verbatim through PostgREST. That is the rule
-- `20270118120700:355` states and probe D1 confirmed live (no DETAIL was emitted).
--
-- GATED BY THE SAME SINGLE KEY as P06-005/006/009
-- (`attachment_lifecycle_config.attachment_reference_guard_enabled`, read as `is distinct from
-- 'true'`, so a missing row is also closed). Only the new reference trigger reads it: applying this
-- file changes **no behaviour at all** until the gate is opened. `reserve_upload_path` is deliberately
-- **not** gated — creating a reservation writes nothing but a `reserved` registry row and cannot
-- affect any existing write path, and gating it would make the function untestable before the capture
-- mechanism is switched on. The two operator functions are not gated either, exactly like the three
-- existing backfills: they are operator calls this file never makes.
--
-- PRE-APPLY CHECK (read-only; run it before `supabase db push`, because the new CHECK constraint
-- validates every existing row). Expected on 2026-11-10, after the AUDIT-084 cleanup: **0**.
--     select count(*) from public.attachment_objects where lifecycle_state = 'reserved';
-- The pre-apply form must NOT mention `reservation_expires_at`: that column does not exist until this
-- file is applied, so a query referencing it fails with 42703 at exactly the moment it is needed. A
-- non-zero answer means some row is already `reserved`; since the column is added as NULL for every
-- existing row, the constraint would then refuse the migration. Nothing deployed creates such a row today (the only `reserved` inserter is the
-- primitive replaced in §3, and it has no caller), and the two probe rows that once existed were
-- removed by the approved cleanup. After the push the stricter form becomes valid, and it must also
-- return 0 (it is G49's `missing_expiry` counter, read straight from the table):
--     select count(*) from public.attachment_objects
--      where lifecycle_state = 'reserved' and reservation_expires_at is null;
--
-- DEPLOYMENT. Applying this file is a separate, explicitly owner-approved `supabase db push` step; a
-- migration file in this repository is never evidence of live state. `create trigger` has no
-- `IF NOT EXISTS` and `add constraint` has none either, so a push that fails part-way must not simply
-- be re-run — read the ledger and the error first (`docs/qa/p06-isolated-verification-runbook.md` §2).
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. Additive column, the invariant that makes expiry meaningful, and the index the sweeper uses
-- ---------------------------------------------------------------------------------------------

alter table public.attachment_objects
    add column if not exists reservation_expires_at timestamptz;

comment on column public.attachment_objects.reservation_expires_at is
    'P06-007: when a `reserved` row stops being a live reservation. NULL for every row that was never '
    'reserved. Expiry is a timestamp comparison, not a lifecycle_state value: `attachment_objects_state_check` '
    'has no `expired` member and adding one would mean operating a constraint another migration created. '
    'A row past this instant is still `reserved` — promotion is P06-008 and removal is '
    'sweep_expired_upload_reservations(), which deletes registry rows only and never bytes.';

-- One-directional on purpose. The invariant that matters is "no reservation can outlive its window";
-- forcing the mirror image (`reservation_expires_at is null` for every non-reserved row) would obligate
-- P06-008's promotion to clear the column and would turn a useful record of the original window into a
-- constraint failure. A promoted row keeping its original expiry is harmless: every consumer filters on
-- lifecycle_state = 'reserved' first.
alter table public.attachment_objects
    add constraint attachment_objects_reservation_expiry_check
    check (lifecycle_state <> 'reserved' or reservation_expires_at is not null);

-- Partial, so it stays small: only `reserved` rows are ever swept. Not CONCURRENTLY, because a
-- migration runs inside a transaction and CREATE INDEX CONCURRENTLY cannot; the table is small and
-- grows only with registrations.
create index if not exists attachment_objects_reserved_expiry_idx
    on public.attachment_objects (reservation_expires_at)
    where lifecycle_state = 'reserved';

-- ---------------------------------------------------------------------------------------------
-- 2. The owner-ratified TTL, in exactly one place
-- ---------------------------------------------------------------------------------------------

create or replace function public.upload_reservation_ttl()
returns interval
language sql
immutable
security definer
set search_path = ''
as $$
    -- Owner decision, 2026-11-10: one hour. ADR 0070:168 makes expiry/grace values an owner
    -- decision, so this is a recorded choice, not a tuned constant — changing it is a new decision
    -- and should say why (a longer window keeps unclaimed paths in the registry longer; a shorter one
    -- can expire a real upload on a slow mobile link before the client finishes).
    select interval '1 hour';
$$;

comment on function public.upload_reservation_ttl() is
    'P06-007: the single home of the reservation TTL (owner-ratified 2026-11-10: 1 hour). Used by '
    'register_attachment_object and by reserve_upload_path''s default, so there is no second copy to drift.';

-- ---------------------------------------------------------------------------------------------
-- 3. P06-009's registration primitive, replaced with one additive column in its INSERT
-- ---------------------------------------------------------------------------------------------
-- Faithful reproduction of 20270118120700:127-193 — same signature, same idempotency, same two
-- refusals, same unique_violation race handling. The only change is that a new `reserved` row now
-- carries an expiry, which the CHECK added in §1 requires.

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
    P06-008 and is deliberately impossible here. Refuses paths already in a deletion or held state.
    P06-007 addition: a new row also carries reservation_expires_at = now() + upload_reservation_ttl(),
    because attachment_objects_reservation_expiry_check forbids a reservation with no window.';

-- ---------------------------------------------------------------------------------------------
-- 4. The reservation call itself
-- ---------------------------------------------------------------------------------------------
-- Client-callable, therefore SECURITY DEFINER with an empty search_path: `attachment_objects` has RLS
-- enabled and **no** client policy (probe A verified both), so a client can never read or write the
-- registry directly — it can only ask for a reservation and get back exactly the fields it needs. That
-- is also why this returns jsonb rather than a row type: no column of the registry is exposed by
-- accident, and a future column cannot leak through an existing grant.

create or replace function public.reserve_upload_path(
    p_object_class    text,
    p_file_name       text    default null,
    p_conversation_id uuid    default null,
    p_content_type    text    default null,
    p_size_bytes      bigint  default null,
    p_ttl_seconds     integer default null
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_uid      uuid;
    v_bucket   text;
    v_path     text;
    v_name     text;
    v_ext      text;
    v_id       uuid;
    v_state    text;
    v_owner    uuid;
    v_expires  timestamptz;
    v_ttl      integer;
    v_max_size bigint;
    v_allowed  text[];
begin
    -- (a) The acting account comes from the token and is never a parameter. This is the whole
    --     owner-binding: a caller cannot name somebody else's folder, and cannot name its own.
    v_uid := (select auth.uid());
    if v_uid is null then
        raise exception 'reserve_upload_path: not_authenticated' using errcode = 'MC401';
    end if;

    -- (b) Window. The default is the owner-ratified TTL; an explicit value is bounded so that neither
    --     a one-second window (a reservation that expires before the upload starts) nor a day-long one
    --     (unclaimed paths accumulating in the registry) can be requested by accident.
    if p_ttl_seconds is not null and (p_ttl_seconds < 60 or p_ttl_seconds > 86400) then
        raise exception 'reserve_upload_path: ttl_out_of_range';
    end if;
    v_expires := now() + coalesce(make_interval(secs => p_ttl_seconds), public.upload_reservation_ttl());
    v_ttl := coalesce(p_ttl_seconds, extract(epoch from public.upload_reservation_ttl())::integer);

    -- (c) Class -> bucket and path shape. The shapes below are the ones the deployed Storage policies
    --     already require, so a reserved path is always a path this same account is allowed to write:
    --       avatars     '<user id>/<photo id>.jpg'                (20261019120000:69-78,
    --                                                             core/data/.../user/AvatarPathTest.kt:12-21)
    --       chat-media  '<conversation id>/<user id>/<photo id>/<file name>'
    --                   — exactly three folder segments, the second being the uploader
    --                                                             (20270118120000:606-613,
    --                                                             core/data/.../group/OfflineFirstGroupRepository.kt:273)
    if p_object_class = 'avatar' then
        v_bucket := 'avatars';
        -- The bucket admits exactly jpeg/png/webp (read in (d)); the extension follows the declared
        -- content type and defaults to jpg, which is what the client's own avatar path uses.
        v_ext := case p_content_type
                     when 'image/png'  then 'png'
                     when 'image/webp' then 'webp'
                     else 'jpg'
                 end;
        v_path := v_uid::text || '/' || gen_random_uuid()::text || '.' || v_ext;

    elsif p_object_class in ('message_attachment', 'group_photo') then
        v_bucket := 'chat-media';
        if p_conversation_id is null then
            raise exception 'reserve_upload_path: conversation_required (%)', p_object_class;
        end if;
        -- Participation is required by the deployed policy, so it is required here too. Reserving a
        -- path in a conversation the caller is not in would create a registry row nobody can complete
        -- — and would leak, by its mere existence, that the conversation id is valid.
        if not public.is_conversation_participant(p_conversation_id) then
            raise exception 'reserve_upload_path: not_a_participant (%)', p_object_class;
        end if;
        -- The leaf name is the caller's (it carries no authority: `0_thumb.jpg`, `0.mp4` and
        -- `group-photo.jpg` are the client's own conventions, MessagePreparer.kt:570-575 and
        -- OfflineFirstGroupRepository.kt:273). Every authoritative segment above it is server-built.
        v_name := case
                      when p_file_name is null and p_object_class = 'group_photo' then 'group-photo.jpg'
                      else p_file_name
                  end;
        if v_name is null or v_name !~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$' then
            -- No '/', no leading dot, no empty name, at most 128 characters: a leaf that cannot break
            -- the three-folder-segment shape the policy counts, and cannot become a hidden or
            -- traversal-looking name.
            raise exception 'reserve_upload_path: file_name_invalid (%)', p_object_class;
        end if;
        v_path := p_conversation_id::text || '/' || v_uid::text || '/'
                  || gen_random_uuid()::text || '/' || v_name;

    else
        -- Sticker, DSAR and link-preview paths are fully determined by their holder rows or are
        -- produced server-side, so they are not reservable by a client (owner decision 2026-11-10).
        raise exception 'reserve_upload_path: class_not_reservable';
    end if;

    -- attachment_objects has no length CHECK on object_path (20270118120500:112-141), so a derived
    -- path is bounded here rather than trusting its inputs — the same rule P06-006's URL helper uses.
    if length(v_path) > 1024 then
        raise exception 'reserve_upload_path: path_too_long (%)', p_object_class;
    end if;

    -- (d) Content policy from the bucket's own deployed configuration, not invented here. A null limit
    --     means "no policy recorded", never "unlimited" (20270118120500:118-121), so an unreadable
    --     bucket fails closed instead of reserving an unbounded upload.
    begin
        select b.file_size_limit, b.allowed_mime_types
          into v_max_size, v_allowed
        from storage.buckets b
        where b.id = v_bucket;
        if not found then
            raise exception 'reserve_upload_path: bucket_missing (%)', v_bucket;
        end if;
    exception
        when insufficient_privilege or undefined_table then
            raise exception 'reserve_upload_path: bucket_policy_unreadable (%)', v_bucket;
    end;

    if p_content_type is not null and v_allowed is not null then
        -- chat-media's deployed list is **wildcarded** ('image/*', 'video/*', 'audio/*',
        -- 'application/*', 'text/*'), so an exact-match test would refuse every real upload to that
        -- bucket. Match exactly, or by the wildcard's prefix.
        if not exists (
            select 1
            from unnest(v_allowed) as pattern
            where pattern = p_content_type
               or (pattern like '%/*' and p_content_type like replace(pattern, '*', '%'))
        ) then
            raise exception 'reserve_upload_path: content_type_not_allowed (%)', v_bucket;
        end if;
    end if;

    if p_size_bytes is not null then
        if p_size_bytes < 0 then
            raise exception 'reserve_upload_path: size_negative';
        end if;
        if v_max_size is not null and p_size_bytes > v_max_size then
            raise exception 'reserve_upload_path: size_exceeds_bucket_limit (%)', v_bucket;
        end if;
    end if;

    -- (e) One insert path: P06-009's primitive, which already stamps the TTL and refuses a path in a
    --     deletion or held state. A fresh uuid segment makes a collision practically impossible; if one
    --     ever happened, the primitive's idempotency returns the existing row and (f) refuses it.
    v_id := public.register_attachment_object(
        v_bucket, v_path, p_object_class, v_uid, p_content_type, p_size_bytes);

    -- (f) Stamp this call's window and the bucket policy onto the row it created. The re-read guards
    --     against the idempotent path handing back somebody else's row or one already promoted.
    select o.lifecycle_state, o.owner_uuid into v_state, v_owner
    from public.attachment_objects o
    where o.id = v_id;
    if v_state is distinct from 'reserved' or v_owner is distinct from v_uid then
        raise exception 'reserve_upload_path: path_not_reservable (%)', p_object_class;
    end if;

    update public.attachment_objects
       set reservation_expires_at = v_expires,
           allowed_content_types  = v_allowed,
           max_size_bytes         = v_max_size,
           state_changed_at       = now()
     where id = v_id
       and lifecycle_state = 'reserved'
       and owner_uuid = v_uid;

    -- No reference is written. A reservation is not a reference: references are created by the capture
    -- triggers (P06-006/009) when the holder row is written, and the trigger in §6 refuses a
    -- cross-account reference to a row still in `reserved`.
    return jsonb_build_object(
        'object_id',              v_id,
        'bucket_id',              v_bucket,
        'object_path',            v_path,
        'object_class',           p_object_class,
        'owner_uuid',             v_uid,
        'content_type',           p_content_type,
        'size_bytes',             p_size_bytes,
        'allowed_content_types',  to_jsonb(v_allowed),
        'max_size_bytes',         v_max_size,
        'reservation_expires_at', v_expires,
        'ttl_seconds',            v_ttl
    );
end;
$$;

comment on function public.reserve_upload_path(text, text, uuid, text, bigint, integer) is
    'P06-007: create an owner-bound upload reservation and return the path to upload to. The owner is
    auth.uid(), never a parameter; the path''s authoritative segments are server-built and match the
    deployed Storage policies, so a reservation is always a path the caller may write. Scope: avatar,
    message_attachment, group_photo (owner decision 2026-11-10). Content type and size are checked
    against the bucket''s own configuration, wildcard-aware. Writes one `reserved` registry row with an
    expiry; writes no reference and no byte, and never transitions anything to `uploaded` (P06-008).';

-- ---------------------------------------------------------------------------------------------
-- 5. The owner's own cancel — non-destructive, and not an existence oracle
-- ---------------------------------------------------------------------------------------------

create or replace function public.release_upload_reservation(p_object_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_uid   uuid;
    v_state text;
    v_owner uuid;
    v_rows  integer;
begin
    v_uid := (select auth.uid());
    if v_uid is null then
        raise exception 'release_upload_reservation: not_authenticated' using errcode = 'MC401';
    end if;
    if p_object_id is null then
        raise exception 'release_upload_reservation: object_required';
    end if;

    select o.lifecycle_state, o.owner_uuid into v_state, v_owner
    from public.attachment_objects o
    where o.id = p_object_id;

    -- One token for "does not exist", "is not yours" and "is no longer a reservation". Distinguishing
    -- them would let any authenticated account enumerate registry ids and learn which uploads are in
    -- flight, which is metadata about somebody else's activity.
    if v_state is null or v_owner is distinct from v_uid or v_state <> 'reserved' then
        raise exception 'release_upload_reservation: unknown_or_not_yours';
    end if;

    -- Releasing shortens the window to now; it does not delete the row. Deleting here would free the
    -- (bucket_id, object_path) slot and lose the record that the path was ever handed out, and a
    -- released reservation may already have bytes behind it — deciding what happens to those is the
    -- sweeper's bounded job (§8) and, for anything physical, the P06 worker's.
    update public.attachment_objects
       set reservation_expires_at = now(),
           state_changed_at       = now()
     where id = p_object_id
       and lifecycle_state = 'reserved'
       and owner_uuid = v_uid;
    get diagnostics v_rows = row_count;

    return jsonb_build_object('released', v_rows = 1, 'object_id', p_object_id);
end;
$$;

comment on function public.release_upload_reservation(uuid) is
    'P06-007: the reserving account''s own cancel. Sets reservation_expires_at to now() so the next
    sweep can collect the row; deletes nothing. Another account''s reservation, a promoted row and a
    non-existent id all refuse with the same token, so this is not an existence oracle.';

-- ---------------------------------------------------------------------------------------------
-- 6. "Another account cannot reference the reservation"
-- ---------------------------------------------------------------------------------------------

create or replace function public.enforce_reservation_reference_owner()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_gate  text;
    v_state text;
    v_owner uuid;
    v_actor uuid;
begin
    select cfg.value into v_gate
    from public.attachment_lifecycle_config cfg
    where cfg.key = 'attachment_reference_guard_enabled';

    if v_gate is distinct from 'true' then
        return null;                    -- closed, including a missing row
    end if;

    select o.lifecycle_state, o.owner_uuid into v_state, v_owner
    from public.attachment_objects o
    where o.id = new.object_id;

    -- Only a reservation is this trigger's business. A row already `uploaded` is P06-009/P06-010's
    -- territory (their guard refuses missing registries and deletable states), and an ownerless row
    -- — both link-preview classes are ownerless by design, 20270118121000's file header — has no
    -- account to compare against, so refusing there would break preview capture.
    if v_state is distinct from 'reserved' or v_owner is null then
        return null;
    end if;

    -- A write with no client identity is not an account action: service_role calls from an Edge
    -- Function, the definer capture triggers themselves, and operator SQL all arrive with auth.uid()
    -- NULL. The acceptance criterion is about accounts, so those paths are left exactly as they are —
    -- which is also what keeps this trigger from breaking P06-006's five captures, all of which run
    -- inside definer bodies.
    v_actor := (select auth.uid());
    if v_actor is null then
        return null;
    end if;

    if v_actor <> v_owner then
        -- Reason token and reference class only: this text reaches the client through PostgREST.
        raise exception 'reservation guard: owner_mismatch (%)', new.reference_class;
    end if;

    return null;
end;
$$;

comment on function public.enforce_reservation_reference_owner() is
    'P06-007: refuses a new reference to a `reserved` object when the acting account (auth.uid()) is not
    the account that reserved it. Gated by attachment_reference_guard_enabled. Skips non-reserved rows,
    ownerless rows and writes with no client identity, so no existing capture or backfill path changes.
    Raises with a reason token and the reference class only — never an id or a path.';

-- An ordinary AFTER INSERT trigger, not a deferrable constraint trigger. P06-009's guard is deferrable
-- because it must judge a message and its attachment rows together at commit; this check depends only on
-- the new reference row and the object it names, both of which are already final when it fires, so
-- deferral would add a failure mode (a late COMMIT-time refusal, which probe D1 showed is harder to
-- attribute) and no coverage.
create trigger attachment_object_references_reservation_owner_guard
    after insert on public.attachment_object_references
    for each row
    execute function public.enforce_reservation_reference_owner();

-- ---------------------------------------------------------------------------------------------
-- 7. Read-only status: what is reserved, what has expired, and what the sweeper would touch
-- ---------------------------------------------------------------------------------------------

create or replace function public.upload_reservation_status()
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select jsonb_build_object(
        'reserved_rows_total', (
            select count(*) from public.attachment_objects o where o.lifecycle_state = 'reserved'),
        'active', (
            select count(*) from public.attachment_objects o
             where o.lifecycle_state = 'reserved' and o.reservation_expires_at > now()),
        'expired', (
            select count(*) from public.attachment_objects o
             where o.lifecycle_state = 'reserved' and o.reservation_expires_at <= now()),
        'missing_expiry', (
            select count(*) from public.attachment_objects o
             where o.lifecycle_state = 'reserved' and o.reservation_expires_at is null),
        'expiring_within_5_minutes', (
            select count(*) from public.attachment_objects o
             where o.lifecycle_state = 'reserved'
               and o.reservation_expires_at > now()
               and o.reservation_expires_at <= now() + interval '5 minutes'),
        'by_class', (
            select coalesce(jsonb_object_agg(s.object_class, s.c), '{}'::jsonb)
            from (select o.object_class, count(*) as c
                  from public.attachment_objects o
                  where o.lifecycle_state = 'reserved'
                  group by o.object_class) s),
        'by_bucket', (
            select coalesce(jsonb_object_agg(s.bucket_id, s.c), '{}'::jsonb)
            from (select o.bucket_id, count(*) as c
                  from public.attachment_objects o
                  where o.lifecycle_state = 'reserved'
                  group by o.bucket_id) s),
        -- The three counts below are the sweeper's whole decision surface, made visible before anyone
        -- runs it: an expired reservation is only removable when nothing references it AND the catalog
        -- says no bytes were ever uploaded.
        'expired_with_reference', (
            select count(*) from public.attachment_objects o
             where o.lifecycle_state = 'reserved' and o.reservation_expires_at <= now()
               and exists (select 1 from public.attachment_object_references r
                            where r.object_id = o.id)),
        'expired_with_catalog_row', (
            select count(*) from public.attachment_objects o
             where o.lifecycle_state = 'reserved' and o.reservation_expires_at <= now()
               and exists (select 1 from storage.objects c
                            where c.bucket_id = o.bucket_id and c.name = o.object_path)),
        'expired_sweepable', (
            select count(*) from public.attachment_objects o
             where o.lifecycle_state = 'reserved' and o.reservation_expires_at <= now()
               and not exists (select 1 from public.attachment_object_references r
                                where r.object_id = o.id)
               and not exists (select 1 from storage.objects c
                                where c.bucket_id = o.bucket_id and c.name = o.object_path)),
        'registry_rows_total', (select count(*) from public.attachment_objects)
    );
$$;

comment on function public.upload_reservation_status() is
    'P06-007 read-only report over the same predicate the sweeper uses: reserved rows, active vs expired,
    missing expiry, per class and bucket, and the three counts that decide removability (referenced, has a
    catalog row, sweepable). Reads storage.objects to answer "were bytes ever uploaded"; it never writes
    anything and is not a physical inventory (ADR 0070: the catalog is not that inventory).';

-- ---------------------------------------------------------------------------------------------
-- 8. The sweeper: registry rows only, never bytes, and never invoked by this file
-- ---------------------------------------------------------------------------------------------

create or replace function public.sweep_expired_upload_reservations(
    p_batch_limit integer default 200
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_limit             integer;
    v_row               record;
    v_examined          integer := 0;
    v_deleted           integer := 0;
    v_rows              integer;
    v_kept_reference    integer := 0;
    v_kept_catalog_row  integer := 0;
begin
    v_limit := coalesce(p_batch_limit, 200);
    if v_limit < 1 or v_limit > 5000 then
        raise exception 'sweep_expired_upload_reservations: p_batch_limit must be between 1 and 5000';
    end if;

    -- Examined rows are bounded, so one call cannot hold locks over every reservation ever created. The
    -- oldest windows go first: they are the least likely to be mid-upload.
    for v_row in
        select o.id, o.bucket_id, o.object_path
        from public.attachment_objects o
        where o.lifecycle_state = 'reserved'
          and o.reservation_expires_at is not null
          and o.reservation_expires_at <= now()
        order by o.reservation_expires_at, o.id
        limit v_limit
    loop
        v_examined := v_examined + 1;

        -- A referenced row is somebody's live attachment identity. attachment_object_references'
        -- foreign key is ON DELETE RESTRICT (20270118120600:85-108), so the delete would fail anyway;
        -- counting it instead of erroring keeps one stubborn row from aborting a whole batch.
        if exists (select 1 from public.attachment_object_references r where r.object_id = v_row.id) then
            v_kept_reference := v_kept_reference + 1;
            continue;
        end if;

        -- A catalog row means bytes may exist. This function has no authority over bytes and no way to
        -- verify them: physical state is P06-008's and the worker's, and an unverified `missing` would
        -- be a guess. Such a row is kept and reported, which is the fail-safe direction — the registry
        -- keeps an identity it cannot yet account for rather than dropping the only record of it.
        if exists (select 1 from storage.objects c
                    where c.bucket_id = v_row.bucket_id and c.name = v_row.object_path) then
            v_kept_catalog_row := v_kept_catalog_row + 1;
            continue;
        end if;

        -- Re-check the state at delete time: a concurrent P06-008 promotion must win, and the row must
        -- still be an expired reservation when the delete actually happens.
        delete from public.attachment_objects o
         where o.id = v_row.id
           and o.lifecycle_state = 'reserved'
           and o.reservation_expires_at is not null
           and o.reservation_expires_at <= now();
        get diagnostics v_rows = row_count;
        v_deleted := v_deleted + v_rows;
    end loop;

    -- Nothing here is a claim about bytes: no physical state was written, no Storage API was called and
    -- storage.objects was only read.
    return jsonb_build_object(
        'batch_limit',          v_limit,
        'examined',             v_examined,
        'rows_deleted',         v_deleted,
        'kept_with_reference',  v_kept_reference,
        'kept_with_catalog_row', v_kept_catalog_row,
        'physical_state_written', 'none',
        'storage_api_called',     false,
        'expired_remaining', (
            select count(*) from public.attachment_objects o
             where o.lifecycle_state = 'reserved' and o.reservation_expires_at <= now())
    );
end;
$$;

comment on function public.sweep_expired_upload_reservations(integer) is
    'P06-007 operator call, never invoked by this file and not scheduled anywhere. Deletes **registry rows
    only**: expired `reserved` rows that no reference names and that have no storage.objects row, in
    batches of at most p_batch_limit examined rows (1..5000). Keeps and reports a row that is referenced or
    that has a catalog row, because bytes may exist behind it and only the P06 worker may act on bytes.
    Writes no physical state, calls no Storage API, marks nothing deletion-eligible, and never touches
    storage.objects.';

-- ---------------------------------------------------------------------------------------------
-- 9. Privileges — P06-009's shape: client-facing calls to authenticated, operator calls to
--    service_role, trigger and helper functions to nobody
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.upload_reservation_ttl()
    from public, anon, authenticated, service_role;

revoke execute on function public.reserve_upload_path(text, text, uuid, text, bigint, integer)
    from public, anon;
grant execute on function public.reserve_upload_path(text, text, uuid, text, bigint, integer)
    to authenticated, service_role;

revoke execute on function public.release_upload_reservation(uuid)
    from public, anon;
grant execute on function public.release_upload_reservation(uuid)
    to authenticated, service_role;

-- A trigger function is invoked by the engine, never called; EXECUTE for any role would only create a
-- way to run guard logic out of context.
revoke execute on function public.enforce_reservation_reference_owner()
    from public, anon, authenticated, service_role;

revoke execute on function public.upload_reservation_status()
    from public, anon, authenticated;
grant execute on function public.upload_reservation_status()
    to service_role;

revoke execute on function public.sweep_expired_upload_reservations(integer)
    from public, anon, authenticated;
grant execute on function public.sweep_expired_upload_reservations(integer)
    to service_role;

-- register_attachment_object's grants are unchanged by §3 (revoked from public/anon/authenticated,
-- granted to service_role in 20270118120700:412-415); re-stating them here would only risk a drift
-- between two files. reserve_upload_path can call it because a SECURITY DEFINER body runs with its
-- owner's rights, which is the same mechanism P06-006's captures use.

-- =============================================================================================
-- VERIFICATION. Acceptance ("another account cannot claim or reference the reservation") is not
-- observable from a parse: it needs two client identities. `docs/qa/p06-isolated-verification-runbook.md`
-- is the single place those observations are recorded; the probe for this file is the next task and is
-- NOT written yet, so this file's claims are design claims until it runs. What a parse can and did
-- check: every statement is valid PostgreSQL 17, and every table, column, constraint name, function
-- signature and policy shape quoted above was read from its defining migration or from the live catalog
-- rather than assumed.
-- =============================================================================================
