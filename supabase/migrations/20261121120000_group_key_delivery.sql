-- Group sender-key distribution foundation (ADR 0057). This does NOT turn on group E2EE.
-- No client currently invokes these RPCs. Do not enable encrypted-group messaging until message
-- acceptance, pinned-key refresh, secure local key storage and rollout are implemented.
-- A membership token prevents someone who leaves and rejoins from fetching old key envelopes.
-- RPC codes: EG011 stale_group_epoch, EG012 group_key_already_published. Client error mapping
-- and safe retry behavior are prerequisites for activating these RPCs.

alter table public.conversation_participants
    add column group_key_membership_token uuid not null default gen_random_uuid();

create table public.group_key_deliveries (
    group_id uuid not null references public.conversations(id) on delete cascade,
    epoch integer not null check (epoch > 0),
    sender_id uuid not null references public.profiles(id) on delete cascade,
    recipient_id uuid not null references public.profiles(id) on delete cascade,
    recipient_membership_token uuid not null,
    ciphertext text not null check (char_length(ciphertext) between 1 and 65536),
    nonce text not null check (char_length(nonce) between 1 and 256),
    sender_key_id text not null check (char_length(sender_key_id) between 1 and 256),
    created_at timestamptz not null default now(),
    primary key (group_id, epoch, sender_id, recipient_id)
);

alter table public.group_key_deliveries enable row level security;
revoke all on public.group_key_deliveries from public, anon, authenticated;

-- Membership writers and publication lock the same conversation row. Each actual membership
-- change advances the epoch in the membership transaction; a rollback rolls the increment back.
-- Role changes do not change recipients. Re-adds receive a fresh membership token automatically.
create function public.bump_group_key_epoch_on_membership_change()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if tg_op = 'DELETE' then
        update public.conversations c set group_sender_key_version = c.group_sender_key_version + 1
        where c.id = old.conversation_id and c.kind = 'group';
        return old;
    elsif tg_op = 'INSERT' then
        update public.conversations c set group_sender_key_version = c.group_sender_key_version + 1
        where c.id = new.conversation_id and c.kind = 'group';
        return new;
    end if;
    if old.conversation_id is distinct from new.conversation_id or old.user_id is distinct from new.user_id then
        update public.conversations c set group_sender_key_version = c.group_sender_key_version + 1
        where c.id = old.conversation_id and c.kind = 'group';
        if old.conversation_id is distinct from new.conversation_id then
            update public.conversations c set group_sender_key_version = c.group_sender_key_version + 1
            where c.id = new.conversation_id and c.kind = 'group';
        end if;
        -- Updating an account in place must also sever access to its predecessor's deliveries.
        new.group_key_membership_token := gen_random_uuid();
    end if;
    return new;
end;
$$;
revoke execute on function public.bump_group_key_epoch_on_membership_change() from public, anon, authenticated;

-- AFTER INSERT does not rotate on an INSERT ... ON CONFLICT DO NOTHING. BEFORE UPDATE lets
-- the trigger replace the token when a participant identity is changed in place.
create trigger group_key_epoch_membership_change
after insert or delete on public.conversation_participants
for each row execute function public.bump_group_key_epoch_on_membership_change();
create trigger group_key_epoch_membership_identity_change
before update of conversation_id, user_id on public.conversation_participants
for each row execute function public.bump_group_key_epoch_on_membership_change();

-- A changed recipient identity must invalidate the current epoch before the device-key write
-- commits. Inserting or removing a device always rotates. Re-publishing the same key rotates
-- only if that account has other distinct keys whose directory ordering could change. This is
-- conservative for legacy multiple identities and must be load-tested before production rollout.
create function public.bump_group_key_epoch_on_device_key_change()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    affected_group uuid;
    old_user uuid;
    new_user uuid;
    rotate boolean := false;
begin
    if tg_op = 'INSERT' then
        new_user := new.user_id;
        rotate := true;
    elsif tg_op = 'DELETE' then
        old_user := old.user_id;
        rotate := true;
    else
        old_user := old.user_id;
        new_user := new.user_id;
        rotate := old.user_id is distinct from new.user_id or old.public_key is distinct from new.public_key;
        if not rotate and old.created_at is distinct from new.created_at then
            select exists (select 1 from public.device_keys dk
                where dk.user_id = new.user_id and dk.id <> new.id and dk.public_key <> new.public_key) into rotate;
        end if;
    end if;
    if rotate then
        -- Stable ordering reduces deadlocks for users who belong to several groups.
        for affected_group in
            select c.id from public.conversations c
            where c.kind = 'group' and exists (
                select 1 from public.conversation_participants cp
                where cp.conversation_id = c.id and (cp.user_id = old_user or cp.user_id = new_user)
            ) order by c.id for update of c
        loop
            update public.conversations set group_sender_key_version = group_sender_key_version + 1 where id = affected_group;
        end loop;
    end if;
    if tg_op = 'DELETE' then return old; else return new; end if;
end;
$$;
revoke execute on function public.bump_group_key_epoch_on_device_key_change() from public, anon, authenticated;
create trigger group_key_epoch_device_key_change
after insert or delete or update of user_id, public_key, created_at on public.device_keys
for each row execute function public.bump_group_key_epoch_on_device_key_change();

-- A snapshot is a routing aid, not proof against an equivocating server. Clients must pin every
-- key and check the epoch again when publishing. Missing keys are returned as null, not omitted.
create function public.get_group_key_snapshot(p_group_id uuid)
returns table (epoch integer, member_id uuid, public_key text)
language sql stable security definer set search_path = '' as $$
    select c.group_sender_key_version, member.user_id,
           (select dk.public_key from public.device_keys dk
            where dk.user_id = member.user_id order by dk.created_at desc, dk.id desc limit 1)
    from public.conversations c
    join public.conversation_participants caller on caller.conversation_id = c.id and caller.user_id = auth.uid()
    join public.conversation_participants member on member.conversation_id = c.id
    where c.id = p_group_id and c.kind = 'group'
    order by member.user_id;
$$;

-- The entire batch is atomic, exactly covers the current membership, and cannot be replaced by
-- a later different key for the same (group, epoch, sender). A retry must reuse the exact same
-- envelopes, persisted locally before the first attempt. The sender must include its own delivery.
create function public.publish_group_key_deliveries(p_group_id uuid, p_epoch integer, p_deliveries jsonb)
returns void language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    current_epoch integer;
    member_count integer;
    delivery_count integer;
begin
    if me is null then raise exception 'not_authenticated' using errcode = 'EG401'; end if;
    select c.group_sender_key_version into current_epoch from public.conversations c
    where c.id = p_group_id and c.kind = 'group' for update;
    if current_epoch is null or not exists (
        select 1 from public.conversation_participants cp where cp.conversation_id = p_group_id and cp.user_id = me
    ) then raise exception 'conversation_not_found' using errcode = 'EG007'; end if;
    if p_epoch is null or p_epoch <> current_epoch then raise exception 'stale_group_epoch' using errcode = 'EG011'; end if;
    if p_deliveries is null or jsonb_typeof(p_deliveries) <> 'array' then
        raise exception 'invalid_group_delivery' using errcode = 'EG008';
    end if;
    delivery_count := jsonb_array_length(p_deliveries);
    select count(*) into member_count from public.conversation_participants cp where cp.conversation_id = p_group_id;
    if delivery_count < 1 or delivery_count > 100 or delivery_count <> member_count then
        raise exception 'invalid_group_delivery' using errcode = 'EG008';
    end if;
    if exists (
        select 1 from jsonb_array_elements(p_deliveries) entry(value)
        where jsonb_typeof(entry.value) <> 'object'
           or coalesce(jsonb_typeof(entry.value -> 'recipient_id'), '') <> 'string'
           or coalesce(jsonb_typeof(entry.value -> 'ciphertext'), '') <> 'string'
           or coalesce(jsonb_typeof(entry.value -> 'nonce'), '') <> 'string'
           or coalesce(jsonb_typeof(entry.value -> 'sender_key_id'), '') <> 'string'
           or (entry.value ->> 'recipient_id') !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
           or char_length(entry.value ->> 'ciphertext') not between 1 and 65536
           or char_length(entry.value ->> 'nonce') not between 1 and 256
           or char_length(entry.value ->> 'sender_key_id') not between 1 and 256
    ) then raise exception 'invalid_group_delivery' using errcode = 'EG008'; end if;
    if (select count(distinct (entry.value ->> 'recipient_id')::uuid) from jsonb_array_elements(p_deliveries) entry(value)) <> delivery_count
       or exists (
           select 1 from jsonb_array_elements(p_deliveries) entry(value)
           where not exists (select 1 from public.conversation_participants cp
               where cp.conversation_id = p_group_id and cp.user_id = (entry.value ->> 'recipient_id')::uuid)
       ) then raise exception 'invalid_group_delivery' using errcode = 'EG008'; end if;

    if exists (select 1 from public.group_key_deliveries d where d.group_id = p_group_id and d.epoch = p_epoch and d.sender_id = me) then
        if exists (
            with requested as (
                select (e.value ->> 'recipient_id')::uuid as recipient_id, cp.group_key_membership_token as token,
                       e.value ->> 'ciphertext' as ciphertext, e.value ->> 'nonce' as nonce, e.value ->> 'sender_key_id' as sender_key_id
                from jsonb_array_elements(p_deliveries) e(value)
                join public.conversation_participants cp on cp.conversation_id = p_group_id and cp.user_id = (e.value ->> 'recipient_id')::uuid
            ), saved as (
                select d.recipient_id, d.recipient_membership_token as token, d.ciphertext, d.nonce, d.sender_key_id
                from public.group_key_deliveries d where d.group_id = p_group_id and d.epoch = p_epoch and d.sender_id = me
            )
            select 1 from ((select * from requested except select * from saved)
                       union all (select * from saved except select * from requested)) mismatch
        ) then raise exception 'group_key_already_published' using errcode = 'EG012'; end if;
        return;
    end if;
    insert into public.group_key_deliveries(group_id, epoch, sender_id, recipient_id, recipient_membership_token, ciphertext, nonce, sender_key_id)
    select p_group_id, p_epoch, me, cp.user_id, cp.group_key_membership_token,
           e.value ->> 'ciphertext', e.value ->> 'nonce', e.value ->> 'sender_key_id'
    from jsonb_array_elements(p_deliveries) e(value)
    join public.conversation_participants cp on cp.conversation_id = p_group_id and cp.user_id = (e.value ->> 'recipient_id')::uuid;
end;
$$;

-- Only the intended current membership can retrieve its ciphertext. Old epochs remain readable
-- for continuous members, including after the original sender leaves; removed/rejoined users
-- cannot retrieve previous membership's deliveries even when their account ID is the same.
create function public.get_group_key_deliveries(p_group_id uuid, p_epoch integer)
returns table (sender_id uuid, ciphertext text, nonce text, sender_key_id text)
language sql stable security definer set search_path = '' as $$
    select d.sender_id, d.ciphertext, d.nonce, d.sender_key_id
    from public.group_key_deliveries d
    join public.conversation_participants cp on cp.conversation_id = d.group_id
        and cp.user_id = auth.uid() and cp.group_key_membership_token = d.recipient_membership_token
    join public.conversations c on c.id = d.group_id and c.kind = 'group'
    where d.group_id = p_group_id and d.epoch = p_epoch and d.recipient_id = auth.uid();
$$;

revoke execute on function public.get_group_key_snapshot(uuid) from public, anon;
revoke execute on function public.publish_group_key_deliveries(uuid, integer, jsonb) from public, anon;
revoke execute on function public.get_group_key_deliveries(uuid, integer) from public, anon;
grant execute on function public.get_group_key_snapshot(uuid) to authenticated;
grant execute on function public.publish_group_key_deliveries(uuid, integer, jsonb) to authenticated;
grant execute on function public.get_group_key_deliveries(uuid, integer) to authenticated;
notify pgrst, 'reload schema';
