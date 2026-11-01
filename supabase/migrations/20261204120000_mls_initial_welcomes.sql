-- Asynchronous, per-installation MLS Welcome relay for INITIAL direct/group creation.
-- This deliberately DOES NOT activate MLS or allow application sends. A server cannot parse or
-- prove the authenticity/completeness of a Welcome: a native receiver must validate the pinned
-- sender, KeyPackage reference, MLS GroupId, epoch, member roster and conversation binding, then
-- persist the group before acknowledging. Device enrollment and an isolated application relay
-- alone do not justify retiring verify_before_send or enabling any conversation.
--
-- Only a new group can use this relay. Membership changes and removal require their own ordered
-- MLS Commit transport; do not reuse an initial Welcome as an epoch-rotation shortcut.

-- Bind a one-time claim to the particular conversation, sender installation AND bootstrap ID.
-- An exact retry after a lost RPC response retrieves the SAME package; another bootstrap cannot
-- silently take over that claim. The older claim RPC remains available to experiments, but an
-- unbound claim cannot authorize a Welcome.
alter table public.mls_key_packages
    add column claimed_conversation_id uuid,
    add column claimed_sender_device_id text
        check (claimed_sender_device_id is null or claimed_sender_device_id ~ '^[A-Za-z0-9_-]{8,128}$'),
    add column claimed_bootstrap_id uuid,
    add constraint mls_initial_claim_pair check (
        (claimed_conversation_id is null) = (claimed_sender_device_id is null)
        and (claimed_conversation_id is null) = (claimed_bootstrap_id is null)
        and (claimed_conversation_id is null or claimed_at is not null)
    );
create unique index mls_initial_claim_retry_idx on public.mls_key_packages(
    claimed_conversation_id, claimed_sender_device_id, claimed_bootstrap_id, user_id, device_id
) where claimed_bootstrap_id is not null;

create function public.claim_mls_initial_key_package(
    p_sender_device_id text, p_conversation_id uuid, p_bootstrap_id uuid,
    p_recipient_user_id uuid, p_recipient_device_id text, p_expected_revision bigint,
    p_expected_signature_key text
)
returns table (
    package_ref text, key_package text, expires_at timestamptz,
    signature_key text, credential_identity text, revision bigint
)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    previous public.mls_key_packages%rowtype;
    current_key text;
    current_revision bigint;
    roster jsonb;
    claimed record;
begin
    if p_bootstrap_id is null then
        raise exception 'invalid_mls_welcome' using errcode = 'ML020';
    end if;
    -- Serialize a lost-response retry with first-time claims and publication. Re-check the
    -- sender's CURRENT GoTrue installation before ever returning an already claimed package.
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;
    perform 1 from public.conversations c where c.id = p_conversation_id for update;
    if not found or not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me
    ) or not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = p_recipient_user_id
    ) then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    select kp.* into previous from public.mls_key_packages kp
    where kp.claimed_conversation_id = p_conversation_id
      and kp.claimed_sender_device_id = p_sender_device_id
      and kp.claimed_bootstrap_id = p_bootstrap_id
      and kp.user_id = p_recipient_user_id and kp.device_id = p_recipient_device_id
    for update;
    if found then
        if previous.claimed_by is distinct from me or previous.expires_at <= now() then
            raise exception 'mls_package_claim_changed' using errcode = 'ML021';
        end if;
        roster := public.current_mls_wire_roster(p_conversation_id);
        if roster = '[]'::jsonb or roster @> '[{"signature_key":null}]'::jsonb
            or roster @> '[{"device_id":null}]'::jsonb
        then
            raise exception 'mls_device_not_enrolled' using errcode = 'ML011';
        end if;
        select d.signature_key, d.revision into current_key, current_revision
        from public.get_mls_device_directory(p_conversation_id) d
        where d.user_id = p_recipient_user_id and d.device_id = p_recipient_device_id;
        if not found or current_key is distinct from p_expected_signature_key or
            current_revision is distinct from p_expected_revision
        then
            raise exception 'mls_directory_changed' using errcode = 'ML007';
        end if;
        return query select previous.package_ref, previous.key_package, previous.expires_at,
            current_key,
            'metochat:mls:v1:' || p_recipient_user_id::text || ':' || p_recipient_device_id,
            current_revision;
        return;
    end if;
    -- First claim: the original RPC validates all current participants and installations
    -- before consuming a fresh single-use package. A rollback also undoes that consumption.
    select * into claimed from public.claim_mls_key_package(
        p_sender_device_id, p_conversation_id, p_recipient_user_id, p_recipient_device_id,
        p_expected_revision, p_expected_signature_key
    );
    update public.mls_key_packages kp
    set claimed_conversation_id = p_conversation_id,
        claimed_sender_device_id = p_sender_device_id, claimed_bootstrap_id = p_bootstrap_id
    where kp.package_ref = claimed.package_ref and kp.claimed_by = me
      and kp.claimed_at is not null and kp.claimed_conversation_id is null
      and kp.claimed_sender_device_id is null and kp.claimed_bootstrap_id is null;
    if not found then
        raise exception 'mls_package_claim_changed' using errcode = 'ML021';
    end if;
    return query select claimed.package_ref, claimed.key_package, claimed.expires_at,
        claimed.signature_key, claimed.credential_identity, claimed.revision;
end;
$$;
revoke execute on function public.claim_mls_initial_key_package(text, uuid, uuid, uuid, text, bigint, text)
    from public, anon, authenticated;
grant execute on function public.claim_mls_initial_key_package(text, uuid, uuid, uuid, text, bigint, text)
    to authenticated;

-- One shared, MLS-encrypted Welcome can contain secrets for all new members. Do not duplicate its
-- bytes for every recipient. The group ID, exact directory and target KeyPackage references are
-- immutable after publication. No plaintext drafts, message bodies, media or private keys live here.
create table public.mls_initial_welcomes (
    conversation_id uuid primary key references public.conversations(id) on delete cascade,
    bootstrap_id uuid not null,
    sender_id uuid not null references public.profiles(id) on delete cascade,
    sender_device_id text not null check (sender_device_id ~ '^[A-Za-z0-9_-]{8,128}$'),
    group_id text not null unique check (group_id ~ '^[A-Za-z0-9+/]{43}=$'),
    epoch bigint not null default 1 check (epoch = 1),
    membership_revision integer not null check (membership_revision > 0),
    roster jsonb not null check (jsonb_typeof(roster) = 'array' and jsonb_array_length(roster) between 2 and 256),
    recipients jsonb not null check (jsonb_typeof(recipients) = 'array' and jsonb_array_length(recipients) between 1 and 255),
    wire_version smallint not null check (wire_version = 1),
    welcome_wire text not null check (char_length(welcome_wire) between 44 and 349528),
    created_at timestamptz not null default now(),
    unique(sender_id, bootstrap_id)
);

create table public.mls_initial_welcome_recipients (
    conversation_id uuid not null references public.mls_initial_welcomes(conversation_id) on delete cascade,
    user_id uuid not null references public.profiles(id) on delete cascade,
    device_id text not null check (device_id ~ '^[A-Za-z0-9_-]{8,128}$'),
    package_ref text not null unique check (package_ref ~ '^[A-Za-z0-9+/]{43}=$'),
    acknowledged_at timestamptz,
    primary key (conversation_id, user_id, device_id)
);
create index mls_initial_welcome_recipient_inbox_idx
    on public.mls_initial_welcome_recipients(user_id, device_id, conversation_id);

-- Neither a member nor an old client can write a Welcome, forge another device's receipt or
-- SELECT another recipient's bytes through PostgREST. All access is mediated by RPCs below.
alter table public.mls_initial_welcomes enable row level security;
alter table public.mls_initial_welcome_recipients enable row level security;
revoke all on table public.mls_initial_welcomes, public.mls_initial_welcome_recipients
    from public, anon, authenticated;

create function public.publish_mls_initial_welcome(
    p_sender_device_id text, p_conversation_id uuid, p_bootstrap_id uuid,
    p_group_id text, p_membership_revision integer, p_roster jsonb,
    p_recipients jsonb, p_welcome_wire text, p_wire_version smallint default 1
)
returns public.mls_initial_welcomes
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_signature text;
    current_revision integer;
    current_roster jsonb;
    expected_targets jsonb;
    provided_targets jsonb;
    target jsonb;
    saved public.mls_initial_welcomes%rowtype;
begin
    if p_bootstrap_id is null or p_sender_device_id is null or
        p_sender_device_id !~ '^[A-Za-z0-9_-]{8,128}$' or
        p_group_id is null or p_group_id !~ '^[A-Za-z0-9+/]{43}=$' or
        p_membership_revision is null or p_membership_revision <= 0 or
        p_wire_version is distinct from 1 or p_welcome_wire is null or
        p_welcome_wire !~ '^[A-Za-z0-9+/]+={0,2}$' or
        char_length(p_welcome_wire) not between 44 and 349528 or
        p_roster is null or jsonb_typeof(p_roster) is distinct from 'array' or
        jsonb_array_length(p_roster) not between 2 and 256 or
        pg_catalog.pg_column_size(p_roster) > 131072 or
        p_recipients is null or jsonb_typeof(p_recipients) is distinct from 'array' or
        jsonb_array_length(p_recipients) not between 1 and 255 or
        pg_catalog.pg_column_size(p_recipients) > 131072
    then
        raise exception 'invalid_mls_welcome' using errcode = 'ML020';
    end if;
    if pg_catalog.encode(pg_catalog.decode(p_group_id, 'base64'), 'base64') <> p_group_id or
        pg_catalog.octet_length(pg_catalog.decode(p_group_id, 'base64')) <> 32 or
        pg_catalog.replace(pg_catalog.replace(
            pg_catalog.encode(pg_catalog.decode(p_welcome_wire, 'base64'), 'base64'),
            pg_catalog.chr(10), ''), pg_catalog.chr(13), '') <> p_welcome_wire or
        pg_catalog.octet_length(pg_catalog.decode(p_welcome_wire, 'base64')) not between 32 and 262144
    then
        raise exception 'invalid_mls_welcome' using errcode = 'ML020';
    end if;
    select d.signature_key into own_signature from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;

    -- Serialize two initializers and membership edits with the same conversation lock. An exact
    -- retry can confirm the previously stored bytes, even after an independent directory change.
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id for update;
    if not found or not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    select w.* into saved from public.mls_initial_welcomes w
    where w.sender_id = me and w.bootstrap_id = p_bootstrap_id;
    if found then
        if saved.conversation_id <> p_conversation_id or
            saved.sender_device_id <> p_sender_device_id or saved.group_id <> p_group_id or
            saved.membership_revision <> p_membership_revision or saved.roster <> p_roster or
            saved.recipients <> p_recipients or saved.welcome_wire <> p_welcome_wire or
            saved.wire_version <> p_wire_version
        then
            raise exception 'mls_bootstrap_conflict' using errcode = 'ML022';
        end if;
        return saved;
    end if;
    if exists (select 1 from public.mls_initial_welcomes w where w.conversation_id = p_conversation_id)
        or exists (select 1 from public.mls_conversation_sessions s where s.conversation_id = p_conversation_id)
    then
        raise exception 'mls_bootstrap_unavailable' using errcode = 'ML024';
    end if;
    if current_revision is distinct from p_membership_revision then
        raise exception 'mls_epoch_changed' using errcode = 'ML015';
    end if;
    perform 1 from public.mls_directory_revisions r
    join public.conversation_participants cp on cp.user_id = r.user_id
    where cp.conversation_id = p_conversation_id for share of r;
    current_roster := public.current_mls_wire_roster(p_conversation_id);
    if current_roster is null or current_roster <> p_roster or
        current_roster @> '[{"signature_key":null}]'::jsonb or
        current_roster @> '[{"device_id":null}]'::jsonb
    then
        raise exception 'mls_roster_changed' using errcode = 'ML017';
    end if;
    if (select count(*) from jsonb_array_elements(p_roster) member
        where member ->> 'user_id' = me::text and member ->> 'device_id' = p_sender_device_id
          and member ->> 'signature_key' = own_signature) <> 1
    then
        raise exception 'mls_roster_changed' using errcode = 'ML017';
    end if;
    select coalesce(jsonb_agg(jsonb_build_object(
        'user_id', member ->> 'user_id', 'device_id', member ->> 'device_id'
    ) order by member ->> 'user_id', member ->> 'device_id'), '[]'::jsonb)
    into expected_targets
    from jsonb_array_elements(p_roster) member
    where member ->> 'user_id' <> me::text or member ->> 'device_id' <> p_sender_device_id;
    if expected_targets = '[]'::jsonb or jsonb_array_length(expected_targets) <> jsonb_array_length(p_recipients) then
        raise exception 'mls_roster_changed' using errcode = 'ML017';
    end if;
    for target in select value from jsonb_array_elements(p_recipients) loop
        if jsonb_typeof(target) is distinct from 'object' or
            jsonb_typeof(target -> 'user_id') is distinct from 'string' or
            jsonb_typeof(target -> 'device_id') is distinct from 'string' or
            jsonb_typeof(target -> 'package_ref') is distinct from 'string'
        then
            raise exception 'invalid_mls_welcome' using errcode = 'ML020';
        end if;
        if (target - 'user_id' - 'device_id' - 'package_ref') <> '{}'::jsonb or
            (target ->> 'user_id') !~ '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$' or
            (target ->> 'device_id') !~ '^[A-Za-z0-9_-]{8,128}$' or
            (target ->> 'package_ref') !~ '^[A-Za-z0-9+/]{43}=$'
        then
            raise exception 'invalid_mls_welcome' using errcode = 'ML020';
        end if;
        perform 1 from public.mls_key_packages kp
        where kp.package_ref = target ->> 'package_ref' and
            kp.user_id = (target ->> 'user_id')::uuid and
            kp.device_id = target ->> 'device_id' and
            kp.claimed_by = me and kp.claimed_at is not null and kp.expires_at > now() and
            kp.claimed_conversation_id = p_conversation_id and
            kp.claimed_sender_device_id = p_sender_device_id and
            kp.claimed_bootstrap_id = p_bootstrap_id
        for share;
        if not found then
            raise exception 'mls_package_claim_required' using errcode = 'ML021';
        end if;
    end loop;
    select coalesce(jsonb_agg(jsonb_build_object(
        'user_id', item.value ->> 'user_id', 'device_id', item.value ->> 'device_id'
    ) order by item.value ->> 'user_id', item.value ->> 'device_id'), '[]'::jsonb)
    into provided_targets from jsonb_array_elements(p_recipients) as item(value);
    if provided_targets <> expected_targets then
        raise exception 'mls_roster_changed' using errcode = 'ML017';
    end if;

    insert into public.mls_initial_welcomes(
        conversation_id, bootstrap_id, sender_id, sender_device_id, group_id,
        membership_revision, roster, recipients, welcome_wire, wire_version
    ) values (
        p_conversation_id, p_bootstrap_id, me, p_sender_device_id, p_group_id,
        p_membership_revision, p_roster, p_recipients, p_welcome_wire, p_wire_version
    ) returning * into saved;
    for target in select value from jsonb_array_elements(p_recipients) loop
        insert into public.mls_initial_welcome_recipients(
            conversation_id, user_id, device_id, package_ref
        ) values (
            p_conversation_id, (target ->> 'user_id')::uuid,
            target ->> 'device_id', target ->> 'package_ref'
        );
    end loop;
    -- No session is created/activated: the server can store an opaque Welcome, but cannot
    -- infer that any native device has accepted it or that it really contains every target.
    return saved;
end;
$$;
revoke execute on function public.publish_mls_initial_welcome(text, uuid, uuid, text, integer, jsonb, jsonb, text, smallint)
    from public, anon, authenticated;
grant execute on function public.publish_mls_initial_welcome(text, uuid, uuid, text, integer, jsonb, jsonb, text, smallint)
    to authenticated;

-- Return only the EXACT previously published batch to its author, by conversation and ID.
-- A lost response never justifies a freshly encrypted second Welcome under the same bootstrap ID.
create function public.confirm_mls_initial_welcome(p_conversation_id uuid, p_bootstrap_id uuid)
returns setof public.mls_initial_welcomes
language plpgsql security definer set search_path = '' as $$
begin
    perform public.require_auth_session();
    if not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = auth.uid())
    then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    return query select w.* from public.mls_initial_welcomes w
    where w.conversation_id = p_conversation_id and w.bootstrap_id = p_bootstrap_id
      and w.sender_id = auth.uid();
end;
$$;
revoke execute on function public.confirm_mls_initial_welcome(uuid, uuid) from public, anon, authenticated;
grant execute on function public.confirm_mls_initial_welcome(uuid, uuid) to authenticated;

-- Only a currently signed-in, enrolled target installation can fetch its Welcome. Another
-- device belonging to the SAME account must not read or acknowledge it. A changed membership/
-- directory blocks old invitations until a native rekey/re-bootstrap, never silently dropping
-- another installation from the group.
create function public.get_mls_initial_welcome(p_conversation_id uuid, p_recipient_device_id text)
returns table (
    conversation_id uuid, bootstrap_id uuid, sender_id uuid, sender_device_id text,
    group_id text, epoch bigint, membership_revision integer, roster jsonb,
    recipients jsonb, welcome_wire text, wire_version smallint, package_ref text,
    created_at timestamptz, acknowledged_at timestamptz
)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    saved public.mls_initial_welcomes%rowtype;
    ref text;
    ack timestamptz;
begin
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;
    if not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    select w.* into saved from public.mls_initial_welcomes w
    join public.mls_initial_welcome_recipients r on r.conversation_id = w.conversation_id
    where w.conversation_id = p_conversation_id and r.user_id = me
      and r.device_id = p_recipient_device_id;
    if not found then return; end if;
    select r.package_ref, r.acknowledged_at into ref, ack
    from public.mls_initial_welcome_recipients r
    where r.conversation_id = p_conversation_id and r.user_id = me
      and r.device_id = p_recipient_device_id;
    if public.current_mls_wire_roster(p_conversation_id) <> saved.roster then
        raise exception 'mls_roster_changed' using errcode = 'ML017';
    end if;
    return query select saved.conversation_id, saved.bootstrap_id, saved.sender_id,
        saved.sender_device_id, saved.group_id, saved.epoch, saved.membership_revision,
        saved.roster, saved.recipients, saved.welcome_wire, saved.wire_version, ref,
        saved.created_at, ack;
end;
$$;
revoke execute on function public.get_mls_initial_welcome(uuid, text) from public, anon, authenticated;
grant execute on function public.get_mls_initial_welcome(uuid, text) to authenticated;

-- Poll by installation after an offline period without assuming that the Room conversation cache
-- already contains the invitation. The same per-device checks are applied to EVERY returned row;
-- a changed roster is an error, not a silently omitted invitation. An acknowledged row remains
-- readable for crash recovery, but an app must never interpret a receipt as native join proof.
create function public.get_mls_initial_welcome_inbox(
    p_recipient_device_id text, p_before_created_at timestamptz default null,
    p_before_conversation_id uuid default null, p_limit integer default 50
)
returns table (
    conversation_id uuid, bootstrap_id uuid, sender_id uuid, sender_device_id text,
    group_id text, epoch bigint, membership_revision integer, roster jsonb,
    recipients jsonb, welcome_wire text, wire_version smallint, package_ref text,
    created_at timestamptz, acknowledged_at timestamptz
)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    item record;
begin
    if p_limit is null or p_limit not between 1 and 100 or
        (p_before_created_at is null) <> (p_before_conversation_id is null)
    then
        raise exception 'invalid_mls_welcome_page' using errcode = 'ML026';
    end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;
    for item in
        select w.conversation_id from public.mls_initial_welcome_recipients r
        join public.mls_initial_welcomes w on w.conversation_id = r.conversation_id
        join public.conversation_participants cp on cp.conversation_id = w.conversation_id
            and cp.user_id = me
        where r.user_id = me and r.device_id = p_recipient_device_id
          and (p_before_created_at is null or
               (w.created_at, w.conversation_id) <
               (p_before_created_at, p_before_conversation_id))
        order by w.created_at desc, w.conversation_id desc
        limit p_limit
    loop
        return query select * from public.get_mls_initial_welcome(
            item.conversation_id, p_recipient_device_id
        );
    end loop;
end;
$$;
revoke execute on function public.get_mls_initial_welcome_inbox(text, timestamptz, uuid, integer)
    from public, anon, authenticated;
grant execute on function public.get_mls_initial_welcome_inbox(text, timestamptz, uuid, integer)
    to authenticated;

-- An acknowledgment is only a routing/UX receipt: SQL cannot attest that OpenMLS really joined.
-- Native MUST first commit and re-open the group and pin all member keys; the app must never
-- treat this receipt alone as permission to remove the verification gate.
create function public.ack_mls_initial_welcome(
    p_conversation_id uuid, p_bootstrap_id uuid, p_recipient_device_id text
)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    saved public.mls_initial_welcomes%rowtype;
    target public.mls_initial_welcome_recipients%rowtype;
begin
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;
    if not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    select w.* into saved from public.mls_initial_welcomes w
    where w.conversation_id = p_conversation_id and w.bootstrap_id = p_bootstrap_id;
    select r.* into target from public.mls_initial_welcome_recipients r
    where r.conversation_id = p_conversation_id and r.user_id = me
      and r.device_id = p_recipient_device_id for update;
    if not found or saved.bootstrap_id is null then
        raise exception 'mls_welcome_not_found' using errcode = 'ML025';
    end if;
    if public.current_mls_wire_roster(p_conversation_id) <> saved.roster then
        raise exception 'mls_roster_changed' using errcode = 'ML017';
    end if;
    update public.mls_initial_welcome_recipients r
    set acknowledged_at = coalesce(r.acknowledged_at, now())
    where r.conversation_id = p_conversation_id and r.user_id = me
      and r.device_id = p_recipient_device_id;
    return true;
end;
$$;
revoke execute on function public.ack_mls_initial_welcome(uuid, uuid, text) from public, anon, authenticated;
grant execute on function public.ack_mls_initial_welcome(uuid, uuid, text) to authenticated;

comment on table public.mls_initial_welcomes is
    'Opaque initial MLS Welcome, without server-side group activation. Native clients must validate each target and key.';
comment on table public.mls_initial_welcome_recipients is
    'Per-installation Welcome routing and optional native-join receipt, never a proof of protocol validity.';
notify pgrst, 'reload schema';
