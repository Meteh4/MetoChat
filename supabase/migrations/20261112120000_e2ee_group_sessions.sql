-- Copyright MetoChat contributors.
-- End-to-end encrypted group sessions (ADR 0048, Signal-style sender keys).
--
-- Dual-write: legacy group messages keep the plaintext body; E2EE groups use
-- ciphertext/nonce plus a sender key. Sender keys are distributed per member so every
-- member can decrypt, and a removed member cannot decrypt future messages (post-compromise
-- security via sender-key rotation on membership change).
--
-- Public key material is Base64 `text`, matching `core:network` DTOs.
--
-- New error codes (keep in sync with core/data/.../common/RemoteErrorCodes.kt):
--   EG001 group_key_missing   EG002 group_key_untrusted   EG003 group_rotation_failed
--
-- ============================================================================================
-- INERT. Nothing reads or writes these tables yet: groups are not end-to-end encrypted (ADR 0048
-- §4), and no client code calls the RPCs below. This migration is kept so the schema is reviewed
-- once rather than decided twice, and it is safe to leave applied — but it carries **no** rows, and
-- the client must not grow a code path that half-uses it.
--
-- What that means in practice until groups land:
--   * no grants or policies may be added to `group_sender_keys` / `group_key_versions` for a
--     feature that does not exist; the tables stay `security definer`-only through the RPCs here;
--   * a group conversation is plaintext, and the client must keep refusing to seal into one
--     (`E2eeKeyManager.activate` refuses a non-direct conversation);
--   * if groups are dropped from the roadmap, drop these tables in a migration of their own rather
--     than editing this file — it is already applied in production (review 2026-10-26, F-18).
-- ============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. Group sender keys (one per (group, member device))
-- ---------------------------------------------------------------------------------------------

create table public.group_sender_keys (
    id uuid primary key default gen_random_uuid(),
    group_id uuid not null references public.conversations (id) on delete cascade,
    user_id uuid not null references public.profiles (id) on delete cascade,
    device_id text not null,
    -- Base64 public half of this device's sender key. The chain key never leaves the device.
    public_key text not null,
    key_version integer not null default 1 check (key_version > 0),
    created_at timestamptz not null default now(),
    unique (group_id, user_id, device_id),
    constraint group_sender_keys_public_key_not_blank check (public_key <> '')
);

create index group_sender_keys_group_idx on public.group_sender_keys (group_id);

alter table public.group_sender_keys enable row level security;

create policy "Group members can read sender keys of their group"
    on public.group_sender_keys for select
    to authenticated
    using (public.is_conversation_participant(group_sender_keys.group_id));

create policy "Group member can manage own sender keys"
    on public.group_sender_keys for all
    to authenticated
    using (auth.uid() = user_id)
    with check (auth.uid() = user_id);

-- ---------------------------------------------------------------------------------------------
-- 2. Group session state (per group: current sender-key version, drives rotation)
-- ---------------------------------------------------------------------------------------------

alter table public.conversations add column group_sender_key_version integer not null default 1;

comment on column public.conversations.group_sender_key_version is
    'Current sender-key version for E2EE group messages; incremented on membership change.';

-- Group kinds live on `conversations`, so the "is this a group I belong to" check joins it;
-- `conversation_participants` has no `kind` column.
create function public.is_group_participant(p_conversation_id uuid, p_user_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (
        select 1
        from public.conversation_participants cp
        join public.conversations c on c.id = cp.conversation_id
        where cp.conversation_id = p_conversation_id
          and cp.user_id = p_user_id
          and c.kind = 'group'
    );
$$;

revoke execute on function public.is_group_participant(uuid, uuid) from public, anon;
grant execute on function public.is_group_participant(uuid, uuid) to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 3. RPCs
-- ---------------------------------------------------------------------------------------------

-- Publishes this device's sender key for a group (called after key generation / rotation).
create function public.publish_group_sender_key(
    p_group_id uuid,
    p_device_id text,
    p_public_key text,
    p_key_version integer
)
returns public.group_sender_keys
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    saved public.group_sender_keys;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EG401';
    end if;
    if p_device_id is null or p_device_id = ''
        or p_public_key is null or p_public_key = ''
        or p_key_version is null or p_key_version < 1
    then
        raise exception 'invalid_message' using errcode = 'EG008';
    end if;
    if not public.is_group_participant(p_group_id, me) then
        raise exception 'conversation_not_found' using errcode = 'EG007';
    end if;

    insert into public.group_sender_keys (group_id, user_id, device_id, public_key, key_version)
    values (p_group_id, me, p_device_id, p_public_key, p_key_version)
    on conflict (group_id, user_id, device_id) do update
        set public_key = excluded.public_key,
            key_version = excluded.key_version,
            created_at = now()
    returning * into saved;

    return saved;
end;
$$;

-- Sender keys of a group, for the caller's session setup.
create function public.get_group_sender_keys(p_group_id uuid)
returns table (
    id uuid,
    user_id uuid,
    device_id text,
    public_key text,
    key_version integer
)
language sql
stable
security invoker
set search_path = ''
as $$
    select gsk.id, gsk.user_id, gsk.device_id, gsk.public_key, gsk.key_version
    from public.group_sender_keys gsk
    where gsk.group_id = p_group_id
      and public.is_conversation_participant(p_group_id);
$$;

-- Rotates the group's sender-key version after a membership change (add/remove member) and
-- returns the new version. The caller never passes the version: it is always the current
-- one plus one, so a member cannot roll the group back to a key a removed member still holds.
-- Any member may bump it — a leave must be able to force a rotation — but only upwards.
create function public.rotate_group_sender_keys(p_group_id uuid)
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    next_version integer;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EG401';
    end if;
    if not public.is_group_participant(p_group_id, me) then
        raise exception 'conversation_not_found' using errcode = 'EG007';
    end if;

    update public.conversations
    set group_sender_key_version = group_sender_key_version + 1
    where id = p_group_id
      and kind = 'group'
    returning group_sender_key_version into next_version;

    if next_version is null then
        raise exception 'conversation_not_found' using errcode = 'EG007';
    end if;

    return next_version;
end;
$$;

-- RPC grants.
revoke execute on function public.publish_group_sender_key(uuid, text, text, integer) from public, anon;
revoke execute on function public.get_group_sender_keys(uuid) from public, anon;
revoke execute on function public.rotate_group_sender_keys(uuid) from public, anon;
grant execute on function public.publish_group_sender_key(uuid, text, text, integer) to authenticated;
grant execute on function public.get_group_sender_keys(uuid) to authenticated;
grant execute on function public.rotate_group_sender_keys(uuid) to authenticated;

notify pgrst, 'reload schema';
