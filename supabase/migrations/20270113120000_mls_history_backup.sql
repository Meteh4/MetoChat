-- Owner-scoped encrypted MLS *history*, not an MLS session or the legacy key_backups bundle.
-- The 256-bit archive key is created on a client and never sent here. A Keychain/OS failure
-- is not permission to downgrade to plaintext or to create a new key over an existing archive.
create table public.mls_history_backup_sets (
    owner_id uuid primary key references public.profiles(id) on delete cascade,
    key_id text not null check (key_id ~ '^[0-9a-f]{64}$'),
    created_at timestamptz not null default now()
);

create table public.mls_history_backup_records (
    owner_id uuid not null references public.mls_history_backup_sets(owner_id) on delete cascade,
    conversation_id uuid not null,
    message_id uuid not null,
    sent_at timestamptz not null,
    nonce text not null check (nonce ~ '^[A-Za-z0-9_-]{16}$'),
    ciphertext text not null check (
        length(ciphertext) between 22 and 524288 and ciphertext ~ '^[A-Za-z0-9_-]+$'
    ),
    created_at timestamptz not null default now(),
    primary key (owner_id, conversation_id, message_id)
);
create index mls_history_backup_records_page
    on public.mls_history_backup_records(owner_id, conversation_id, sent_at desc, message_id desc);

-- A local hide may arrive after the original backup. Do not let an old, still-readable
-- installation resurrect that record when it next performs a full-history backfill.
create table public.mls_history_backup_deleted (
    owner_id uuid not null references public.mls_history_backup_sets(owner_id) on delete cascade,
    conversation_id uuid not null,
    message_id uuid not null,
    primary key (owner_id, conversation_id, message_id)
);

-- A client-signed inventory is published ONLY after the entire upload. Reads of a partial
-- archive or a server-omitted mutation must never render the pre-edit/retraction content.
-- An older complete inventory can still be replayed by a malicious relay without an
-- independently synchronised freshness checkpoint; that is a release blocker in ADR 0059.
create table public.mls_history_backup_manifests (
    owner_id uuid not null references public.mls_history_backup_sets(owner_id) on delete cascade,
    conversation_id uuid not null,
    manifest_id uuid not null,
    record_count integer not null check (record_count between 1 and 3000),
    nonce text not null check (nonce ~ '^[A-Za-z0-9_-]{16}$'),
    ciphertext text not null check (length(ciphertext) between 22 and 349548 and
        ciphertext ~ '^[A-Za-z0-9_-]+$'),
    created_at timestamptz not null default now(),
    primary key (owner_id, conversation_id)
);

comment on table public.mls_history_backup_records is
    'Opaque AEAD-sealed copies of already opened, completed native MLS history; not a device signer, MLS ratchet or a source of send permission.';

-- No direct table access, including via PostgREST. SECURITY DEFINER functions below derive
-- owner from auth.uid(), check a real non-revoked registered MLS device/session, and bound pages.
alter table public.mls_history_backup_sets enable row level security;
alter table public.mls_history_backup_records enable row level security;
alter table public.mls_history_backup_deleted enable row level security;
alter table public.mls_history_backup_manifests enable row level security;
revoke all on public.mls_history_backup_sets, public.mls_history_backup_records,
    public.mls_history_backup_deleted, public.mls_history_backup_manifests
    from public, anon, authenticated;

create function public.require_mls_history_backup_device(p_device_id text)
returns uuid language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    current_session uuid := public.require_auth_session();
begin
    if me is null or p_device_id is null or length(p_device_id) not between 8 and 128 then
        raise exception 'mls_backup_device_required' using errcode = 'MB001';
    end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_device_id and d.revoked_at is null
      and ds.auth_session_id = current_session and ds.revoked_at is null
    for share of d, ds, a;
    if not found then
        raise exception 'mls_backup_device_required' using errcode = 'MB001';
    end if;
    return me;
end;
$$;
revoke execute on function public.require_mls_history_backup_device(text)
    from public, anon, authenticated;

create function public.get_mls_history_backup_key_id(p_device_id text)
returns text language plpgsql security definer set search_path = '' as $$
declare
    me uuid := public.require_mls_history_backup_device(p_device_id);
    result text;
begin
    select s.key_id into result from public.mls_history_backup_sets s where s.owner_id = me;
    return result;
end;
$$;

create function public.put_mls_history_backup_record(
    p_device_id text, p_conversation_id uuid, p_message_id uuid, p_sent_at timestamptz,
    p_key_id text, p_nonce text, p_ciphertext text
)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := public.require_mls_history_backup_device(p_device_id);
    existing_key text;
    existing_record public.mls_history_backup_records%rowtype;
begin
    if p_conversation_id is null or p_message_id is null or p_sent_at is null or
       p_sent_at > now() + interval '1 day' or p_key_id is null or
       p_key_id !~ '^[0-9a-f]{64}$' or p_nonce is null or
       p_nonce !~ '^[A-Za-z0-9_-]{16}$' or p_ciphertext is null or
       length(p_ciphertext) not between 22 and 524288 or
       p_ciphertext !~ '^[A-Za-z0-9_-]+$' or
       not exists (select 1 from public.conversation_participants cp
           where cp.conversation_id = p_conversation_id and cp.user_id = me) then
        raise exception 'invalid_mls_history_backup' using errcode = 'MB002';
    end if;
    -- First writer chooses one immutable random-key identifier. No RPC can replace it.
    insert into public.mls_history_backup_sets(owner_id, key_id) values (me, p_key_id)
    on conflict (owner_id) do nothing;
    select s.key_id into existing_key from public.mls_history_backup_sets s
    where s.owner_id = me for share;
    if existing_key is distinct from p_key_id then
        raise exception 'mls_history_backup_key_mismatch' using errcode = 'MB003';
    end if;
    if exists (select 1 from public.mls_history_backup_deleted d
        where d.owner_id = me and d.conversation_id = p_conversation_id
          and d.message_id = p_message_id) then
        raise exception 'mls_history_backup_record_deleted' using errcode = 'MB007';
    end if;
    insert into public.mls_history_backup_records(
        owner_id, conversation_id, message_id, sent_at, nonce, ciphertext
    ) values (me, p_conversation_id, p_message_id, p_sent_at, p_nonce, p_ciphertext)
    on conflict (owner_id, conversation_id, message_id) do nothing;
    if not found then
        select * into existing_record from public.mls_history_backup_records r
        where r.owner_id = me and r.conversation_id = p_conversation_id
          and r.message_id = p_message_id;
        if existing_record.sent_at is distinct from p_sent_at or
           existing_record.nonce is distinct from p_nonce or
           existing_record.ciphertext is distinct from p_ciphertext then
            -- A lost reply must be retried with the original *sealed bytes*, not a new nonce.
            raise exception 'mls_history_backup_record_conflict' using errcode = 'MB004';
        end if;
    end if;
    return true;
end;
$$;

create function public.get_mls_history_backup_records(
    p_device_id text, p_conversation_id uuid, p_before_sent_at timestamptz default null,
    p_before_id uuid default null, p_limit integer default 100
)
returns table(message_id uuid, sent_at timestamptz, nonce text, ciphertext text)
language plpgsql security definer set search_path = '' as $$
declare me uuid := public.require_mls_history_backup_device(p_device_id);
begin
    if p_conversation_id is null or p_limit is null or p_limit not between 1 and 100 or
       (p_before_sent_at is null) <> (p_before_id is null) then
        raise exception 'invalid_mls_history_backup_page' using errcode = 'MB005';
    end if;
    return query select r.message_id, r.sent_at, r.nonce, r.ciphertext
    from public.mls_history_backup_records r
    where r.owner_id = me and r.conversation_id = p_conversation_id
      and (p_before_sent_at is null or (r.sent_at, r.message_id) <
          (p_before_sent_at, p_before_id))
    order by r.sent_at desc, r.message_id desc limit p_limit;
end;
$$;

-- Bounded exact readback permits a sender to confirm a lost upload reply without
-- re-encrypting the same message under a new nonce or downloading a whole archive.
create function public.get_mls_history_backup_records_for_ids(
    p_device_id text, p_conversation_id uuid, p_message_ids uuid[]
)
returns table(message_id uuid, sent_at timestamptz, nonce text, ciphertext text)
language plpgsql security definer set search_path = '' as $$
declare me uuid := public.require_mls_history_backup_device(p_device_id);
begin
    if p_conversation_id is null or p_message_ids is null or
       cardinality(p_message_ids) not between 1 and 100 or array_position(p_message_ids, null) is not null then
        raise exception 'invalid_mls_history_backup_ids' using errcode = 'MB008';
    end if;
    return query select r.message_id, r.sent_at, r.nonce, r.ciphertext
    from public.mls_history_backup_records r
    where r.owner_id = me and r.conversation_id = p_conversation_id
      and r.message_id = any(p_message_ids);
end;
$$;

-- Only the device owner can remove an already archived, locally hidden/deleted message.
-- Local deletion must also be persisted independently for retries while offline.
create function public.delete_mls_history_backup_records(
    p_device_id text, p_conversation_id uuid, p_message_ids uuid[]
)
returns integer language plpgsql security definer set search_path = '' as $$
declare me uuid := public.require_mls_history_backup_device(p_device_id);
declare removed integer;
begin
    if p_conversation_id is null or p_message_ids is null or
       cardinality(p_message_ids) not between 1 and 100 or array_position(p_message_ids, null) is not null then
        raise exception 'invalid_mls_history_backup_delete' using errcode = 'MB006';
    end if;
    -- Lock against a simultaneous writer's SHARE lock before checking/inserting tombstones.
    perform 1 from public.mls_history_backup_sets s where s.owner_id = me for update;
    if not found then return 0; end if;
    insert into public.mls_history_backup_deleted(owner_id, conversation_id, message_id)
    select me, p_conversation_id, id from unnest(p_message_ids) id
    on conflict do nothing;
    delete from public.mls_history_backup_records r
    where r.owner_id = me and r.conversation_id = p_conversation_id
      and r.message_id = any(p_message_ids);
    get diagnostics removed = row_count;
    return removed;
end;
$$;

-- The manifest commits an AEAD-authenticated inventory, not a public plaintext index. A
-- caller must recheck every sealed row against it before rendering anything.
create function public.get_mls_history_backup_manifest(p_device_id text, p_conversation_id uuid)
returns table(manifest_id uuid, record_count integer, nonce text, ciphertext text)
language plpgsql security definer set search_path = '' as $$
declare me uuid := public.require_mls_history_backup_device(p_device_id);
begin
    if p_conversation_id is null then
        raise exception 'invalid_mls_history_backup_manifest' using errcode = 'MB009';
    end if;
    return query select m.manifest_id, m.record_count, m.nonce, m.ciphertext
    from public.mls_history_backup_manifests m
    where m.owner_id = me and m.conversation_id = p_conversation_id;
end;
$$;

create function public.put_mls_history_backup_manifest(
    p_device_id text, p_conversation_id uuid, p_previous_manifest_id uuid,
    p_manifest_id uuid, p_record_count integer, p_nonce text, p_ciphertext text
)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := public.require_mls_history_backup_device(p_device_id);
    current_manifest public.mls_history_backup_manifests%rowtype;
begin
    if p_conversation_id is null or p_manifest_id is null or
       p_record_count is null or p_record_count not between 1 and 3000 or
       p_nonce is null or p_nonce !~ '^[A-Za-z0-9_-]{16}$' or
       p_ciphertext is null or length(p_ciphertext) not between 22 and 349548 or
       p_ciphertext !~ '^[A-Za-z0-9_-]+$' or
       not exists (select 1 from public.conversation_participants cp
           where cp.conversation_id = p_conversation_id and cp.user_id = me) then
        raise exception 'invalid_mls_history_backup_manifest' using errcode = 'MB009';
    end if;
    -- Serialize record additions and tombstones against a committed inventory. A write that
    -- loses its response can retry with the SAME manifest ID and sealed bytes.
    perform 1 from public.mls_history_backup_sets s where s.owner_id = me for update;
    if not found then
        raise exception 'mls_history_backup_key_missing' using errcode = 'MB003';
    end if;
    if (select count(*) from public.mls_history_backup_records r
        where r.owner_id = me and r.conversation_id = p_conversation_id) != p_record_count then
        raise exception 'mls_history_backup_incomplete' using errcode = 'MB010';
    end if;
    select * into current_manifest from public.mls_history_backup_manifests m
    where m.owner_id = me and m.conversation_id = p_conversation_id for update;
    if not found then
        if p_previous_manifest_id is not null then
            raise exception 'mls_history_backup_manifest_changed' using errcode = 'MB011';
        end if;
        insert into public.mls_history_backup_manifests(
            owner_id, conversation_id, manifest_id, record_count, nonce, ciphertext
        ) values (me, p_conversation_id, p_manifest_id, p_record_count, p_nonce, p_ciphertext);
    elsif current_manifest.manifest_id is distinct from p_previous_manifest_id then
        raise exception 'mls_history_backup_manifest_changed' using errcode = 'MB011';
    elsif current_manifest.manifest_id = p_manifest_id then
        if current_manifest.record_count != p_record_count or
           current_manifest.nonce != p_nonce or current_manifest.ciphertext != p_ciphertext then
            raise exception 'mls_history_backup_manifest_conflict' using errcode = 'MB011';
        end if;
    else
        update public.mls_history_backup_manifests m
        set manifest_id = p_manifest_id, record_count = p_record_count,
            nonce = p_nonce, ciphertext = p_ciphertext, created_at = now()
        where m.owner_id = me and m.conversation_id = p_conversation_id;
    end if;
    return true;
end;
$$;

revoke execute on function public.get_mls_history_backup_key_id(text) from public, anon;
revoke execute on function public.put_mls_history_backup_record(
    text, uuid, uuid, timestamptz, text, text, text
) from public, anon;
revoke execute on function public.get_mls_history_backup_records(
    text, uuid, timestamptz, uuid, integer
) from public, anon;
revoke execute on function public.get_mls_history_backup_records_for_ids(text, uuid, uuid[])
    from public, anon;
revoke execute on function public.delete_mls_history_backup_records(text, uuid, uuid[])
    from public, anon;
revoke execute on function public.get_mls_history_backup_manifest(text, uuid)
    from public, anon;
revoke execute on function public.put_mls_history_backup_manifest(
    text, uuid, uuid, uuid, integer, text, text
) from public, anon;
grant execute on function public.get_mls_history_backup_key_id(text) to authenticated;
grant execute on function public.put_mls_history_backup_record(
    text, uuid, uuid, timestamptz, text, text, text
) to authenticated;
grant execute on function public.get_mls_history_backup_records(
    text, uuid, timestamptz, uuid, integer
) to authenticated;
grant execute on function public.get_mls_history_backup_records_for_ids(text, uuid, uuid[])
    to authenticated;
grant execute on function public.delete_mls_history_backup_records(text, uuid, uuid[])
    to authenticated;
grant execute on function public.get_mls_history_backup_manifest(text, uuid)
    to authenticated;
grant execute on function public.put_mls_history_backup_manifest(
    text, uuid, uuid, uuid, integer, text, text
) to authenticated;

notify pgrst, 'reload schema';
