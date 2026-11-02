-- A direct native MLS chat has no legacy timestamp-based read receipt. Return the other
-- CURRENT participant's committed delivery-order read cursor and post-join boundary only
-- when the caller is a CURRENT member of a protected, exactly two-person direct chat.
-- This is relay read metadata, not an independent identity attestation or a send permit.
create function public.get_my_mls_direct_peer_read_cursors(p_conversation_ids uuid[])
returns table (
    conversation_id uuid, peer_id uuid,
    read_delivery_order bigint, join_delivery_order bigint
)
language plpgsql stable security definer set search_path = '' as $$
begin
    perform public.require_auth_session();
    if p_conversation_ids is null or
        coalesce(pg_catalog.cardinality(p_conversation_ids), 0) not between 1 and 100 or
        pg_catalog.array_position(p_conversation_ids, null) is not null or
        (select count(distinct item.id) from pg_catalog.unnest(p_conversation_ids) as item(id))
            <> pg_catalog.cardinality(p_conversation_ids)
    then
        raise exception 'invalid_mls_direct_read_cursor_batch' using errcode = '22023';
    end if;
    return query
    select c.id, peer.user_id, peer.mls_read_delivery_order, peer.mls_join_delivery_order
    from pg_catalog.unnest(p_conversation_ids) as requested(id)
    join public.conversations c on c.id = requested.id and c.kind = 'direct'
        and (c.mls_from_creation or exists (
            select 1 from public.mls_conversation_sessions session
            where session.conversation_id = c.id
        ))
    join public.conversation_participants viewer
        on viewer.conversation_id = c.id and viewer.user_id = auth.uid()
    join public.conversation_participants peer
        on peer.conversation_id = c.id and peer.user_id <> viewer.user_id
    where (select count(*) from public.conversation_participants member
        where member.conversation_id = c.id) = 2
    order by c.id;
end;
$$;
revoke execute on function public.get_my_mls_direct_peer_read_cursors(uuid[])
    from public, anon, authenticated;
grant execute on function public.get_my_mls_direct_peer_read_cursors(uuid[]) to authenticated;

comment on function public.get_my_mls_direct_peer_read_cursors(uuid[]) is
    'Current-member-only, bounded native direct peer read/join snapshot. Does not authorize MLS send or verify peer identity.';
notify pgrst, 'reload schema';
