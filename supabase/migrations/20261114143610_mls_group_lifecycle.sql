-- MLS Delivery Service group lifecycle boundary.
--
-- OpenMLS group state stays on each owner/device protected provider. Supabase stores only the
-- opaque GroupId and the exact public commit/Welcome envelope needed for DS ordering and delivery.
-- A local membership mutation is merged only after this RPC returns the exact epoch/hash receipt.

create table if not exists public.mls_conversation_groups (
    conversation_id uuid primary key references public.conversations (id) on delete cascade,
    group_id text not null unique,
    created_by uuid not null references public.profiles (id) on delete restrict,
    leaf_count integer not null default 1,
    created_at timestamptz not null default now(),
    constraint mls_conversation_groups_group_id_nonempty check (group_id <> '' and char_length(group_id) <= 512),
    constraint mls_conversation_groups_leaf_count_bounded check (leaf_count between 1 and 150)
);

alter table public.mls_conversation_groups enable row level security;
revoke all on public.mls_conversation_groups from anon, authenticated;

create table if not exists public.mls_group_commit_events (
    id uuid primary key default gen_random_uuid(),
    conversation_id uuid not null references public.conversations (id) on delete cascade,
    group_id text not null references public.mls_conversation_groups (group_id) on delete cascade,
    epoch bigint not null,
    commit text not null,
    commit_hash text not null,
    welcome text not null,
    sender_user_id uuid not null references public.profiles (id) on delete restrict,
    sender_device_id text not null,
    key_packages text[] not null default '{}',
    recipient_device_ids text[] not null default '{}',
    accepted_at timestamptz not null default now(),

    constraint mls_group_commit_events_epoch_nonnegative check (epoch >= 1),
    constraint mls_group_commit_events_commit_nonempty check (commit <> '' and char_length(commit) <= 6000000),
    constraint mls_group_commit_events_hash_shape check (commit_hash ~ '^[0-9a-f]{64}$'),
    constraint mls_group_commit_events_welcome_nonempty check (welcome <> '' and char_length(welcome) <= 6000000),
    constraint mls_group_commit_events_device_id_is_v4 check (
        sender_device_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
    ),
    constraint mls_group_commit_events_group_matches_conversation unique (conversation_id, group_id, epoch),
    constraint mls_group_commit_events_hash_unique unique (conversation_id, group_id, commit_hash)
);

alter table public.mls_group_commit_events
    add column if not exists recipient_device_ids text[] not null default '{}';

alter table public.mls_group_commit_events enable row level security;
revoke all on public.mls_group_commit_events from anon, authenticated;

comment on table public.mls_conversation_groups is
    'Opaque DS directory binding from one conversation to one MLS GroupId. The GroupId is not the conversation UUID and is never derived from a plaintext identifier.';
comment on table public.mls_group_commit_events is
    'Exact accepted MLS membership commits and Welcome envelopes. Clients merge local OpenMLS state only after the returned epoch/hash receipt matches byte-for-byte.';
comment on column public.mls_group_commit_events.key_packages is
    'Public KeyPackages consumed by this accepted commit; private init keys remain in the receiving devices'' protected providers.';

create or replace function public.get_or_create_mls_group(p_conversation_id uuid)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    value text;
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

    select group_id into value
      from public.mls_conversation_groups
     where conversation_id = p_conversation_id
     for update;
    if value is null then
        -- uuid_send supplies 16 random bytes; base64 is transport encoding only. The MLS GroupId
        -- remains opaque bytes to the native processor and is not the conversation id.
        value := encode(uuid_send(gen_random_uuid()), 'base64');
        insert into public.mls_conversation_groups (conversation_id, group_id, created_by)
        values (p_conversation_id, value, me)
        on conflict (conversation_id) do nothing;
        select group_id into value
          from public.mls_conversation_groups
         where conversation_id = p_conversation_id;
    end if;
    return value;
end;
$$;

comment on function public.get_or_create_mls_group(uuid) is
    'Returns the one opaque GroupId binding for a participant conversation; it never exposes provider state or derives the id from plaintext.';
revoke all on function public.get_or_create_mls_group(uuid) from public, anon;
grant execute on function public.get_or_create_mls_group(uuid) to authenticated;

create or replace function public.accept_mls_group_commit(
    p_conversation_id uuid,
    p_group_id text,
    p_epoch bigint,
    p_commit text,
    p_commit_hash text,
    p_welcome text,
    p_sender_device_id text,
    p_key_packages text[] default '{}'
)
returns table (
    receipt_id uuid,
    group_id text,
    epoch bigint,
    commit_hash text,
    accepted_at timestamptz
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    current_group text;
    current_leaf_count integer;
    existing public.mls_group_commit_events;
    updated integer;
    package text;
    claimed_device_id text;
    recipient_device_ids text[] := '{}';
    decoded_commit bytea;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_group_id is null or p_group_id = '' or char_length(p_group_id) > 512
       or p_epoch is null or p_epoch < 1
       or p_commit is null or p_commit = ''
       or p_commit_hash is null or p_commit_hash !~ '^[0-9a-fA-F]{64}$'
       or p_welcome is null or p_welcome = ''
       or p_sender_device_id is null
       or p_sender_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
       or coalesce(array_length(p_key_packages, 1), 0) > 64
    then
        raise exception 'invalid_mls_commit' using errcode = 'EM016';
    end if;
    if char_length(p_commit) > 6000000 or char_length(p_welcome) > 6000000 then
        raise exception 'invalid_mls_commit' using errcode = 'EM016';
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
    if not exists (
        select 1 from public.mls_devices d
        where d.user_id = me
          and d.device_id = p_sender_device_id
          and d.lifecycle = 'active'
    ) then
        raise exception 'device_not_active' using errcode = 'EE025';
    end if;
    select g.group_id, g.leaf_count into current_group, current_leaf_count
      from public.mls_conversation_groups as g
     where g.conversation_id = p_conversation_id
     for update;
    if current_group is null or current_group <> p_group_id then
        raise exception 'wrong_mls_group' using errcode = 'EM017';
    end if;

    -- The client uses standard base64 for this RPC. The native hash is over the exact decoded
    -- commit bytes, and the DS recomputes it rather than trusting a caller-provided digest.
    begin
        decoded_commit := decode(p_commit, 'base64');
    exception when others then
        raise exception 'invalid_mls_commit' using errcode = 'EM016';
    end;
    if encode(sha256(decoded_commit), 'hex') <> lower(p_commit_hash) then
        raise exception 'mls_commit_hash_mismatch' using errcode = 'EM018';
    end if;

    select * into existing
      from public.mls_group_commit_events e
     where e.conversation_id = p_conversation_id
       and e.group_id = p_group_id
       and e.epoch = p_epoch
     for update;
    if existing.id is not null then
        if existing.commit_hash <> lower(p_commit_hash)
           or existing.commit <> p_commit
           or existing.welcome <> p_welcome
           or existing.sender_user_id <> me
           or existing.sender_device_id <> p_sender_device_id
           or existing.key_packages <> coalesce(p_key_packages, '{}')
        then
            raise exception 'mls_commit_conflict' using errcode = 'EM019';
        end if;
        return query select existing.id, existing.group_id, existing.epoch, existing.commit_hash, existing.accepted_at;
        return;
    end if;

    -- A commit is ordered by the DS epoch cursor. No client can skip an epoch or overwrite the
    -- accepted event at the same cursor. The exact KeyPackages are consumed in this same DB
    -- transaction, so a package cannot be used by two accepted commits.
    if p_epoch <> coalesce((
        select max(e.epoch) + 1 from public.mls_group_commit_events as e
        where e.conversation_id = p_conversation_id and e.group_id = p_group_id
    ), 1) then
        raise exception 'mls_epoch_conflict' using errcode = 'EM020';
    end if;
    if coalesce(current_leaf_count, 0) + coalesce(array_length(p_key_packages, 1), 0) > 150 then
        raise exception 'mls_group_leaf_limit' using errcode = 'EM024';
    end if;

    if p_key_packages is not null then
        foreach package in array p_key_packages loop
            if package is null or package = '' or char_length(package) > 400000 then
                raise exception 'invalid_mls_commit' using errcode = 'EM016';
            end if;
            update public.mls_key_packages p
               set claimed_at = now()
             where p.device_id <> p_sender_device_id
               and p.key_package = package
               and p.claimed_at is null
               and exists (
                   select 1 from public.conversation_participants cp
                   where cp.conversation_id = p_conversation_id and cp.user_id = p.user_id
               )
               and exists (
                   select 1 from public.mls_devices d
                   where d.user_id = p.user_id
                     and d.device_id = p.device_id
                     and d.key_version = p.key_version
                     and d.lifecycle = 'active'
               )
            returning p.device_id into claimed_device_id;
            get diagnostics updated = row_count;
            if updated <> 1 then
                raise exception 'key_package_unavailable' using errcode = 'EE024';
            end if;
            recipient_device_ids := array_append(recipient_device_ids, claimed_device_id);
        end loop;
    end if;

    insert into public.mls_group_commit_events (
        conversation_id, group_id, epoch, commit, commit_hash, welcome,
        sender_user_id, sender_device_id, key_packages, recipient_device_ids
    ) values (
        p_conversation_id, p_group_id, p_epoch, p_commit, lower(p_commit_hash), p_welcome,
        me, p_sender_device_id, coalesce(p_key_packages, '{}'), recipient_device_ids
    )
    returning id, mls_group_commit_events.group_id, mls_group_commit_events.epoch,
              mls_group_commit_events.commit_hash, mls_group_commit_events.accepted_at
    into receipt_id, group_id, epoch, commit_hash, accepted_at;
    update public.mls_conversation_groups
       set leaf_count = leaf_count + coalesce(array_length(p_key_packages, 1), 0)
     where conversation_id = p_conversation_id;
    return next;
end;
$$;

comment on function public.accept_mls_group_commit(uuid, text, bigint, text, text, text, text, text[]) is
    'Orders one exact public MLS membership commit, consumes its peer KeyPackages atomically, and returns the receipt that authorizes native merge.';
revoke all on function public.accept_mls_group_commit(uuid, text, bigint, text, text, text, text, text[]) from public, anon;
grant execute on function public.accept_mls_group_commit(uuid, text, bigint, text, text, text, text, text[]) to authenticated;

create or replace function public.get_mls_group_commit_events(
    p_conversation_id uuid,
    p_after_epoch bigint default 0
)
returns table (
    receipt_id uuid,
    group_id text,
    epoch bigint,
    commit text,
    commit_hash text,
    welcome text,
    sender_user_id uuid,
    sender_device_id text,
    recipient_device_ids text[],
    accepted_at timestamptz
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
    select e.id, e.group_id, e.epoch, e.commit, e.commit_hash, e.welcome,
           e.sender_user_id, e.sender_device_id, e.recipient_device_ids, e.accepted_at
      from public.mls_group_commit_events e
     where e.conversation_id = p_conversation_id
       and e.epoch > greatest(coalesce(p_after_epoch, 0), 0)
     order by e.epoch asc;
end;
$$;

comment on function public.get_mls_group_commit_events(uuid, bigint) is
    'Returns ordered public MLS commit/Welcome envelopes for a participant. The recipient must verify the receipt and group binding before native join.';
revoke all on function public.get_mls_group_commit_events(uuid, bigint) from public, anon;
grant execute on function public.get_mls_group_commit_events(uuid, bigint) to authenticated;

notify pgrst, 'reload schema';
