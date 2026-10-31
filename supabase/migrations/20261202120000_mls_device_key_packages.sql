-- Per-installation MLS device directory and one-time KeyPackage relay (ADR 0058).
-- This is application infrastructure, NOT permission to enable MLS sends or retire the current
-- verification gate. A server directory is not an independent proof of a person's identity:
-- clients must pin and compare every device signing key and validate the MLS KeyPackage itself.
-- No existing messages or device keys are rewritten, and no test data is deleted.
--
-- The credential identity used by the client is the UTF-8 string
--   metochat:mls:v1:<lowercase user UUID>:<device ID>
-- and each installation has its OWN Ed25519 signing key. The package reference is a canonical
-- Base64 encoding of 32 bytes; clients must check it against the MLS KeyPackage, including its
-- signature, ciphersuite, credential and lifetime. SQL cannot authenticate an opaque KeyPackage.

create table public.mls_device_directory (
    user_id uuid not null references public.profiles(id) on delete cascade,
    device_id text not null check (device_id ~ '^[A-Za-z0-9_-]{8,128}$'),
    signature_key text not null check (signature_key ~ '^[A-Za-z0-9+/]{43}=$'),
    created_at timestamptz not null default now(),
    revoked_at timestamptz,
    primary key (user_id, device_id),
    unique (user_id, signature_key)
);

create table public.mls_directory_revisions (
    user_id uuid primary key references public.profiles(id) on delete cascade,
    revision bigint not null check (revision > 0)
);

create table public.mls_key_packages (
    package_ref text primary key check (package_ref ~ '^[A-Za-z0-9+/]{43}=$'),
    user_id uuid not null,
    device_id text not null,
    key_package text not null check (char_length(key_package) between 44 and 43692),
    expires_at timestamptz not null,
    created_at timestamptz not null default now(),
    claimed_by uuid references public.profiles(id) on delete set null,
    claimed_at timestamptz,
    foreign key (user_id, device_id) references public.mls_device_directory(user_id, device_id)
        on delete cascade,
    -- A deleted claimant must not make an already consumed package available again.
    check (claimed_at is not null or claimed_by is null)
);

create index mls_key_packages_available_idx
    on public.mls_key_packages(user_id, device_id, expires_at, package_ref)
    where claimed_at is null;

-- Neither a client nor an obsolete version can replace a pin, resurrect a revoked device or reset
-- a claimed package by writing through PostgREST. Only these security-definer RPCs may write.
alter table public.mls_device_directory enable row level security;
alter table public.mls_directory_revisions enable row level security;
alter table public.mls_key_packages enable row level security;
revoke all on table public.mls_device_directory, public.mls_directory_revisions,
    public.mls_key_packages from public, anon, authenticated;

-- Sign-in, sign-out, device ID repair and session revocation all change the device roster even
-- when the MLS key table itself did not change. Advance existing MLS revisions at the source of
-- the installation lifecycle, so stale snapshots cannot authorize a new package claim.
-- Accounts with no MLS registration need no revision until their first key is published.
create function public.bump_mls_directory_on_device_session_change()
returns trigger
language plpgsql security definer set search_path = '' as $$
begin
    if tg_op = 'INSERT' then
        if new.revoked_at is null then
            update public.mls_directory_revisions r set revision = r.revision + 1
            where r.user_id = new.user_id;
        end if;
        return new;
    elsif tg_op = 'DELETE' then
        if old.revoked_at is null then
            update public.mls_directory_revisions r set revision = r.revision + 1
            where r.user_id = old.user_id;
        end if;
        return old;
    end if;

    if old.user_id is distinct from new.user_id then
        if old.revoked_at is null then
            update public.mls_directory_revisions r set revision = r.revision + 1
            where r.user_id = old.user_id;
        end if;
        if new.revoked_at is null then
            update public.mls_directory_revisions r set revision = r.revision + 1
            where r.user_id = new.user_id;
        end if;
    elsif (old.revoked_at is null) is distinct from (new.revoked_at is null) or
        (new.revoked_at is null and (
            old.device_id is distinct from new.device_id or
            old.auth_session_id is distinct from new.auth_session_id
        ))
    then
        update public.mls_directory_revisions r set revision = r.revision + 1
        where r.user_id = new.user_id;
    end if;
    return new;
end;
$$;

create trigger mls_directory_device_session_revision
    after insert or update or delete on public.device_sessions
    for each row execute function public.bump_mls_directory_on_device_session_change();
revoke execute on function public.bump_mls_directory_on_device_session_change()
    from public, anon, authenticated;

-- Register exactly the device belonging to this GoTrue session. A re-publish with the same key
-- is idempotent; changing a key or reusing a revoked device ID is forbidden. A new installation
-- must enroll with a NEW device ID, and recipients must notice the directory revision change.
create function public.register_mls_device(p_device_id text, p_signature_key text)
returns bigint
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    existing public.mls_device_directory%rowtype;
    inserted_count integer;
    new_revision bigint;
begin
    if p_device_id is null or p_device_id !~ '^[A-Za-z0-9_-]{8,128}$'
        or p_signature_key is null or p_signature_key !~ '^[A-Za-z0-9+/]{43}=$'
    then
        raise exception 'invalid_mls_device' using errcode = 'ML001';
    end if;
    if pg_catalog.encode(pg_catalog.decode(p_signature_key, 'base64'), 'base64') <> p_signature_key
        or pg_catalog.octet_length(pg_catalog.decode(p_signature_key, 'base64')) <> 32
    then
        raise exception 'invalid_mls_device' using errcode = 'ML001';
    end if;
    if not exists (
        select 1 from public.device_sessions ds
        join auth.sessions s on s.id = ds.auth_session_id and s.user_id = ds.user_id
        where ds.user_id = me and ds.auth_session_id = session_id
          and ds.device_id = p_device_id and ds.revoked_at is null
        for share of ds, s
    ) then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;

    -- The primary key serializes racing registrations. Never upsert a new signing key over an
    -- already pinned key. Remember whether this INSERT created a row before doing another query.
    insert into public.mls_device_directory(user_id, device_id, signature_key)
    values (me, p_device_id, p_signature_key)
    on conflict (user_id, device_id) do nothing;
    get diagnostics inserted_count = row_count;
    select * into existing from public.mls_device_directory d
    where d.user_id = me and d.device_id = p_device_id for update;
    if existing.signature_key is distinct from p_signature_key or existing.revoked_at is not null then
        raise exception 'mls_device_key_changed' using errcode = 'ML003';
    end if;
    if inserted_count = 1 then
        insert into public.mls_directory_revisions(user_id, revision) values (me, 1)
        on conflict (user_id) do update
            set revision = public.mls_directory_revisions.revision + 1
        returning revision into new_revision;
    else
        select r.revision into new_revision from public.mls_directory_revisions r
        where r.user_id = me;
    end if;
    return new_revision;
end;
$$;

-- One row per current conversation participant and live installation. An active GoTrue session
-- without a device_sessions row, a legacy session without a device ID, or an enrolled device
-- without a signing key MUST remain in the answer with a NULL signing key: omitting any of them
-- would let a sender silently skip a peer device. A participant with no live installation also
-- gets a NULL device row. This is a directory snapshot, not identity verification or proof that
-- an MLS group is ready.
create function public.get_mls_device_directory(p_conversation_id uuid)
returns table (
    user_id uuid, revision bigint, device_id text, signature_key text,
    credential_identity text, membership_revision integer
)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
begin
    perform public.require_auth_session();
    -- Group membership changes advance the conversation row's epoch. A share lock ensures the
    -- returned membership snapshot cannot straddle a concurrent add/remove in this transaction.
    perform 1 from public.conversations c where c.id = p_conversation_id for share;
    if not found or not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    return query
    select cp.user_id, coalesce(r.revision, 0::bigint), active.device_id,
        d.signature_key,
        case when d.signature_key is not null then
            'metochat:mls:v1:' || cp.user_id::text || ':' || active.device_id
        end,
        c.group_sender_key_version
    from public.conversation_participants cp
    join public.conversations c on c.id = cp.conversation_id
    left join public.mls_directory_revisions r on r.user_id = cp.user_id
    -- Start from GoTrue sessions, NOT published keys or the device_sessions mirror. A newly
    -- authenticated installation may not have registered in the mirror yet. A deliberately
    -- revoked mirror row is excluded even if GoTrue has not removed its session yet.
    left join lateral (
        select distinct ds.device_id from auth.sessions s
        left join public.device_sessions ds on ds.auth_session_id = s.id and ds.user_id = s.user_id
        where s.user_id = cp.user_id
          and (ds.auth_session_id is null or ds.revoked_at is null)
    ) active on true
    left join public.mls_device_directory d on d.user_id = cp.user_id
        and d.device_id = active.device_id and d.revoked_at is null
    where cp.conversation_id = p_conversation_id
    order by cp.user_id, active.device_id;
end;
$$;

-- Multiple fresh KeyPackages per installation, with bounded size and expiry. A unique reference
-- is never made available a second time, even if an RPC response is lost or a package expires.
-- The sender MUST verify that each package is signed by the directory key and has the expected
-- credential and package reference; the server merely relays opaque public bytes.
create function public.publish_mls_key_packages(p_device_id text, p_packages jsonb)
returns void
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    item jsonb;
    reference text;
    package_data text;
    expiry timestamptz;
    seen text[] := array[]::text[];
    existing public.mls_key_packages%rowtype;
    inserted_count integer;
    available_count integer;
begin
    if pg_catalog.jsonb_typeof(p_packages) is distinct from 'array' then
        raise exception 'invalid_mls_packages' using errcode = 'ML004';
    end if;
    if pg_catalog.jsonb_array_length(p_packages) not between 1 and 25 then
        raise exception 'invalid_mls_packages' using errcode = 'ML004';
    end if;
    -- Lock the device so concurrent publishers cannot bypass the 100-package quota and revocation
    -- cannot commit mid-publication. This also proves the current session owns the device ID.
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions s on s.id = ds.auth_session_id and s.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for update of d;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;
    for item in select value from pg_catalog.jsonb_array_elements(p_packages) loop
        if pg_catalog.jsonb_typeof(item) is distinct from 'object'
            or pg_catalog.jsonb_typeof(item -> 'package_ref') is distinct from 'string'
            or pg_catalog.jsonb_typeof(item -> 'key_package') is distinct from 'string'
            or pg_catalog.jsonb_typeof(item -> 'expires_at') is distinct from 'string'
        then
            raise exception 'invalid_mls_packages' using errcode = 'ML004';
        end if;
        reference := item ->> 'package_ref';
        package_data := item ->> 'key_package';
        if reference !~ '^[A-Za-z0-9+/]{43}=$'
            or package_data !~ '^[A-Za-z0-9+/]+={0,2}$'
            or pg_catalog.char_length(package_data) not between 44 and 43692
            or reference = any(seen)
        then
            raise exception 'invalid_mls_packages' using errcode = 'ML004';
        end if;
        if pg_catalog.encode(pg_catalog.decode(reference, 'base64'), 'base64') <> reference
            or pg_catalog.octet_length(pg_catalog.decode(reference, 'base64')) <> 32
            -- PostgreSQL's Base64 encoder folds long output at 76 characters; JSON does not.
            or pg_catalog.replace(pg_catalog.replace(
                pg_catalog.encode(pg_catalog.decode(package_data, 'base64'), 'base64'),
                pg_catalog.chr(10), ''), pg_catalog.chr(13), '') <> package_data
            or pg_catalog.octet_length(pg_catalog.decode(package_data, 'base64')) not between 32 and 32768
        then
            raise exception 'invalid_mls_packages' using errcode = 'ML004';
        end if;
        expiry := (item ->> 'expires_at')::timestamptz;
        if expiry < now() + interval '1 minute' or expiry > now() + interval '30 days' then
            raise exception 'invalid_mls_packages' using errcode = 'ML004';
        end if;
        seen := pg_catalog.array_append(seen, reference);
        insert into public.mls_key_packages(package_ref, user_id, device_id, key_package, expires_at)
        values (reference, me, p_device_id, package_data, expiry)
        on conflict (package_ref) do nothing;
        get diagnostics inserted_count = row_count;
        if inserted_count = 0 then
            select * into existing from public.mls_key_packages kp
            where kp.package_ref = reference for update;
            if existing.user_id is distinct from me or existing.device_id is distinct from p_device_id
                or existing.key_package is distinct from package_data
                or existing.expires_at is distinct from expiry
                or existing.claimed_at is not null
            then
                raise exception 'mls_package_reused' using errcode = 'ML005';
            end if;
        end if;
    end loop;
    select count(*) into available_count from public.mls_key_packages kp
    where kp.user_id = me and kp.device_id = p_device_id
      and kp.claimed_at is null and kp.expires_at > now();
    if available_count > 100 then
        raise exception 'mls_package_quota' using errcode = 'ML008';
    end if;
end;
$$;

-- Single-use claim by a participant for ONE device in the conversation. A failed/retried response
-- never returns the same package twice; the sender must validate the signed MLS package locally.
-- The expected directory revision/key refuses a changed target, but the eventual MLS send RPC
-- must ALSO validate the complete device/membership snapshot atomically at send time.
create function public.claim_mls_key_package(
    p_sender_device_id text, p_conversation_id uuid, p_recipient_user_id uuid,
    p_recipient_device_id text, p_expected_revision bigint, p_expected_signature_key text
)
returns table (
    package_ref text, key_package text, expires_at timestamptz,
    signature_key text, credential_identity text, revision bigint
)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    target public.mls_device_directory%rowtype;
    chosen public.mls_key_packages%rowtype;
    current_revision bigint;
begin
    -- A revoked sender installation must not consume more packages or re-enter groups under an
    -- old identity. Checking only auth.uid() would make device revocation meaningless here.
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions s on s.id = ds.auth_session_id and s.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, s;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;
    perform 1 from public.conversations c where c.id = p_conversation_id for share;
    if not found or not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me
    ) or not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = p_recipient_user_id
    ) then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    select d.* into target from public.mls_device_directory d
    where d.user_id = p_recipient_user_id and d.device_id = p_recipient_device_id
      and d.revoked_at is null
    for share;
    if not found or target.signature_key is distinct from p_expected_signature_key or not exists (
        select 1 from public.device_sessions ds
        join auth.sessions s on s.id = ds.auth_session_id and s.user_id = ds.user_id
        where ds.user_id = p_recipient_user_id and ds.device_id = p_recipient_device_id
          and ds.revoked_at is null
        for share of ds, s
    ) then
        raise exception 'mls_directory_changed' using errcode = 'ML007';
    end if;
    select r.revision into current_revision from public.mls_directory_revisions r
    where r.user_id = p_recipient_user_id for share;
    if current_revision is distinct from p_expected_revision then
        raise exception 'mls_directory_changed' using errcode = 'ML007';
    end if;
    -- A valid key for ONE device cannot justify leaving another participant or installation
    -- behind. Check every member before consuming a one-time package, including a member with
    -- no live installation at all. The eventual MLS message send must recheck the full roster.
    if exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and not exists (
            select 1 from auth.sessions s
            join public.device_sessions ds on ds.user_id = s.user_id and ds.auth_session_id = s.id
            join public.mls_device_directory d on d.user_id = ds.user_id
                and d.device_id = ds.device_id and d.revoked_at is null
            where s.user_id = cp.user_id and ds.revoked_at is null
        )
    ) or exists (
        select 1 from public.conversation_participants cp
        join auth.sessions s on s.user_id = cp.user_id
        left join public.device_sessions ds on ds.auth_session_id = s.id and ds.user_id = s.user_id
        left join public.mls_device_directory d on d.user_id = s.user_id
            and d.device_id = ds.device_id and d.revoked_at is null
        where cp.conversation_id = p_conversation_id
          and (ds.auth_session_id is null or ds.revoked_at is null)
          and (ds.device_id is null or d.signature_key is null)
    ) then
        raise exception 'mls_device_not_enrolled' using errcode = 'ML011';
    end if;
    select kp.* into chosen from public.mls_key_packages kp
    where kp.user_id = p_recipient_user_id and kp.device_id = p_recipient_device_id
      and kp.claimed_at is null and kp.expires_at > now()
    order by kp.expires_at, kp.package_ref
    for update of kp skip locked limit 1;
    if not found then
        raise exception 'mls_package_unavailable' using errcode = 'ML009';
    end if;
    update public.mls_key_packages kp
    set claimed_by = me, claimed_at = now()
    where kp.package_ref = chosen.package_ref;
    return query select chosen.package_ref, chosen.key_package, chosen.expires_at,
        target.signature_key,
        'metochat:mls:v1:' || p_recipient_user_id::text || ':' || p_recipient_device_id,
        current_revision;
end;
$$;

-- Device loss or deliberate revocation is monotonic. Signed-out devices are also absent from the
-- live directory and cannot receive claims; their MLS removal/epoch rotation remains a separate
-- protocol operation, NOT a side effect that SQL can perform for us.
create function public.revoke_mls_device(p_device_id text)
returns bigint
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    affected integer;
    new_revision bigint;
begin
    perform public.require_auth_session();
    update public.mls_device_directory d set revoked_at = now()
    where d.user_id = me and d.device_id = p_device_id and d.revoked_at is null;
    get diagnostics affected = row_count;
    if affected = 1 then
        update public.mls_directory_revisions r set revision = r.revision + 1
        where r.user_id = me returning revision into new_revision;
    else
        select r.revision into new_revision from public.mls_directory_revisions r
        join public.mls_device_directory d on d.user_id = r.user_id
        where r.user_id = me and d.device_id = p_device_id and d.revoked_at is not null;
        if new_revision is null then
            raise exception 'mls_device_not_found' using errcode = 'ML010';
        end if;
    end if;
    return new_revision;
end;
$$;

revoke execute on function public.register_mls_device(text, text) from public, anon, authenticated;
revoke execute on function public.get_mls_device_directory(uuid) from public, anon, authenticated;
revoke execute on function public.publish_mls_key_packages(text, jsonb) from public, anon, authenticated;
revoke execute on function public.claim_mls_key_package(text, uuid, uuid, text, bigint, text)
    from public, anon, authenticated;
revoke execute on function public.revoke_mls_device(text) from public, anon, authenticated;
grant execute on function public.register_mls_device(text, text) to authenticated;
grant execute on function public.get_mls_device_directory(uuid) to authenticated;
grant execute on function public.publish_mls_key_packages(text, jsonb) to authenticated;
grant execute on function public.claim_mls_key_package(text, uuid, uuid, text, bigint, text) to authenticated;
grant execute on function public.revoke_mls_device(text) to authenticated;

comment on table public.mls_device_directory is
    'Immutable per-installation MLS signing keys. A change requires a new device ID and explicit recipient trust review.';
comment on table public.mls_key_packages is
    'Opaque, expiring, one-time MLS KeyPackages; clients MUST validate signatures, credentials and reference hashes.';
comment on function public.claim_mls_key_package(text, uuid, uuid, text, bigint, text) is
    'Atomically consumes one participant-scoped MLS package for the pinned device key and directory revision.';

notify pgrst, 'reload schema';
