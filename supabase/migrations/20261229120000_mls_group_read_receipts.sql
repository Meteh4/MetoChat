-- A native MLS message is read by delivery order, not by the legacy last_read_at or
-- joined_at timestamps. Transaction-start timestamps may run *backwards* across serialized
-- sends; a timestamp-based group receipt could incorrectly claim that a message was read.
-- Return only read/join cursors of CURRENT group members to a CURRENT member. This is server
-- receipt metadata, not independent device verification and never a permission to send.
create function public.get_my_mls_group_read_cursors(p_conversation_ids uuid[])
returns table (
    conversation_id uuid, user_id uuid,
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
        raise exception 'invalid_mls_read_cursor_batch' using errcode = '22023';
    end if;
    return query
    select member.conversation_id, member.user_id,
        member.mls_read_delivery_order, member.mls_join_delivery_order
    from pg_catalog.unnest(p_conversation_ids) as requested(id)
    join public.conversations c on c.id = requested.id and c.kind = 'group'
        and (c.mls_from_creation or exists (
            select 1 from public.mls_conversation_sessions session
            where session.conversation_id = c.id
        ))
    join public.conversation_participants viewer
        on viewer.conversation_id = c.id and viewer.user_id = auth.uid()
    join public.conversation_participants member on member.conversation_id = c.id
    order by member.conversation_id, member.user_id;
end;
$$;
revoke execute on function public.get_my_mls_group_read_cursors(uuid[])
    from public, anon, authenticated;
grant execute on function public.get_my_mls_group_read_cursors(uuid[]) to authenticated;

comment on function public.get_my_mls_group_read_cursors(uuid[]) is
    'Participant-only, bounded MLS group read/join cursor snapshot. Cursors are relay metadata, not identity verification.';
notify pgrst, 'reload schema';
