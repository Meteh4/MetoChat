-- P06-011 — idempotent upload retry: a retry must land on the same reservation, not a second one.
--
-- THE DEFECT, MEASURED. `reserve_upload_path` builds a fresh `gen_random_uuid()` path segment on every call, so a client that retries
-- an upload after a flaky connection reserves a **second** object for the same canonical attachment. Both rows are owner-bound,
-- both are `reserved`, both expire and both are swept — until then the registry holds two identities for one intended file, and if
-- both uploads succeed, two objects exist with two references, one of them orphaned from the user's point of view but perfectly
-- "referenced" from the lifecycle's. The acceptance for P06-011 is exactly this: "retry does not create conflicting registry entries
-- for the same canonical attachment."
--
-- WHY A CALLER-SUPPLIED KEY RATHER THAN A DIGEST. A content digest can only be computed by whoever holds the bytes, and in this product
-- that is the client — the server never sees plaintext media and should not. A key the client mints once per intended upload and reuses
-- across retries is the only identity the server can honour without being handed the content. The key carries no authority: it is scoped
-- to the owner and the object class, so it cannot reach another account's reservation and cannot merge an avatar with an attachment.
--
-- WHAT THIS FILE DOES — additive only:
--   1. `attachment_objects.reservation_key` (nullable, format-checked) plus a partial unique index on
--      `(owner_uuid, object_class, reservation_key)`. Partial because every existing row is `null` and must stay legal.
--   2. `reserve_upload_path_keyed(...)` — the same validation and path construction as `reserve_upload_path`, reached by calling it, with
--      one new first argument. It looks up the key first and only creates when nothing exists.
--
-- WHAT IT DELIBERATELY DOES NOT DO. It does not change `reserve_upload_path`, so every existing caller keeps working and nothing gets a new
-- overload to disambiguate. It does not decide when a client should reuse a key — that is P06-011's client half. And it does not make a
-- lapsed reservation into a new one silently: an expired `reserved` row for the same key is **refreshed** rather than duplicated, because
-- the whole point is that one intended upload has one identity.

alter table public.attachment_objects
    add column if not exists reservation_key text;

alter table public.attachment_objects
    drop constraint if exists attachment_objects_reservation_key_check;

alter table public.attachment_objects
    add constraint attachment_objects_reservation_key_check check (
        reservation_key is null or reservation_key ~ '^[A-Za-z0-9_-]{8,128}$'
    );

comment on column public.attachment_objects.reservation_key is
    'P06-011: the client''s idempotency key for one intended upload. Scoped by (owner_uuid, object_class): it cannot cross accounts or '
    'object classes. Null for every row created before this column existed, and for callers that do not opt in.';

create unique index if not exists attachment_objects_reservation_key_idx
    on public.attachment_objects (owner_uuid, object_class, reservation_key)
    where reservation_key is not null;

create or replace function public.reserve_upload_path_keyed(
    p_reservation_key text,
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
    v_row      public.attachment_objects;
    v_created  jsonb;
    v_new_id   uuid;
    v_expires  timestamptz;
begin
    v_uid := (select auth.uid());
    if v_uid is null then
        raise exception 'reserve_upload_path_keyed: not_authenticated' using errcode = 'MC401';
    end if;

    -- A key is an identity, so it is bounded and boring: no separators, no whitespace, no way to look like a path.
    if p_reservation_key is null or p_reservation_key !~ '^[A-Za-z0-9_-]{8,128}$' then
        raise exception 'reserve_upload_path_keyed: key_invalid';
    end if;

    select * into v_row
      from public.attachment_objects
     where owner_uuid     = v_uid
       and object_class   = p_object_class
       and reservation_key = p_reservation_key;

    if found then
        -- An object on a deletion path must never be handed back as an upload target; the caller needs to mint a new key.
        if v_row.lifecycle_state in ('deletion_eligible', 'deletion_queued', 'deletion_failed',
                                     'deleted_confirmed', 'quarantined') then
            raise exception 'reserve_upload_path_keyed: deletable_state';
        end if;

        if v_row.lifecycle_state = 'uploaded' then
            -- The retry arrived after the first attempt completed. Returning the finished object is the idempotent answer: no second row,
            -- no second path, and the caller can attach this one.
            return jsonb_build_object(
                'object_id',              v_row.id,
                'bucket_id',              v_row.bucket_id,
                'object_path',            v_row.object_path,
                'object_class',           v_row.object_class,
                'owner_uuid',             v_row.owner_uuid,
                'content_type',           v_row.content_type,
                'size_bytes',             v_row.size_bytes,
                'allowed_content_types',  to_jsonb(v_row.allowed_content_types),
                'max_size_bytes',         v_row.max_size_bytes,
                'reservation_expires_at', v_row.reservation_expires_at,
                'ttl_seconds',            extract(epoch from public.upload_reservation_ttl())::integer,
                'reused',                 true,
                'complete',               true
            );
        end if;

        -- Still `reserved`: hand the same path back. If the window lapsed while the client was offline, refresh it here rather than
        -- creating a duplicate — a lapsed window is not a different upload.
        v_expires := now() + coalesce(make_interval(secs => p_ttl_seconds), public.upload_reservation_ttl());
        update public.attachment_objects
           set reservation_expires_at = v_expires,
               state_changed_at       = now()
         where id = v_row.id
           and lifecycle_state = 'reserved'
           and owner_uuid = v_uid
        returning * into v_row;

        return jsonb_build_object(
            'object_id',              v_row.id,
            'bucket_id',              v_row.bucket_id,
            'object_path',            v_row.object_path,
            'object_class',           v_row.object_class,
            'owner_uuid',             v_row.owner_uuid,
            'content_type',           v_row.content_type,
            'size_bytes',             v_row.size_bytes,
            'allowed_content_types',  to_jsonb(v_row.allowed_content_types),
            'max_size_bytes',         v_row.max_size_bytes,
            'reservation_expires_at', v_row.reservation_expires_at,
            'ttl_seconds',            extract(epoch from public.upload_reservation_ttl())::integer,
            'reused',                 true,
            'complete',               false
        );
    end if;

    -- Nothing for this key yet: create through the deployed function so validation and path construction stay in one place.
    v_created := public.reserve_upload_path(
        p_object_class, p_file_name, p_conversation_id, p_content_type, p_size_bytes, p_ttl_seconds
    );
    v_new_id := (v_created ->> 'object_id')::uuid;

    begin
        update public.attachment_objects
           set reservation_key = p_reservation_key
         where id = v_new_id;
    exception when unique_violation then
        -- A concurrent call with the same key won the race. Release the row this call created — it was never uploaded and nobody has seen
        -- it — and return the winner's identity, which is the answer the caller asked for.
        perform public.release_upload_reservation(v_new_id);
        select * into v_row
          from public.attachment_objects
         where owner_uuid     = v_uid
           and object_class   = p_object_class
           and reservation_key = p_reservation_key;
        return jsonb_build_object(
            'object_id',              v_row.id,
            'bucket_id',              v_row.bucket_id,
            'object_path',            v_row.object_path,
            'object_class',           v_row.object_class,
            'owner_uuid',             v_row.owner_uuid,
            'content_type',           v_row.content_type,
            'size_bytes',             v_row.size_bytes,
            'allowed_content_types',  to_jsonb(v_row.allowed_content_types),
            'max_size_bytes',         v_row.max_size_bytes,
            'reservation_expires_at', v_row.reservation_expires_at,
            'ttl_seconds',            extract(epoch from public.upload_reservation_ttl())::integer,
            'reused',                 true,
            'complete',               v_row.lifecycle_state = 'uploaded'
        );
    end;

    return v_created || jsonb_build_object('reused', false, 'complete', false);
end;
$$;

comment on function public.reserve_upload_path_keyed(text, text, text, uuid, text, bigint, integer) is
    'P06-011: idempotent form of reserve_upload_path. The same key returns the same object — a live reservation is handed back with its '
    'window refreshed, a completed upload is returned as complete, and only a key nobody has used creates anything. Owner- and '
    'class-scoped, so a key cannot reach another account or merge two classes.';

revoke execute on function public.reserve_upload_path_keyed(text, text, text, uuid, text, bigint, integer)
    from public, anon;
grant execute on function public.reserve_upload_path_keyed(text, text, text, uuid, text, bigint, integer)
    to authenticated, service_role;
