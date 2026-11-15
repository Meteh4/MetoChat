-- P03-013 / P03-014 (ADR 0078 §1): KeyPackage stock becomes claimable only inside its lifetime.
--
-- The mailbox had no expiry concept at all. `get_mls_key_packages` listed every unclaimed package regardless of
-- age and `claim_mls_key_package` consumed it, so the directory kept offering material whose own MLS credential
-- has lapsed - and ADR 0078 :46 is explicit that a device whose standard packages have aged out is reachable only
-- through its last-resort package, not through a stale one. Because a claim is single-use, each such attempt also
-- *deletes* the row: the committer loses the package, the joiner rejects the Welcome, and the peer device is left
-- with less stock than it had. Filtering on the read and on the claim turns that into a typed `key_package_unavailable`
-- (EE024) the caller already handles, and leaves the expired row for the retention path instead.
--
-- Additive, per P03-014's acceptance. The default is an expression, so every published package carries its own
-- 28-day window from its own insert. Rows that already exist are stamped from this migration's moment rather than
-- from `created_at`, which is the deliberately later of the two: it retires the legacy backlog on a known date
-- instead of invalidating, mid-cutover, packages that a conversation in flight may still be resolving.

alter table public.mls_key_packages
    add column if not exists expires_at timestamptz not null default (now() + interval '28 days');

comment on column public.mls_key_packages.expires_at is
    'ADR 0078 §1 standard lifetime, applied per package. `last_resort` (84 days) has no producer yet: the column '
    'is deliberately not added here, because an unpopulated flag is a second source of truth - it lands with the '
    'generation path (P03-012a) and its fallback (P03-022), which are the boxes that can fill it.';

-- Both readers gain the predicate; nothing else about either RPC changes. Bodies are reproduced from
-- 20261114143539_mls_key_package_mailbox.sql so the conversation, lifecycle and ownership checks stay identical.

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
      -- ADR 0078 §1: a standard KeyPackage is only offerable inside its lifetime. The one hour is the
      -- clock-skew margin OpenMLS itself applies (:19), so this never rejects a package the joiner would
      -- still have accepted.
      and p.expires_at + interval '1 hour' > now()
    order by p.user_id, p.device_id, p.key_version, p.created_at;
end;
$$;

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
       -- The same window as `get_mls_key_packages`, and for the sharper reason: a claim is single-use, so
       -- consuming an expired package both fails the Welcome and deletes the only row that could have been
       -- re-offered. Refusing it here keeps the package unclaimed and the error typed (`EE024`).
       and p.expires_at + interval '1 hour' > now()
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

notify pgrst, 'reload schema';
