-- The application receiver must advance its MLS ratchet in *commit* order, not by the
-- newest-first timeline. A PostgreSQL transaction's now() timestamp is fixed at transaction
-- start: a writer that began first but waited for the conversation lock can commit later with
-- an EARLIER created_at. Equal timestamps and random UUIDs also cannot order sender generations.
-- Both cases would make a (created_at,id) receive cursor permanently skip a delayed wire.
--
-- send_mls_application_message locks the conversation row BEFORE its insert, and holds that
-- lock until commit. Allocate a sequence after that lock: later inserts to the SAME conversation
-- cannot commit ahead of earlier ones. The sequence is global, so gaps between conversations
-- (and rolled-back attempts) are normal; cursors compare >, never +1. Privileged writers must
-- use the same per-conversation lock; no client has direct INSERT privilege on this table.
-- Existing pre-release rows, if any, get an order on migration; no production MLS send path
-- has been activated yet. Do not deploy this atop a live native receive cursor without a rebase.
alter table public.mls_application_messages
    add column delivery_order bigint generated always as identity;
create unique index mls_application_messages_delivery_idx
    on public.mls_application_messages(conversation_id, delivery_order);

-- joined_at also uses transaction-start time, so it is NOT a safe MLS history boundary.
-- Serialize a participant's insertion with send_mls_application_message on the same conversation
-- lock; a newly joined (or re-joined) account sees only sends that committed AFTER it joined.
-- Existing pre-release participants retain 0 so the migration doesn't hide their history.
alter table public.conversation_participants
    add column mls_join_delivery_order bigint not null default 0
        check (mls_join_delivery_order >= 0);
create function public.record_mls_join_delivery_order()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    perform 1 from public.conversations c where c.id = new.conversation_id for update;
    select coalesce(max(m.delivery_order), 0) into new.mls_join_delivery_order
    from public.mls_application_messages m where m.conversation_id = new.conversation_id;
    return new;
end;
$$;
create trigger conversation_participants_mls_join_order
    before insert on public.conversation_participants
    for each row execute function public.record_mls_join_delivery_order();
revoke execute on function public.record_mls_join_delivery_order() from public, anon, authenticated;
create function public.prevent_mls_join_order_change()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if new.mls_join_delivery_order is distinct from old.mls_join_delivery_order then
        raise exception 'mls_join_order_immutable' using errcode = 'ML029';
    end if;
    return new;
end;
$$;
create trigger conversation_participants_mls_join_order_immutable
    before update of mls_join_delivery_order on public.conversation_participants
    for each row execute function public.prevent_mls_join_order_change();
revoke execute on function public.prevent_mls_join_order_change() from public, anon, authenticated;

-- Keep the older newest-first, opaque history RPC membership-safe for backwards compatibility.
-- Timestamp/UUID are still valid *display pagination* keys, NOT a ratchet receive cursor.
create or replace function public.get_mls_application_messages(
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
    where m.conversation_id = p_conversation_id
      and m.delivery_order > cp.mls_join_delivery_order and (
        p_before_created_at is null or
        (m.created_at, m.id) < (p_before_created_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
    )
    order by m.created_at desc, m.id desc
    limit least(greatest(coalesce(p_limit, 50), 1), 100);
end;
$$;

-- This is an opaque wire feed, not plaintext or proof that the claimed sender authored a wire.
-- The native store advances the sequence only with an authenticated, atomic receive commit.
create function public.get_mls_application_messages_after(
    p_conversation_id uuid,
    p_after_delivery_order bigint default null,
    p_limit integer default 50
)
returns setof public.mls_application_messages
language plpgsql security definer set search_path = '' as $$
begin
    perform public.require_auth_session();
    if (p_after_delivery_order is not null and p_after_delivery_order < 1) or
        p_limit is null or p_limit not between 1 and 100
    then
        raise exception 'invalid_mls_cursor' using errcode = 'ML028';
    end if;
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
    where m.conversation_id = p_conversation_id
      and m.delivery_order > cp.mls_join_delivery_order
      and (p_after_delivery_order is null or m.delivery_order > p_after_delivery_order)
    order by m.delivery_order asc
    limit p_limit;
end;
$$;
revoke execute on function public.get_mls_application_messages_after(uuid, bigint, integer)
    from public, anon, authenticated;
grant execute on function public.get_mls_application_messages_after(uuid, bigint, integer)
    to authenticated;

comment on function public.get_mls_application_messages_after(uuid, bigint, integer) is
    'Oldest committed authenticated-participant opaque MLS feed. Advance the delivery-order cursor atomically with native MLS ratchet and protected history only after authenticating each wire.';
notify pgrst, 'reload schema';
