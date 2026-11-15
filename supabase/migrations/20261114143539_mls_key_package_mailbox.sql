-- MLS KeyPackage mailbox and Delivery Service claim boundary.
--
-- A KeyPackage is public protocol material, but it is single-use: the private init/encryption
-- material stays in the publishing device's protected OpenMLS provider. The DS may store and hand
-- out the public package; it may not mint, rewrite, or mark a device active.

create table if not exists public.mls_key_packages (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references public.profiles (id) on delete cascade,
    device_id text not null,
    key_version integer not null,
    ciphersuite text not null,
    key_package text not null,
    claimed_at timestamptz,
    created_at timestamptz not null default now(),

    constraint mls_key_packages_device_id_is_v4 check (
        device_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
    ),
    constraint mls_key_packages_key_version_positive check (key_version >= 1),
    constraint mls_key_packages_ciphersuite_selected check (
        ciphersuite = 'MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519'
    ),
    constraint mls_key_packages_payload_nonempty check (key_package <> ''),
    constraint mls_key_packages_identity_unique unique (user_id, device_id, key_version, key_package)
);

alter table public.mls_key_packages enable row level security;
revoke all on public.mls_key_packages from anon, authenticated;

-- Direct reads are intentionally absent. Conversation-scoped reads and single-use claims are
-- validated by SECURITY DEFINER RPCs below, so a package from another conversation cannot be
-- selected by guessing a user/device id.

create or replace function public.publish_mls_key_package(
    p_device_id text,
    p_key_version integer,
    p_ciphersuite text,
    p_key_package text
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    row_id uuid;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_device_id is null
       or p_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
       or p_key_version is null or p_key_version < 1
       or p_ciphersuite is distinct from 'MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519'
       or p_key_package is null or p_key_package = ''
       or char_length(p_key_package) > 400000
    then
        raise exception 'invalid_mls_key_package' using errcode = 'EE023';
    end if;
    if not exists (
        select 1 from public.mls_devices d
        where d.user_id = me
          and d.device_id = p_device_id
          and d.key_version = p_key_version
          and d.lifecycle in ('pending_approval', 'active')
    ) then
        raise exception 'device_not_registered' using errcode = 'EE022';
    end if;

    insert into public.mls_key_packages (user_id, device_id, key_version, ciphersuite, key_package)
    values (me, p_device_id, p_key_version, p_ciphersuite, p_key_package)
    on conflict (user_id, device_id, key_version, key_package)
    do update set key_package = excluded.key_package
    returning id into row_id;
    return row_id;
end;
$$;

comment on function public.publish_mls_key_package(text, integer, text, text) is
    'Publishes one public, single-use MLS KeyPackage for this registered device. It never accepts private provider material.';
revoke all on function public.publish_mls_key_package(text, integer, text, text) from public, anon;
grant execute on function public.publish_mls_key_package(text, integer, text, text) to authenticated;

create or replace function public.get_mls_key_packages(p_conversation_id uuid)
returns table (
    user_id uuid,
    device_id text,
    key_version integer,
    ciphersuite text,
    key_package text
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if not exists (
        select 1
          from public.conversation_participants cp
          join public.conversations c on c.id = cp.conversation_id
         where cp.conversation_id = p_conversation_id
           and cp.user_id = me
           and c.kind = 'group'
           and c.group_e2ee_enabled
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;
    return query
    select p.user_id, p.device_id, p.key_version, p.ciphersuite, p.key_package
    from public.mls_key_packages p
    join public.conversation_participants cp
      on cp.conversation_id = p_conversation_id and cp.user_id = p.user_id
    join public.mls_devices d
      on d.user_id = p.user_id and d.device_id = p.device_id and d.key_version = p.key_version
    where d.lifecycle = 'active'
      and p.claimed_at is null
    order by p.user_id, p.device_id, p.key_version, p.created_at;
end;
$$;

comment on function public.get_mls_key_packages(uuid) is
    'Returns only unclaimed packages belonging to active devices in this conversation; the DS does not return pending or revoked leaves.';
revoke all on function public.get_mls_key_packages(uuid) from public, anon;
grant execute on function public.get_mls_key_packages(uuid) to authenticated;

create or replace function public.claim_mls_key_package(
    p_device_id text,
    p_key_version integer,
    p_key_package text
)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    claimed text;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    update public.mls_key_packages p
       set claimed_at = now()
     where p.user_id <> me
       and p.device_id = p_device_id
       and p.key_version = p_key_version
       and p.key_package = p_key_package
       and p.claimed_at is null
       and exists (
           select 1
           from public.conversation_participants mine
           join public.conversation_participants peer
             on peer.conversation_id = mine.conversation_id
            and peer.user_id = p.user_id
           where mine.user_id = me
       )
    returning p.key_package into claimed;
    if claimed is null then
        raise exception 'key_package_unavailable' using errcode = 'EE024';
    end if;
    return claimed;
end;
$$;

comment on function public.claim_mls_key_package(text, integer, text) is
    'Atomically consumes one peer KeyPackage. A lost client attempt is recovered by publishing a replacement package, never by reusing private material.';
revoke all on function public.claim_mls_key_package(text, integer, text) from public, anon;
grant execute on function public.claim_mls_key_package(text, integer, text) to authenticated;

notify pgrst, 'reload schema';
