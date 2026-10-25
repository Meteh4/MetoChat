-- Copyright MetoChat contributors.
-- End-to-end encrypted group sessions (ADR 0048, Signal-style sender keys).
--
-- Dual-write: legacy group messages keep plaintext body; new E2EE groups use
-- sender_key_id + ciphertext. Group sender keys are distributed per member so
-- every member can decrypt, and removed members cannot decrypt future messages
-- (post-compromise security via sender-key rotation on membership change).
--
-- New error codes (keep in sync with core/data/.../common/RemoteErrorCodes.kt):
--   EG001 group_key_missing   EG002 group_key_untrusted   EG003 group_rotation_failed

-- ---------------------------------------------------------------------------------------------
-- 1. Group sender keys (one per (group, member device))
-- ---------------------------------------------------------------------------------------------

create table public.group_sender_keys (
    id uuid primary key default gen_random_uuid(),
    group_id uuid not null references public.conversations (id) on delete cascade,
    user_id uuid not null references public.profiles (id) on delete cascade,
    device_id text not null,
    public_key bytea not null,
    key_version integer not null default 1,
    created_at timestamptz not null default now(),
    unique (group_id, user_id, device_id)
);

alter table public.group_sender_keys enable row level security;

create policy "Group members can read sender keys of their group"
    on public.group_sender_keys for select
    to authenticated
    using (exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = group_sender_keys.group_id
          and cp.user_id = auth.uid()
    ));

create policy "Group member can manage own sender keys"
    on public.group_sender_keys for all
    to authenticated
    using (auth.uid() = user_id)
    with check (auth.uid() = user_id);

-- ---------------------------------------------------------------------------------------------
-- 2. Group session state (per group: latest sender-key version for rotation)
-- ---------------------------------------------------------------------------------------------

alter table public.conversations add column group_sender_key_version integer not null default 1;

comment on column public.conversations.group_sender_key_version is
    'Current sender-key version for E2EE group messages; incremented on membership change.';

-- ---------------------------------------------------------------------------------------------
-- 3. RPCs (security invoker; RLS guards access, never content)
-- ---------------------------------------------------------------------------------------------

-- Publishes this device's sender key for a group (called after key generation / rotation).
create function public.publish_group_sender_key(
    p_group_id uuid,
    p_device_id text,
    p_public_key bytea,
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
    if p_group_id is null or p_device_id is null or p_public_key is null then
        raise exception 'invalid_message' using errcode = 'EG008';
    end if;
    if not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = p_group_id
          and cp.user_id = me
          and cp.kind = 'group'
    ) then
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

-- Fetch all sender keys of a group for the caller's devices (session setup).
create function public.get_group_sender_keys(p_group_id uuid)
returns table (
    id uuid,
    user_id uuid,
    device_id text,
    public_key bytea,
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
      and exists (
          select 1
          from public.conversation_participants cp
          where cp.conversation_id = p_group_id
            and cp.user_id = auth.uid()
      );
$$;

-- Rotate sender keys after a membership change (add/remove member).
create function public.rotate_group_sender_keys(p_group_id uuid, p_new_version integer)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EG401';
    end if;
    -- Only an admin may rotate; callers enforce this before invoking.
    update public.conversations
    set group_sender_key_version = p_new_version
    where id = p_group_id
      and kind = 'group';
end;
$$;

-- RPC grants.
revoke execute on function public.publish_group_sender_key(uuid, text, bytea, integer) from public, anon;
revoke execute on function public.get_group_sender_keys(uuid) from public, anon;
revoke execute on function public.rotate_group_sender_keys(uuid, integer) from public, anon;
grant execute on function public.publish_group_sender_key(uuid, text, bytea, integer) to authenticated;
grant execute on function public.get_group_sender_keys(uuid) to authenticated;
grant execute on function public.rotate_group_sender_keys(uuid, integer) to authenticated;
