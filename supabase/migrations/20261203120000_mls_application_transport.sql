-- MLS application-message data plane (ADR 0058). This migration does NOT turn on MLS for
-- any conversation, create groups, distribute Welcome/Commit messages, or make the current
-- Android/iOS/Desktop app capable of sending MLS. A privileged protocol cutover must first
-- establish and authenticate the same MLS group/epoch/roster on ALL devices. Until then, no
-- caller may activate an MLS conversation through PostgREST.
--
-- Opaque-wire-only, immutable, per-device-sender message rows deliberately live outside the
-- legacy messages table: its nonce, identity-key and group-signature fields describe a different
-- protocol. Reusing those fields would make a native MLS wire look like a legacy ciphertext,
-- which an old client could misinterpret, re-encrypt or forward. A server can check enrollment,
-- account membership, version, roster and idempotency, but CANNOT prove an opaque wire contains
-- a valid MLS ciphertext; the native receiver must authenticate and parse it before display.

create table public.mls_conversation_sessions (
    conversation_id uuid primary key references public.conversations(id) on delete cascade,
    -- A random, exact 32-byte MLS GroupId in canonical Base64, bound to this conversation.
    group_id text not null unique check (group_id ~ '^[A-Za-z0-9+/]{43}=$'),
    epoch bigint not null check (epoch > 0),
    membership_revision integer not null check (membership_revision > 0),
    -- Full, canonical directory snapshot for this MLS epoch. When ANY signed-in installation
    -- or key changes, sends stop until a real MLS commit and roster update are accepted.
    roster jsonb not null check (jsonb_typeof(roster) = 'array' and jsonb_array_length(roster) between 1 and 256),
    enabled boolean not null default false,
    created_at timestamptz not null default now()
);

create table public.mls_application_messages (
    id uuid primary key default gen_random_uuid(),
    conversation_id uuid not null references public.conversations(id) on delete cascade,
    sender_id uuid not null references public.profiles(id) on delete cascade,
    sender_device_id text not null,
    client_id uuid not null,
    group_id text not null,
    epoch bigint not null check (epoch > 0),
    membership_revision integer not null check (membership_revision > 0),
    wire_version smallint not null check (wire_version = 1),
    wire text not null check (char_length(wire) between 44 and 87384),
    -- Freeze the device/key set used to authorize this exact send; never silently retarget a
    -- retry. These are public credentials, not a private MLS secret or user message content.
    roster jsonb not null check (jsonb_typeof(roster) = 'array'),
    created_at timestamptz not null default now(),
    constraint mls_application_messages_sender_client unique (sender_id, client_id)
);

create index mls_application_messages_timeline_idx
    on public.mls_application_messages(conversation_id, created_at desc, id desc);

-- Once MLS is activated it cannot be rolled back to a legacy or plaintext conversation. A
-- different group or device roster needs a strictly newer MLS epoch/Commit; old epochs cannot
-- be reused. Only a privileged server operation can update this table at all. Activation (or
-- rotation) locks the conversation BEFORE checking the live roster. NOWAIT avoids a deadlock
-- when an update already holds the session row and a concurrent sender holds the conversation.
-- This checks the server snapshot, NOT the validity or delivery of the native MLS Commit.
create function public.prevent_mls_session_rollback()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    current_revision integer;
    current_roster jsonb;
begin
    if tg_op = 'UPDATE' then
        if old.enabled and (
            not new.enabled or new.group_id is distinct from old.group_id or
            new.epoch < old.epoch or new.membership_revision < old.membership_revision or
            (new.epoch = old.epoch and (
                new.membership_revision is distinct from old.membership_revision or
                new.roster is distinct from old.roster
            ))
        ) then
            raise exception 'mls_session_rollback' using errcode = 'ML018';
        end if;
    end if;
    if new.enabled and (tg_op = 'INSERT' or not old.enabled or
        new.epoch is distinct from old.epoch or
        new.membership_revision is distinct from old.membership_revision or
        new.roster is distinct from old.roster
    ) then
        select c.group_sender_key_version into current_revision from public.conversations c
        where c.id = new.conversation_id for no key update nowait;
        if current_revision is distinct from new.membership_revision then
            raise exception 'mls_epoch_changed' using errcode = 'ML015';
        end if;
        current_roster := public.current_mls_wire_roster(new.conversation_id);
        if current_roster is null or current_roster = '[]'::jsonb or
            current_roster @> '[{"signature_key":null}]'::jsonb or
            current_roster <> new.roster
        then
            raise exception 'mls_roster_changed' using errcode = 'ML017';
        end if;
    end if;
    return new;
end;
$$;
create trigger mls_conversation_session_monotonic
    before insert or update on public.mls_conversation_sessions
    for each row execute function public.prevent_mls_session_rollback();
revoke execute on function public.prevent_mls_session_rollback() from public, anon, authenticated;

-- No direct SELECT/INSERT/UPDATE/DELETE through PostgREST, even for a participant. All reads
-- and writes use the functions below so a lost membership or device session immediately matters.
alter table public.mls_conversation_sessions enable row level security;
alter table public.mls_application_messages enable row level security;
revoke all on table public.mls_conversation_sessions, public.mls_application_messages
    from public, anon, authenticated;

-- A directory response includes active GoTrue sessions without MLS enrollment as NULL keys.
-- Construct exactly ONE sorted wire roster on the server and compare its JSON value (including
-- each revision, account and device identity) with the caller's frozen native roster.
create function public.current_mls_wire_roster(p_conversation_id uuid)
returns jsonb
language sql security definer set search_path = '' as $$
    select coalesce(jsonb_agg(jsonb_build_object(
        'user_id', d.user_id,
        'revision', d.revision,
        'device_id', d.device_id,
        'signature_key', d.signature_key,
        'credential_identity', d.credential_identity
    ) order by d.user_id, d.device_id), '[]'::jsonb)
    from public.get_mls_device_directory(p_conversation_id) d;
$$;
revoke execute on function public.current_mls_wire_roster(uuid) from public, anon, authenticated;

-- The service-role link-unfurl worker uses this narrow mode check to refuse URL submissions
-- from stale clients before contacting any external site. It never reveals a message or roster.
create function public.is_mls_conversation_enabled(p_conversation_id uuid)
returns boolean language sql stable security definer set search_path = '' as $$
    select exists (
        select 1 from public.mls_conversation_sessions s
        where s.conversation_id = p_conversation_id and s.enabled
    );
$$;
revoke execute on function public.is_mls_conversation_enabled(uuid) from public, anon, authenticated;
grant execute on function public.is_mls_conversation_enabled(uuid) to service_role;

-- A missing row means this conversation is NOT activated, not that the app should accept
-- plaintext. Only an authorised signed-in participant can ask about the server-side mode.
create function public.get_mls_conversation_state(p_conversation_id uuid)
returns table (enabled boolean, group_id text, epoch bigint, membership_revision integer)
language plpgsql security definer set search_path = '' as $$
begin
    perform public.require_auth_session();
    if not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = auth.uid()
    ) then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    return query
    select s.enabled, s.group_id, s.epoch, s.membership_revision
    from public.mls_conversation_sessions s where s.conversation_id = p_conversation_id;
end;
$$;
revoke execute on function public.get_mls_conversation_state(uuid) from public, anon, authenticated;
grant execute on function public.get_mls_conversation_state(uuid) to authenticated;

-- An activated MLS conversation MUST NOT take the old plaintext OR stateless-E2EE send path.
-- A separate table means the existing direct/group RPCs cannot accidentally masquerade as MLS.
-- Serialize with enablement; the same conversation row is locked by the MLS sender below.
-- The old plaintext system-event RPC is also blocked after activation: it writes member names
-- into message bodies. A native MLS Commit flow must provide encrypted membership events.
create function public.reject_non_mls_user_message()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    mls_enabled boolean;
begin
    if tg_op = 'UPDATE' then
        -- Erasing an old pre-cutover row cannot introduce plaintext. The existing security
        -- trigger also rejects resurrection, restored reply links or a nonempty tombstone.
        if new.deleted_at is not null and new.body is null and new.ciphertext is null and
            new.nonce is null and new.sender_key_id is null and new.latitude is null and
            new.longitude is null and new.location_label is null and new.link_preview is null and
            new.reply_to_id is null
        then
            return new;
        end if;
        -- Receipt/quote refreshes, reactions and other metadata changes do not introduce
        -- content. Avoid locking a conversation from a message-row lock in those cases.
        if new.body is not distinct from old.body and
            new.ciphertext is not distinct from old.ciphertext and
            new.nonce is not distinct from old.nonce and
            new.sender_key_id is not distinct from old.sender_key_id and
            new.signature is not distinct from old.signature and
            new.group_epoch is not distinct from old.group_epoch and
            new.kind is not distinct from old.kind and
            new.is_encrypted is not distinct from old.is_encrypted and
            new.latitude is not distinct from old.latitude and
            new.longitude is not distinct from old.longitude and
            new.location_label is not distinct from old.location_label and
            new.link_preview is not distinct from old.link_preview and
            new.reply_to_id is not distinct from old.reply_to_id
        then
            return new;
        end if;
    end if;
    if tg_op = 'UPDATE' then
        -- A message edit already holds the message row; NOWAIT prevents a lock inversion with
        -- a sender/cutover holding the conversation and waiting for a reply FK on that row.
        select s.enabled into mls_enabled from public.conversations c
        join public.mls_conversation_sessions s on s.conversation_id = c.id
        where c.id = new.conversation_id for no key update of c nowait;
    else
        -- INSERT must serialize with session enablement and membership changes.
        select s.enabled into mls_enabled from public.conversations c
        join public.mls_conversation_sessions s on s.conversation_id = c.id
        where c.id = new.conversation_id for no key update of c;
    end if;
    if coalesce(mls_enabled, false) then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    return new;
end;
$$;
create trigger messages_mls_downgrade_guard
    before insert or update on public.messages
    for each row execute function public.reject_non_mls_user_message();
revoke execute on function public.reject_non_mls_user_message() from public, anon, authenticated;

-- Do not attach a new legacy file or alter its plaintext metadata on a pre-cutover row. DELETE
-- is still allowed so deleting old content never gets stuck. The upload policy below blocks new
-- legacy objects too; native encrypted MLS media requires a different, unimplemented path.
create function public.reject_non_mls_attachment()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    conversation uuid;
begin
    select m.conversation_id into conversation from public.messages m where m.id = new.message_id;
    if exists (
        select 1 from public.conversations c
        join public.mls_conversation_sessions s on s.conversation_id = c.id and s.enabled
        where c.id = conversation for no key update of c nowait
    ) then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    return new;
end;
$$;
create trigger message_attachments_mls_downgrade_guard
    before insert or update on public.message_attachments
    for each row execute function public.reject_non_mls_attachment();
revoke execute on function public.reject_non_mls_attachment() from public, anon, authenticated;

-- The old chat-media bucket accepts raw bytes, so it cannot serve MLS content. Active MLS chats
-- must not upload to it via an obsolete app. Future MLS media must seal bytes on the device and
-- use a separate server path; no existing Storage object is rewritten or deleted here.
create function public.legacy_chat_media_allowed(p_conversation_id uuid)
returns boolean language sql stable security definer set search_path = '' as $$
    select public.is_conversation_participant(p_conversation_id) and not exists (
        select 1 from public.mls_conversation_sessions s
        where s.conversation_id = p_conversation_id and s.enabled
    );
$$;
revoke execute on function public.legacy_chat_media_allowed(uuid) from public, anon, authenticated;
grant execute on function public.legacy_chat_media_allowed(uuid) to authenticated;
drop policy "Participants can upload chat media into their own folder" on storage.objects;
create policy "Participants can upload chat media into their own folder"
    on storage.objects for insert to authenticated
    with check (
        bucket_id = 'chat-media'
        and (storage.foldername(name))[2] = (select auth.uid())::text
        and array_length(storage.foldername(name), 1) = 3
        and public.legacy_chat_media_allowed(public.chat_media_conversation_id(name))
    );

-- An old group-photo RPC could still point an activated MLS group at a previously uploaded,
-- unsealed image. Removing an old photo is erasure and stays possible; adding/replacing one
-- requires a future native-encrypted MLS media path.
create function public.reject_unencrypted_mls_group_photo()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if new.group_photo_path is not null and
        new.group_photo_path is distinct from old.group_photo_path and exists (
            select 1 from public.mls_conversation_sessions s
            where s.conversation_id = new.id and s.enabled
        )
    then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    return new;
end;
$$;
create trigger conversations_mls_group_photo_guard
    before update of group_photo_path on public.conversations
    for each row execute function public.reject_unencrypted_mls_group_photo();
revoke execute on function public.reject_unencrypted_mls_group_photo() from public, anon, authenticated;

-- Accepts ONLY a previously prepared, locally durable MLS application wire. The caller supplies
-- the exact group, epoch, membership revision and entire pinned roster that produced that wire.
-- No plaintext body, fallback RPC, media path or client-controlled enable switch exists here.
-- A retry may return an old immutable row after a roster change, but only when its ENTIRE payload
-- is identical; creating a different wire under the same client ID is never acknowledged.
create function public.send_mls_application_message(
    p_sender_device_id text,
    p_conversation_id uuid,
    p_client_id uuid,
    p_group_id text,
    p_epoch bigint,
    p_membership_revision integer,
    p_roster jsonb,
    p_wire text,
    p_wire_version smallint default 1
)
returns public.mls_application_messages
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    state public.mls_conversation_sessions%rowtype;
    saved public.mls_application_messages%rowtype;
    current_roster jsonb;
    conversation_revision integer;
begin
    if p_client_id is null or p_sender_device_id is null or
       p_sender_device_id !~ '^[A-Za-z0-9_-]{8,128}$' or
       p_group_id is null or p_group_id !~ '^[A-Za-z0-9+/]{43}=$' or
       p_epoch is null or p_epoch <= 0 or p_membership_revision is null or
       p_membership_revision <= 0 or p_wire_version is distinct from 1 or
       p_wire is null or char_length(p_wire) not between 44 and 87384 or
       p_wire !~ '^[A-Za-z0-9+/]+={0,2}$' or
       p_roster is null or jsonb_typeof(p_roster) is distinct from 'array' or
       jsonb_array_length(p_roster) not between 1 and 256 or pg_catalog.pg_column_size(p_roster) > 131072
    then
        raise exception 'invalid_mls_wire' using errcode = 'ML013';
    end if;
    if pg_catalog.encode(pg_catalog.decode(p_group_id, 'base64'), 'base64') <> p_group_id or
       pg_catalog.octet_length(pg_catalog.decode(p_group_id, 'base64')) <> 32 or
       pg_catalog.replace(pg_catalog.encode(pg_catalog.decode(p_wire, 'base64'), 'base64'), E'\n', '') <> p_wire or
       pg_catalog.octet_length(pg_catalog.decode(p_wire, 'base64')) > 65536
    then
        raise exception 'invalid_mls_wire' using errcode = 'ML013';
    end if;

    -- A previous (possibly now revoked) installation cannot post an old prepared ciphertext.
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;

    select c.group_sender_key_version into conversation_revision
    from public.conversations c where c.id = p_conversation_id for update;
    if not found or not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for share;
    if not found or not state.enabled then
        raise exception 'mls_not_enabled' using errcode = 'ML014';
    end if;

    -- Idempotency is checked before the live epoch and roster: a lost response can be confirmed
    -- with its exact bytes even after a later membership change, without posting a new wire.
    select m.* into saved from public.mls_application_messages m
    where m.sender_id = me and m.client_id = p_client_id;
    if found then
        if saved.conversation_id <> p_conversation_id or
           saved.sender_device_id <> p_sender_device_id or saved.group_id <> p_group_id or
           saved.epoch <> p_epoch or saved.membership_revision <> p_membership_revision or
           saved.wire_version <> p_wire_version or saved.wire <> p_wire or saved.roster <> p_roster
        then
            raise exception 'mls_retry_conflict' using errcode = 'ML016';
        end if;
        return saved;
    end if;

    if state.group_id is distinct from p_group_id or state.epoch is distinct from p_epoch or
       state.membership_revision is distinct from p_membership_revision or
       state.membership_revision is distinct from conversation_revision
    then
        raise exception 'mls_epoch_changed' using errcode = 'ML015';
    end if;

    -- device_sessions changes bump directory revisions; locks prevent them racing this send.
    perform 1 from public.mls_directory_revisions r
    join public.conversation_participants cp on cp.user_id = r.user_id
    where cp.conversation_id = p_conversation_id for share of r;
    current_roster := public.current_mls_wire_roster(p_conversation_id);
    if current_roster is null or current_roster = '[]'::jsonb or
       current_roster @> '[{"signature_key":null}]'::jsonb or
       current_roster <> state.roster or p_roster <> state.roster
    then
        raise exception 'mls_roster_changed' using errcode = 'ML017';
    end if;

    insert into public.mls_application_messages(
        conversation_id, sender_id, sender_device_id, client_id, group_id,
        epoch, membership_revision, wire_version, wire, roster
    ) values (
        p_conversation_id, me, p_sender_device_id, p_client_id, p_group_id,
        p_epoch, p_membership_revision, p_wire_version, p_wire, p_roster
    ) on conflict on constraint mls_application_messages_sender_client do nothing
    returning * into saved;
    if saved.id is null then
        -- A concurrent send of the same client ID must not be mistaken for this wire.
        select m.* into saved from public.mls_application_messages m
        where m.sender_id = me and m.client_id = p_client_id;
        if saved.conversation_id <> p_conversation_id or
           saved.sender_device_id <> p_sender_device_id or saved.group_id <> p_group_id or
           saved.epoch <> p_epoch or saved.membership_revision <> p_membership_revision or
           saved.wire_version <> p_wire_version or saved.wire <> p_wire or saved.roster <> p_roster
        then
            raise exception 'mls_retry_conflict' using errcode = 'ML016';
        end if;
    end if;
    return saved;
end;
$$;
revoke execute on function public.send_mls_application_message(text, uuid, uuid, text, bigint, integer, jsonb, text, smallint)
    from public, anon, authenticated;
grant execute on function public.send_mls_application_message(text, uuid, uuid, text, bigint, integer, jsonb, text, smallint)
    to authenticated;

-- A lost RPC response may be confirmed without re-encrypting or re-posting a stale wire. Only
-- the author, while still a participant and signed in, can locate their row by client ID.
create function public.confirm_mls_application_message(
    p_conversation_id uuid, p_client_id uuid
)
returns setof public.mls_application_messages
language plpgsql security definer set search_path = '' as $$
begin
    perform public.require_auth_session();
    if not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = auth.uid()
    ) then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    return query
    select m.* from public.mls_application_messages m
    where m.conversation_id = p_conversation_id and m.sender_id = auth.uid()
      and m.client_id = p_client_id;
end;
$$;
revoke execute on function public.confirm_mls_application_message(uuid, uuid)
    from public, anon, authenticated;
grant execute on function public.confirm_mls_application_message(uuid, uuid) to authenticated;

-- Only a CURRENT participant with a live GoTrue session may fetch MLS application wires after
-- their MOST RECENT join. A newly added/rejoining member cannot browse earlier group metadata.
-- The native receiver, not this server, verifies ciphertext signer, epoch and inner routing.
create function public.get_mls_application_messages(
    p_conversation_id uuid,
    p_before_created_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 50
)
returns setof public.mls_application_messages
language plpgsql security definer set search_path = '' as $$
begin
    perform public.require_auth_session();
    if not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = auth.uid()
    ) then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    return query
    select m.* from public.mls_application_messages m
    join public.conversation_participants cp on cp.conversation_id = m.conversation_id
        and cp.user_id = auth.uid()
    where m.conversation_id = p_conversation_id and m.created_at >= cp.joined_at and (
        p_before_created_at is null or
        (m.created_at, m.id) < (p_before_created_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
    )
    order by m.created_at desc, m.id desc
    limit least(greatest(coalesce(p_limit, 50), 1), 100);
end;
$$;
revoke execute on function public.get_mls_application_messages(uuid, timestamptz, uuid, integer)
    from public, anon, authenticated;
grant execute on function public.get_mls_application_messages(uuid, timestamptz, uuid, integer)
    to authenticated;

-- Existing Realtime signals tell active devices to fetch the new opaque feed; no plaintext
-- message row is inserted into the legacy timeline. Native opening and UI merging come later.
create function public.signal_mls_application_message()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    update public.conversations c set last_message_at = new.created_at
    where c.id = new.conversation_id and (c.last_message_at is null or c.last_message_at < new.created_at);
    perform public.broadcast_signal(
        'conversation:' || new.conversation_id, 'messages_changed',
        jsonb_build_object('conversation_id', new.conversation_id)
    );
    perform public.signal_conversation_participants(new.conversation_id);
    return null;
end;
$$;
create trigger mls_application_messages_after_insert
    after insert on public.mls_application_messages
    for each row execute function public.signal_mls_application_message();
revoke execute on function public.signal_mls_application_message() from public, anon, authenticated;

comment on table public.mls_application_messages is
    'Opaque MLS application wires only; native clients must verify signer, group, epoch, inner context and replay.';
comment on table public.mls_conversation_sessions is
    'Privileged, disabled-by-default MLS group and frozen device roster binding. Never activate before all devices have the matching native group.';
notify pgrst, 'reload schema';
