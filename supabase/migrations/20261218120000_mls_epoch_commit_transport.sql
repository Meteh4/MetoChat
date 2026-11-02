-- Forward-only, ordered MLS epoch transport. This is an opaque relay, NOT an MLS verifier.
-- Native devices must authenticate a Commit against their previous group, verify the exact
-- sender/roster/epoch and persist the ratchet BEFORE acknowledging. Newly added installations
-- must validate a bound, one-time KeyPackage Welcome and persist their group before ACK.
-- Neither a receipt nor an activated SQL row authorizes verify-before-send on its own.
-- No existing user or Storage data is removed by this migration.

-- A package consumed for a later Welcome must not be reusable by another Commit or by the
-- initial-creation path. Existing initial claims keep their original bindings.
alter table public.mls_key_packages add column claimed_commit_id uuid;
alter table public.mls_key_packages drop constraint mls_initial_claim_pair;
alter table public.mls_key_packages add constraint mls_claim_binding check (
    (claimed_conversation_id is null) = (claimed_sender_device_id is null) and
    ((claimed_conversation_id is null and claimed_bootstrap_id is null and claimed_commit_id is null)
      or (claimed_conversation_id is not null and
          (claimed_bootstrap_id is null) <> (claimed_commit_id is null) and claimed_at is not null))
);
create unique index mls_epoch_claim_retry_idx on public.mls_key_packages(
    claimed_conversation_id, claimed_sender_device_id, claimed_commit_id, user_id, device_id
) where claimed_commit_id is not null;

-- The same sequence as application wires, allocated AFTER locking the conversation. Gaps are
-- expected; it is the relative order of committed rows in ONE chat that matters. A Commit is
-- visible before ANY application wire from its successor epoch. No plaintext event is written
-- to messages, and a new device's Welcome is never exposed through the general event feed.
create table public.mls_epoch_commits (
    conversation_id uuid not null references public.conversations(id) on delete cascade,
    commit_id uuid not null,
    sender_id uuid not null references public.profiles(id) on delete cascade,
    sender_device_id text not null check (sender_device_id ~ '^[A-Za-z0-9_-]{8,128}$'),
    group_id text not null check (group_id ~ '^[A-Za-z0-9+/]{43}=$'),
    from_epoch bigint not null check (from_epoch > 0 and from_epoch < 9223372036854775807),
    to_epoch bigint not null check (to_epoch = from_epoch + 1),
    from_membership_revision integer not null check (from_membership_revision > 0),
    to_membership_revision integer not null check (to_membership_revision >= from_membership_revision),
    from_roster jsonb not null check (jsonb_typeof(from_roster) = 'array'),
    to_roster jsonb not null check (jsonb_typeof(to_roster) = 'array' and jsonb_array_length(to_roster) between 2 and 256),
    wire_version smallint not null check (wire_version = 1),
    commit_wire text not null check (char_length(commit_wire) between 44 and 349528),
    -- The Welcome is encrypted for the NEW devices. Only its author and exact targets may read
    -- these bytes. Retained members instead receive the Commit through the ordered event feed.
    welcome_wire text check (welcome_wire is null or char_length(welcome_wire) between 44 and 349528),
    welcome_recipients jsonb not null check (jsonb_typeof(welcome_recipients) = 'array'),
    delivery_order bigint not null,
    created_at timestamptz not null default now(),
    activated_at timestamptz,
    primary key (conversation_id, from_epoch),
    -- Globally unique for keyset pagination even when distinct authors share a timestamp.
    unique (commit_id),
    unique (conversation_id, delivery_order)
);
create index mls_epoch_commits_inbox_idx on public.mls_epoch_commits(created_at desc, conversation_id desc, commit_id desc);

-- Includes the author: a lost publish response is NOT native merge proof. All retained members
-- (also other devices of the author) must ACK after their own durable MLS transition. Removed
-- devices are NOT required to ACK; they cannot get this Commit, later app wires or new Welcomes.
create table public.mls_epoch_commit_recipients (
    conversation_id uuid not null,
    from_epoch bigint not null,
    user_id uuid not null references public.profiles(id) on delete cascade,
    device_id text not null,
    acknowledged_at timestamptz,
    primary key (conversation_id, from_epoch, user_id, device_id),
    foreign key (conversation_id, from_epoch) references public.mls_epoch_commits(conversation_id, from_epoch) on delete cascade
);
create index mls_epoch_commit_recipient_inbox_idx on public.mls_epoch_commit_recipients(user_id, device_id, conversation_id);
create table public.mls_epoch_welcome_recipients (
    conversation_id uuid not null,
    from_epoch bigint not null,
    user_id uuid not null references public.profiles(id) on delete cascade,
    device_id text not null,
    package_ref text not null unique,
    acknowledged_at timestamptz,
    primary key (conversation_id, from_epoch, user_id, device_id),
    foreign key (conversation_id, from_epoch) references public.mls_epoch_commits(conversation_id, from_epoch) on delete cascade
);
create index mls_epoch_welcome_recipient_inbox_idx on public.mls_epoch_welcome_recipients(user_id, device_id, conversation_id);

alter table public.mls_epoch_commits enable row level security;
alter table public.mls_epoch_commit_recipients enable row level security;
alter table public.mls_epoch_welcome_recipients enable row level security;
revoke all on table public.mls_epoch_commits, public.mls_epoch_commit_recipients,
    public.mls_epoch_welcome_recipients from public, anon, authenticated;

-- The claimant must ALREADY be a retained group member. A new member cannot claim on behalf of
-- the group; its existing KeyPackage publishing permission is sufficient. Recheck the entire
-- live directory on retries. The final publisher also checks every target and exact claim.
create function public.claim_mls_epoch_key_package(
    p_sender_device_id text, p_conversation_id uuid, p_commit_id uuid, p_from_epoch bigint,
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
    state public.mls_conversation_sessions%rowtype;
    previous public.mls_key_packages%rowtype;
    current_key text;
    current_revision bigint;
    roster jsonb;
    claimed record;
begin
    if p_commit_id is null or p_from_epoch is null or p_from_epoch < 1 then
        raise exception 'invalid_mls_commit' using errcode = 'ML030';
    end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    perform 1 from public.conversations c where c.id = p_conversation_id for share;
    if not found or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id;
    if not found or not state.enabled or state.epoch <> p_from_epoch or
        not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
            'device_id', p_sender_device_id))
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    roster := public.current_mls_wire_roster(p_conversation_id);
    if roster = '[]'::jsonb or roster @> '[{"signature_key":null}]'::jsonb or
        roster @> '[{"device_id":null}]'::jsonb or
        not roster @> jsonb_build_array(jsonb_build_object('user_id', p_recipient_user_id,
            'device_id', p_recipient_device_id, 'signature_key', p_expected_signature_key,
            'revision', p_expected_revision)) or
        state.roster @> jsonb_build_array(jsonb_build_object('user_id', p_recipient_user_id,
            'device_id', p_recipient_device_id))
    then raise exception 'mls_directory_changed' using errcode = 'ML007'; end if;
    select kp.* into previous from public.mls_key_packages kp
    where kp.claimed_conversation_id = p_conversation_id and
      kp.claimed_sender_device_id = p_sender_device_id and kp.claimed_commit_id = p_commit_id and
      kp.user_id = p_recipient_user_id and kp.device_id = p_recipient_device_id for update;
    if found then
        if previous.claimed_by is distinct from me or previous.expires_at <= now() or
            exists (select 1 from public.mls_epoch_commits c
                where c.conversation_id = p_conversation_id and c.activated_at is null
                  and c.commit_id <> p_commit_id)
        then raise exception 'mls_package_claim_changed' using errcode = 'ML021'; end if;
        select d.signature_key, d.revision into current_key, current_revision
        from public.get_mls_device_directory(p_conversation_id) d
        where d.user_id = p_recipient_user_id and d.device_id = p_recipient_device_id;
        if current_key is distinct from p_expected_signature_key or
            current_revision is distinct from p_expected_revision
        then raise exception 'mls_directory_changed' using errcode = 'ML007'; end if;
        return query select previous.package_ref, previous.key_package, previous.expires_at,
            current_key, 'metochat:mls:v1:' || p_recipient_user_id::text || ':' || p_recipient_device_id,
            current_revision;
        return;
    end if;
    if exists (select 1 from public.mls_epoch_commits c
        where c.conversation_id = p_conversation_id and c.activated_at is null)
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    select * into claimed from public.claim_mls_key_package(p_sender_device_id, p_conversation_id,
        p_recipient_user_id, p_recipient_device_id, p_expected_revision, p_expected_signature_key);
    update public.mls_key_packages kp set claimed_conversation_id = p_conversation_id,
        claimed_sender_device_id = p_sender_device_id, claimed_commit_id = p_commit_id
    where kp.package_ref = claimed.package_ref and kp.claimed_by = me and kp.claimed_at is not null
      and kp.claimed_conversation_id is null and kp.claimed_bootstrap_id is null
      and kp.claimed_commit_id is null;
    if not found then raise exception 'mls_package_claim_changed' using errcode = 'ML021'; end if;
    return query select claimed.package_ref, claimed.key_package, claimed.expires_at,
        claimed.signature_key, claimed.credential_identity, claimed.revision;
end;
$$;
revoke execute on function public.claim_mls_epoch_key_package(text, uuid, uuid, bigint, uuid, text, bigint, text)
    from public, anon, authenticated;
grant execute on function public.claim_mls_epoch_key_package(text, uuid, uuid, bigint, uuid, text, bigint, text)
    to authenticated;

create function public.publish_mls_epoch_commit(
    p_sender_device_id text, p_conversation_id uuid, p_commit_id uuid, p_from_epoch bigint,
    p_group_id text, p_membership_revision integer, p_roster jsonb, p_commit_wire text,
    p_welcome_recipients jsonb default '[]'::jsonb, p_welcome_wire text default null,
    p_wire_version smallint default 1
)
returns public.mls_epoch_commits
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_signature text;
    state public.mls_conversation_sessions%rowtype;
    saved public.mls_epoch_commits%rowtype;
    current_revision integer;
    live_roster jsonb;
    expected_targets jsonb;
    provided_targets jsonb;
    target jsonb;
    previous_device jsonb;
begin
    if p_commit_id is null or p_from_epoch is null or p_from_epoch < 1 or
        p_from_epoch >= 9223372036854775807 or p_sender_device_id is null or
        p_sender_device_id !~ '^[A-Za-z0-9_-]{8,128}$' or
        p_group_id is null or p_group_id !~ '^[A-Za-z0-9+/]{43}=$' or
        p_membership_revision is null or p_membership_revision <= 0 or
        p_wire_version is distinct from 1 or p_roster is null or
        jsonb_typeof(p_roster) is distinct from 'array' or
        jsonb_array_length(p_roster) not between 2 and 256 or
        pg_catalog.pg_column_size(p_roster) > 131072 or
        p_welcome_recipients is null or jsonb_typeof(p_welcome_recipients) is distinct from 'array' or
        jsonb_array_length(p_welcome_recipients) > 256 or
        p_commit_wire is null or char_length(p_commit_wire) not between 44 and 349528 or
        p_commit_wire !~ '^[A-Za-z0-9+/]+={0,2}$' or
        (p_welcome_wire is not null and (char_length(p_welcome_wire) not between 44 and 349528 or
            p_welcome_wire !~ '^[A-Za-z0-9+/]+={0,2}$'))
    then raise exception 'invalid_mls_commit' using errcode = 'ML030'; end if;
    if pg_catalog.encode(pg_catalog.decode(p_group_id, 'base64'), 'base64') <> p_group_id or
       pg_catalog.octet_length(pg_catalog.decode(p_group_id, 'base64')) <> 32 or
       pg_catalog.replace(pg_catalog.replace(pg_catalog.encode(
           pg_catalog.decode(p_commit_wire, 'base64'), 'base64'), pg_catalog.chr(10), ''), pg_catalog.chr(13), '') <> p_commit_wire or
       pg_catalog.octet_length(pg_catalog.decode(p_commit_wire, 'base64')) > 262144
    then raise exception 'invalid_mls_commit' using errcode = 'ML030'; end if;
    if p_welcome_wire is not null and (
       pg_catalog.replace(pg_catalog.replace(pg_catalog.encode(
           pg_catalog.decode(p_welcome_wire, 'base64'), 'base64'), pg_catalog.chr(10), ''), pg_catalog.chr(13), '') <> p_welcome_wire or
       pg_catalog.octet_length(pg_catalog.decode(p_welcome_wire, 'base64')) > 262144
    ) then raise exception 'invalid_mls_commit' using errcode = 'ML030'; end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select d.signature_key into own_signature from public.mls_device_directory d
    where d.user_id = me and d.device_id = p_sender_device_id;
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id for update;
    if not found or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    -- Only the exact sender can retrieve an already committed wire after a lost response.
    -- Never re-encrypt or overwrite an earlier Commit, even after a subsequent epoch change.
    select c.* into saved from public.mls_epoch_commits c
    where c.sender_id = me and c.commit_id = p_commit_id;
    if found then
        if saved.conversation_id is distinct from p_conversation_id or
            saved.sender_device_id is distinct from p_sender_device_id or
            saved.group_id is distinct from p_group_id or saved.from_epoch is distinct from p_from_epoch or
            saved.to_membership_revision is distinct from p_membership_revision or
            saved.to_roster is distinct from p_roster or saved.commit_wire is distinct from p_commit_wire or
            saved.welcome_recipients is distinct from p_welcome_recipients or
            saved.welcome_wire is distinct from p_welcome_wire or saved.wire_version is distinct from p_wire_version
        then raise exception 'mls_commit_retry_conflict' using errcode = 'ML032'; end if;
        return saved;
    end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for share;
    if not found or not state.enabled or state.epoch <> p_from_epoch or
        state.group_id <> p_group_id or p_membership_revision < state.membership_revision or
        exists (select 1 from public.mls_epoch_commits c
            where c.conversation_id = p_conversation_id and c.activated_at is null)
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    if not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
        'device_id', p_sender_device_id, 'signature_key', own_signature))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    perform 1 from public.mls_directory_revisions r
    join public.conversation_participants cp on cp.user_id = r.user_id
    where cp.conversation_id = p_conversation_id for share of r;
    live_roster := public.current_mls_wire_roster(p_conversation_id);
    if live_roster = '[]'::jsonb or live_roster @> '[{"signature_key":null}]'::jsonb or
        live_roster @> '[{"device_id":null}]'::jsonb or
        live_roster <> p_roster or current_revision is distinct from p_membership_revision or
        not p_roster @> jsonb_build_array(jsonb_build_object('user_id', me,
            'device_id', p_sender_device_id, 'signature_key', own_signature))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    -- Reusing a device ID with a different signer is ambiguous to a stored MLS credential.
    -- Device rekey must use a NEW device ID and an independently reviewed identity transition.
    if exists (select 1 from jsonb_array_elements(state.roster) old_member
        join jsonb_array_elements(p_roster) new_member
          on old_member ->> 'user_id' = new_member ->> 'user_id'
         and old_member ->> 'device_id' = new_member ->> 'device_id'
        where old_member ->> 'signature_key' is distinct from new_member ->> 'signature_key')
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    select coalesce(jsonb_agg(jsonb_build_object('user_id', new_member ->> 'user_id',
        'device_id', new_member ->> 'device_id') order by new_member ->> 'user_id',
        new_member ->> 'device_id'), '[]'::jsonb) into expected_targets
    from jsonb_array_elements(p_roster) new_member
    where not exists (select 1 from jsonb_array_elements(state.roster) old_member
        where old_member ->> 'user_id' = new_member ->> 'user_id' and
            old_member ->> 'device_id' = new_member ->> 'device_id');
    if jsonb_array_length(expected_targets) <> jsonb_array_length(p_welcome_recipients) or
        (expected_targets = '[]'::jsonb) is distinct from (p_welcome_wire is null)
    then raise exception 'mls_commit_targets_changed' using errcode = 'ML033'; end if;
    for target in select value from jsonb_array_elements(p_welcome_recipients) loop
        if jsonb_typeof(target) is distinct from 'object' or
            jsonb_typeof(target -> 'user_id') is distinct from 'string' or
            jsonb_typeof(target -> 'device_id') is distinct from 'string' or
            jsonb_typeof(target -> 'package_ref') is distinct from 'string' or
            (target - 'user_id' - 'device_id' - 'package_ref') <> '{}'::jsonb or
            (target ->> 'user_id') !~ '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$' or
            (target ->> 'device_id') !~ '^[A-Za-z0-9_-]{8,128}$' or
            (target ->> 'package_ref') !~ '^[A-Za-z0-9+/]{43}=$'
        then raise exception 'invalid_mls_commit' using errcode = 'ML030'; end if;
        perform 1 from public.mls_key_packages kp
        where kp.package_ref = target ->> 'package_ref' and
            kp.user_id = (target ->> 'user_id')::uuid and kp.device_id = target ->> 'device_id' and
            kp.claimed_by = me and kp.claimed_at is not null and kp.expires_at > now() and
            kp.claimed_conversation_id = p_conversation_id and
            kp.claimed_sender_device_id = p_sender_device_id and kp.claimed_commit_id = p_commit_id
        for share;
        if not found then raise exception 'mls_package_claim_required' using errcode = 'ML021'; end if;
    end loop;
    select coalesce(jsonb_agg(jsonb_build_object('user_id', value ->> 'user_id',
        'device_id', value ->> 'device_id') order by value ->> 'user_id',
        value ->> 'device_id'), '[]'::jsonb) into provided_targets
    from jsonb_array_elements(p_welcome_recipients);
    if provided_targets <> expected_targets then
        raise exception 'mls_commit_targets_changed' using errcode = 'ML033'; end if;
    -- The sender must reconcile its native pending application outbox before creating a Commit.
    -- SQL cannot inspect that local vault; this order covers only ALREADY published wires.
    insert into public.mls_epoch_commits(conversation_id, commit_id, sender_id, sender_device_id,
        group_id, from_epoch, to_epoch, from_membership_revision, to_membership_revision,
        from_roster, to_roster, wire_version, commit_wire, welcome_recipients, welcome_wire,
        delivery_order)
    values (p_conversation_id, p_commit_id, me, p_sender_device_id, p_group_id, p_from_epoch,
        p_from_epoch + 1, state.membership_revision, p_membership_revision, state.roster, p_roster,
        p_wire_version, p_commit_wire, p_welcome_recipients, p_welcome_wire,
        pg_catalog.nextval(pg_catalog.pg_get_serial_sequence('public.mls_application_messages', 'delivery_order')))
    returning * into saved;
    for previous_device in select value from jsonb_array_elements(state.roster) loop
        if exists (select 1 from jsonb_array_elements(p_roster) new_member
            where new_member ->> 'user_id' = previous_device ->> 'user_id' and
                new_member ->> 'device_id' = previous_device ->> 'device_id' and
                new_member ->> 'signature_key' = previous_device ->> 'signature_key')
        then
            insert into public.mls_epoch_commit_recipients(conversation_id, from_epoch, user_id, device_id)
            values (p_conversation_id, p_from_epoch, (previous_device ->> 'user_id')::uuid,
                previous_device ->> 'device_id');
        end if;
    end loop;
    for target in select value from jsonb_array_elements(p_welcome_recipients) loop
        insert into public.mls_epoch_welcome_recipients(conversation_id, from_epoch,
            user_id, device_id, package_ref)
        values (p_conversation_id, p_from_epoch, (target ->> 'user_id')::uuid,
            target ->> 'device_id', target ->> 'package_ref');
    end loop;
    return saved;
end;
$$;
revoke execute on function public.publish_mls_epoch_commit(text, uuid, uuid, bigint, text, integer, jsonb, text, jsonb, text, smallint)
    from public, anon, authenticated;
grant execute on function public.publish_mls_epoch_commit(text, uuid, uuid, bigint, text, integer, jsonb, text, jsonb, text, smallint)
    to authenticated;

-- The author may recover the exact published bytes after a lost response, not publish another
-- Commit with a different ID/wire. No other member can use this RPC to obtain Welcome secrets.
create function public.confirm_mls_epoch_commit(p_conversation_id uuid, p_commit_id uuid,
    p_sender_device_id text)
returns setof public.mls_epoch_commits
language plpgsql security definer set search_path = '' as $$
begin
    perform public.require_auth_session();
    if not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = auth.uid())
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    if not exists (select 1 from public.mls_device_directory d
        join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
        where d.user_id = auth.uid() and d.device_id = p_sender_device_id and d.revoked_at is null
          and ds.auth_session_id = public.require_auth_session() and ds.revoked_at is null)
    then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    return query select c.* from public.mls_epoch_commits c
    where c.conversation_id = p_conversation_id and c.commit_id = p_commit_id and
        c.sender_id = auth.uid() and c.sender_device_id = p_sender_device_id;
end;
$$;
revoke execute on function public.confirm_mls_epoch_commit(uuid, uuid, text) from public, anon, authenticated;
grant execute on function public.confirm_mls_epoch_commit(uuid, uuid, text) to authenticated;

-- A new device obtains ONLY its own Welcome and KeyPackage reference. The live directory and
-- target roster must still match the published transition; otherwise stop rather than joining
-- an obsolete group. The native join validates the signed package, Welcome and exact pins.
create function public.get_mls_epoch_welcome(p_conversation_id uuid, p_commit_id uuid,
    p_recipient_device_id text)
returns table (
    conversation_id uuid, commit_id uuid, sender_id uuid, sender_device_id text,
    group_id text, from_epoch bigint, to_epoch bigint, from_membership_revision integer,
    to_membership_revision integer, from_roster jsonb, to_roster jsonb,
    welcome_wire text, wire_version smallint, package_ref text, delivery_order bigint,
    created_at timestamptz, acknowledged_at timestamptz
)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    saved public.mls_epoch_commits%rowtype;
    target public.mls_epoch_welcome_recipients%rowtype;
begin
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    perform 1 from public.conversations c where c.id = p_conversation_id for share;
    if not found or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select c.* into saved from public.mls_epoch_commits c
    where c.conversation_id = p_conversation_id and c.commit_id = p_commit_id;
    select r.* into target from public.mls_epoch_welcome_recipients r
    where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
        r.user_id = me and r.device_id = p_recipient_device_id;
    if not found then return; end if;
    if public.current_mls_wire_roster(p_conversation_id) <> saved.to_roster then
        raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    return query select saved.conversation_id, saved.commit_id, saved.sender_id,
        saved.sender_device_id, saved.group_id, saved.from_epoch, saved.to_epoch,
        saved.from_membership_revision, saved.to_membership_revision, saved.from_roster,
        saved.to_roster, saved.welcome_wire, saved.wire_version, target.package_ref,
        saved.delivery_order, saved.created_at, target.acknowledged_at;
end;
$$;
revoke execute on function public.get_mls_epoch_welcome(uuid, uuid, text) from public, anon, authenticated;
grant execute on function public.get_mls_epoch_welcome(uuid, uuid, text) to authenticated;

create function public.get_mls_epoch_welcome_inbox(
    p_recipient_device_id text, p_before_created_at timestamptz default null,
    p_before_commit_id uuid default null, p_limit integer default 50
)
returns table (
    conversation_id uuid, commit_id uuid, sender_id uuid, sender_device_id text,
    group_id text, from_epoch bigint, to_epoch bigint, from_membership_revision integer,
    to_membership_revision integer, from_roster jsonb, to_roster jsonb,
    welcome_wire text, wire_version smallint, package_ref text, delivery_order bigint,
    created_at timestamptz, acknowledged_at timestamptz
)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    item record;
begin
    perform public.require_auth_session();
    if p_limit is null or p_limit not between 1 and 100 or
        (p_before_created_at is null) <> (p_before_commit_id is null)
    then raise exception 'invalid_mls_welcome_page' using errcode = 'ML026'; end if;
    -- The per-row lookup independently validates the exact device session and live roster.
    if not exists (select 1 from public.mls_device_directory d
        join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
        where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
          and ds.auth_session_id = public.require_auth_session() and ds.revoked_at is null)
    then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    for item in select c.conversation_id, c.commit_id from public.mls_epoch_welcome_recipients r
        join public.mls_epoch_commits c on c.conversation_id = r.conversation_id and c.from_epoch = r.from_epoch
        join public.conversation_participants cp on cp.conversation_id = c.conversation_id and cp.user_id = me
        where r.user_id = me and r.device_id = p_recipient_device_id and
            r.acknowledged_at is null and
            (p_before_created_at is null or
                (c.created_at, c.commit_id) < (p_before_created_at, p_before_commit_id))
        order by c.created_at desc, c.commit_id desc limit p_limit
    loop
        return query select * from public.get_mls_epoch_welcome(item.conversation_id,
            item.commit_id, p_recipient_device_id);
    end loop;
end;
$$;
revoke execute on function public.get_mls_epoch_welcome_inbox(text, timestamptz, uuid, integer)
    from public, anon, authenticated;
grant execute on function public.get_mls_epoch_welcome_inbox(text, timestamptz, uuid, integer)
    to authenticated;

-- Receipt operations lock conversation BEFORE recipient: publication/activation take the same
-- lock order. A pending membership change or revocation fails, never silently drops a device.
create function public.ack_mls_epoch_commit(p_conversation_id uuid, p_commit_id uuid,
    p_recipient_device_id text)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    saved public.mls_epoch_commits%rowtype;
    current_revision integer;
begin
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id for share;
    if not found or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select c.* into saved from public.mls_epoch_commits c
    where c.conversation_id = p_conversation_id and c.commit_id = p_commit_id;
    if not found or not exists (select 1 from public.mls_epoch_commit_recipients r
        where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
            r.user_id = me and r.device_id = p_recipient_device_id)
    then raise exception 'mls_commit_not_found' using errcode = 'ML034'; end if;
    if current_revision is distinct from saved.to_membership_revision or
        public.current_mls_wire_roster(p_conversation_id) <> saved.to_roster
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    update public.mls_epoch_commit_recipients r set acknowledged_at = coalesce(r.acknowledged_at, now())
    where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
        r.user_id = me and r.device_id = p_recipient_device_id;
    return true;
end;
$$;
revoke execute on function public.ack_mls_epoch_commit(uuid, uuid, text) from public, anon, authenticated;
grant execute on function public.ack_mls_epoch_commit(uuid, uuid, text) to authenticated;

create function public.ack_mls_epoch_welcome(p_conversation_id uuid, p_commit_id uuid,
    p_recipient_device_id text)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    saved public.mls_epoch_commits%rowtype;
    current_revision integer;
begin
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id for share;
    if not found or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select c.* into saved from public.mls_epoch_commits c
    where c.conversation_id = p_conversation_id and c.commit_id = p_commit_id;
    if not found or not exists (select 1 from public.mls_epoch_welcome_recipients r
        where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
            r.user_id = me and r.device_id = p_recipient_device_id)
    then raise exception 'mls_welcome_not_found' using errcode = 'ML025'; end if;
    if current_revision is distinct from saved.to_membership_revision or
        public.current_mls_wire_roster(p_conversation_id) <> saved.to_roster
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    update public.mls_epoch_welcome_recipients r set acknowledged_at = coalesce(r.acknowledged_at, now())
    where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
        r.user_id = me and r.device_id = p_recipient_device_id;
    return true;
end;
$$;
revoke execute on function public.ack_mls_epoch_welcome(uuid, uuid, text) from public, anon, authenticated;
grant execute on function public.ack_mls_epoch_welcome(uuid, uuid, text) to authenticated;

-- The sender calls this ONLY after its own SQLCipher group/outbox is committed and the exact
-- relay receipt confirmed. This SQL check cannot attest the native ratchet or a malicious ACK.
-- Both the Commit row and the new session epoch become visible in ONE transaction. Old-epoch
-- sends fail during publication and after activation; no app wire is published in between.
create function public.activate_mls_epoch_commit(p_sender_device_id text,
    p_conversation_id uuid, p_commit_id uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    saved public.mls_epoch_commits%rowtype;
    state public.mls_conversation_sessions%rowtype;
    current_revision integer;
    retained_count integer;
    target_count integer;
    expected_count integer;
begin
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id for update;
    if not found or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select c.* into saved from public.mls_epoch_commits c
    where c.conversation_id = p_conversation_id and c.commit_id = p_commit_id for update;
    if not found or saved.sender_id <> me or saved.sender_device_id <> p_sender_device_id then
        raise exception 'mls_commit_not_found' using errcode = 'ML034'; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for update;
    if not found or not state.enabled or state.group_id <> saved.group_id then
        raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    if saved.activated_at is not null then
        if state.epoch = saved.to_epoch and state.roster = saved.to_roster and
            state.membership_revision = saved.to_membership_revision
        then return true; end if;
        raise exception 'mls_epoch_changed' using errcode = 'ML015';
    end if;
    if state.epoch <> saved.from_epoch or state.roster <> saved.from_roster or
        state.membership_revision <> saved.from_membership_revision or
        current_revision is distinct from saved.to_membership_revision
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    perform 1 from public.mls_directory_revisions r
    join public.conversation_participants cp on cp.user_id = r.user_id
    where cp.conversation_id = p_conversation_id for share of r;
    if public.current_mls_wire_roster(p_conversation_id) <> saved.to_roster then
        raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    select count(*)::integer into expected_count from jsonb_array_elements(saved.from_roster) old_member
        where exists (select 1 from jsonb_array_elements(saved.to_roster) new_member
            where new_member ->> 'user_id' = old_member ->> 'user_id' and
                new_member ->> 'device_id' = old_member ->> 'device_id' and
                new_member ->> 'signature_key' = old_member ->> 'signature_key');
    -- A privileged accidental deletion of a receipt row is not permission to skip a device.
    select count(*)::integer into retained_count from public.mls_epoch_commit_recipients r
    where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch;
    select count(*)::integer into target_count from public.mls_epoch_welcome_recipients r
    where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch;
    if retained_count <> expected_count or target_count <> jsonb_array_length(saved.welcome_recipients) or
        exists (select 1 from public.mls_epoch_commit_recipients r
            where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
                r.acknowledged_at is null) or
        exists (select 1 from public.mls_epoch_welcome_recipients r
            where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
                r.acknowledged_at is null)
    then raise exception 'mls_commit_incomplete' using errcode = 'ML035'; end if;
    update public.mls_epoch_commits c set activated_at = now()
    where c.conversation_id = p_conversation_id and c.from_epoch = saved.from_epoch;
    update public.mls_conversation_sessions s set epoch = saved.to_epoch,
        membership_revision = saved.to_membership_revision, roster = saved.to_roster
    where s.conversation_id = p_conversation_id;
    return true;
end;
$$;
revoke execute on function public.activate_mls_epoch_commit(text, uuid, uuid)
    from public, anon, authenticated;
grant execute on function public.activate_mls_epoch_commit(text, uuid, uuid) to authenticated;

-- Replace the initial-only structural guard: epoch 1 remains bound to the initial Welcome,
-- and EVERY subsequent epoch requires exactly one activated, immutable predecessor Commit.
-- Direct inserts of a fabricated epoch-2 session and skipped/rolled-back epochs stay blocked.
create or replace function public.require_mls_initial_welcome_for_session()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    initial public.mls_initial_welcomes%rowtype;
begin
    select w.* into initial from public.mls_initial_welcomes w
    join public.conversations c on c.id = w.conversation_id and c.mls_from_creation
    where w.conversation_id = new.conversation_id;
    if not found or new.group_id is distinct from initial.group_id then
        raise exception 'mls_bootstrap_unavailable' using errcode = 'ML024'; end if;
    if new.epoch = 1 then
        if new.membership_revision is distinct from initial.membership_revision or
            new.roster is distinct from initial.roster
        then raise exception 'mls_bootstrap_unavailable' using errcode = 'ML024'; end if;
    elsif tg_op <> 'UPDATE' or not old.enabled or new.epoch < old.epoch or
        (new.epoch = old.epoch and
            (new.membership_revision is distinct from old.membership_revision or
             new.roster is distinct from old.roster)) or
        (new.epoch <> old.epoch and not exists (select 1 from public.mls_epoch_commits c
            where c.conversation_id = new.conversation_id and c.from_epoch = old.epoch and
                c.to_epoch = new.epoch and c.group_id = new.group_id and
                c.from_membership_revision = old.membership_revision and
                c.from_roster = old.roster and c.to_membership_revision = new.membership_revision and
                c.to_roster = new.roster and c.activated_at is not null))
    then raise exception 'mls_epoch_commit_required' using errcode = 'ML036'; end if;
    return new;
end;
$$;

-- Direct privileged INSERTs must not sidestep session, device, revision, roster or pending-
-- Commit checks. The application RPC already holds these locks in this order; service-role
-- writers (including an Edge worker) cannot fabricate a successor-epoch app wire by bypassing
-- the RPC. Exact retries of published wires do not INSERT; the send RPC compares all fields.
create function public.reject_mls_application_during_commit()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_key text;
    revision integer;
    state public.mls_conversation_sessions%rowtype;
begin
    if me is null or new.sender_id is distinct from me then
        raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select d.signature_key into own_key from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = new.sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into revision from public.conversations c
    where c.id = new.conversation_id for share;
    if not found or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = new.conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = new.conversation_id for share;
    if not found or not state.enabled or state.group_id is distinct from new.group_id or
        state.epoch is distinct from new.epoch or
        state.membership_revision is distinct from new.membership_revision or
        revision is distinct from state.membership_revision or state.roster is distinct from new.roster
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    if exists (select 1 from public.mls_epoch_commits c
        where c.conversation_id = new.conversation_id and c.activated_at is null)
    then raise exception 'mls_commit_pending' using errcode = 'ML037'; end if;
    perform 1 from public.mls_directory_revisions r
    join public.conversation_participants cp on cp.user_id = r.user_id
    where cp.conversation_id = new.conversation_id for share of r;
    if not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
        'device_id', new.sender_device_id, 'signature_key', own_key)) or
        public.current_mls_wire_roster(new.conversation_id) <> state.roster
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    return new;
end;
$$;
create trigger mls_application_commit_guard before insert on public.mls_application_messages
    for each row execute function public.reject_mls_application_during_commit();
revoke execute on function public.reject_mls_application_during_commit() from public, anon, authenticated;

-- Participant joins are ordered after BOTH application and Commit wires. A new/rejoining account
-- never acquires another person's old Commit merely because no app message followed it yet.
create or replace function public.record_mls_join_delivery_order()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    perform 1 from public.conversations c where c.id = new.conversation_id for update;
    select greatest(coalesce((select max(m.delivery_order) from public.mls_application_messages m
        where m.conversation_id = new.conversation_id), 0),
        coalesce((select max(c.delivery_order) from public.mls_epoch_commits c
        where c.conversation_id = new.conversation_id), 0)) into new.mls_join_delivery_order;
    return new;
end;
$$;

-- Ordered opaque events. Only the exact enrolled installation gets app wires from a roster
-- containing its CURRENT signing key, and retained members get their own Commit rows. Never
-- put encrypted Welcomes in this feed. A native transaction must authenticate each event and
-- advance ONE cursor; a server row does not attest MLS validity.
create function public.get_mls_epoch_events_after(
    p_conversation_id uuid, p_recipient_device_id text,
    p_after_delivery_order bigint default null, p_limit integer default 50
)
returns table (event_type text, delivery_order bigint, application_message jsonb, epoch_commit jsonb)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_key text;
    join_order bigint;
begin
    if (p_after_delivery_order is not null and p_after_delivery_order < 1) or
        p_limit is null or p_limit not between 1 and 100
    then raise exception 'invalid_mls_cursor' using errcode = 'ML028'; end if;
    select d.signature_key into own_key from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select cp.mls_join_delivery_order into join_order from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    return query
    select e.kind, e.position, e.app, e.commit from (
        select 'application'::text as kind, m.delivery_order as position,
            to_jsonb(m) as app, null::jsonb as commit
        from public.mls_application_messages m
        where m.conversation_id = p_conversation_id and m.delivery_order > join_order and
            m.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
                'device_id', p_recipient_device_id, 'signature_key', own_key))
        union all
        select 'commit'::text, c.delivery_order, null::jsonb,
            jsonb_build_object('conversation_id', c.conversation_id,
                'commit_id', c.commit_id, 'sender_id', c.sender_id,
                'sender_device_id', c.sender_device_id, 'group_id', c.group_id,
                'from_epoch', c.from_epoch, 'to_epoch', c.to_epoch,
                'from_membership_revision', c.from_membership_revision,
                'to_membership_revision', c.to_membership_revision,
                'from_roster', c.from_roster, 'to_roster', c.to_roster,
                'commit_wire', c.commit_wire, 'wire_version', c.wire_version,
                'delivery_order', c.delivery_order, 'created_at', c.created_at)
        from public.mls_epoch_commits c
        join public.mls_epoch_commit_recipients r on r.conversation_id = c.conversation_id
            and r.from_epoch = c.from_epoch and r.user_id = me and r.device_id = p_recipient_device_id
        where c.conversation_id = p_conversation_id and c.delivery_order > join_order and
            c.to_roster @> jsonb_build_array(jsonb_build_object('user_id', me,
                'device_id', p_recipient_device_id, 'signature_key', own_key))
    ) e where p_after_delivery_order is null or e.position > p_after_delivery_order
    order by e.position asc limit p_limit;
end;
$$;
revoke execute on function public.get_mls_epoch_events_after(uuid, text, bigint, integer)
    from public, anon, authenticated;
grant execute on function public.get_mls_epoch_events_after(uuid, text, bigint, integer)
    to authenticated;

-- Older clients do not understand Commit events. Retire their *ratchet* feed as soon as a
-- Commit is published rather than trusting a caller cursor that skips over its position.
-- This deliberately fails closed even if earlier app rows remain to be read. New clients must
-- consume the unified feed and authenticate the native transition before advancing its cursor.
create or replace function public.get_mls_application_messages_after(
    p_conversation_id uuid, p_after_delivery_order bigint default null, p_limit integer default 50
)
returns setof public.mls_application_messages
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_key text;
    own_device text;
    join_order bigint;
begin
    if (p_after_delivery_order is not null and p_after_delivery_order < 1) or
        p_limit is null or p_limit not between 1 and 100
    then raise exception 'invalid_mls_cursor' using errcode = 'ML028'; end if;
    select d.device_id, d.signature_key into own_device, own_key
    from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.revoked_at is null and ds.auth_session_id = session_id
      and ds.revoked_at is null for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select cp.mls_join_delivery_order into join_order from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    -- A caller-provided cursor beyond the Commit is NOT evidence of native processing.
    -- Permanently retire the application-only ratchet feed for this chat after publication;
    -- even a newly joined installation must use the unified event/Welcome path.
    if exists (select 1 from public.mls_epoch_commits c
        where c.conversation_id = p_conversation_id)
    then raise exception 'mls_commit_required' using errcode = 'ML038'; end if;
    return query select m.* from public.mls_application_messages m
    where m.conversation_id = p_conversation_id and m.delivery_order > join_order and
        (p_after_delivery_order is null or m.delivery_order > p_after_delivery_order) and
        m.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
            'device_id', own_device, 'signature_key', own_key))
    order by m.delivery_order asc limit p_limit;
end;
$$;

-- Display pagination also must not leak a new epoch's wire to a revoked/removed installation.
-- The client must not use this timestamp-sorted API as a native receive cursor.
create or replace function public.get_mls_application_messages(
    p_conversation_id uuid, p_before_created_at timestamptz default null,
    p_before_id uuid default null, p_limit integer default 50
)
returns setof public.mls_application_messages
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_key text;
    own_device text;
begin
    select d.device_id, d.signature_key into own_device, own_key
    from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.revoked_at is null and ds.auth_session_id = session_id
      and ds.revoked_at is null for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    if not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    return query select m.* from public.mls_application_messages m
    join public.conversation_participants cp on cp.conversation_id = m.conversation_id
        and cp.user_id = me
    where m.conversation_id = p_conversation_id and m.delivery_order > cp.mls_join_delivery_order and
        m.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
            'device_id', own_device, 'signature_key', own_key)) and
        (p_before_created_at is null or
            (m.created_at, m.id) < (p_before_created_at,
                coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid)))
    order by m.created_at desc, m.id desc
    limit least(greatest(coalesce(p_limit, 50), 1), 100);
end;
$$;

-- A revoked installation may still have a live GoTrue session and know old object paths.
-- Require its exact active directory entry and current MLS roster for media access; freeze
-- uploads while an epoch is pending. Historical objects and ciphertext are NOT deleted.
create or replace function public.mls_media_allowed(p_name text, p_upload boolean)
returns boolean language plpgsql volatile security definer set search_path = '' as $$
declare
    conversation uuid;
    me uuid := auth.uid();
    session_id uuid;
begin
    if p_name is null or char_length(p_name) > 512 or p_name !~
        '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}/[0-9]{1,2}\.bin$'
    then return false; end if;
    if p_upload and (storage.foldername(p_name))[2] <> me::text then return false; end if;
    session_id := public.require_auth_session();
    conversation := public.chat_media_conversation_id(p_name);
    if p_upload then
        perform 1 from public.conversations c where c.id = conversation for share of c;
        if not found then return false; end if;
    end if;
    return exists (select 1 from public.mls_conversation_sessions s
        join public.conversation_participants cp on cp.conversation_id = s.conversation_id
            and cp.user_id = me
        join public.device_sessions ds on ds.user_id = me and ds.auth_session_id = session_id
            and ds.revoked_at is null
        join public.mls_device_directory d on d.user_id = me and d.device_id = ds.device_id
            and d.revoked_at is null
        where s.conversation_id = conversation and s.enabled and
            s.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
                'device_id', ds.device_id, 'signature_key', d.signature_key))) and
        (not p_upload or not exists (select 1 from public.mls_epoch_commits c
            where c.conversation_id = conversation and c.activated_at is null));
end;
$$;

-- Wake foreground/reconnected clients to fetch the ordered feed; no plaintext push body.
create function public.signal_mls_epoch_commit()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    perform public.broadcast_signal('conversation:' || new.conversation_id, 'messages_changed',
        jsonb_build_object('conversation_id', new.conversation_id));
    perform public.signal_conversation_participants(new.conversation_id);
    return null;
end;
$$;
create trigger mls_epoch_commit_after_insert after insert on public.mls_epoch_commits
    for each row execute function public.signal_mls_epoch_commit();
revoke execute on function public.signal_mls_epoch_commit() from public, anon, authenticated;

comment on table public.mls_epoch_commits is
    'Opaque immutable ordered MLS Commit and optional target-only Welcome. Server receipts are NOT proof of an MLS transition.';
notify pgrst, 'reload schema';
