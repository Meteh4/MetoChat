-- A widget or chat-list pass can have many cached conversation IDs but no local MLS group
-- yet (a fresh installation may not have joined its Welcome). A missing native group is NOT
-- proof of a legacy conversation. Return one participant-scoped routing snapshot instead of
-- making up to 200 individual RPCs or trusting the old Room message/title cache.
-- This is a display hint only; the SQL legacy write/Storage guards remain authoritative.
create function public.get_conversation_mls_requirements(p_conversation_ids uuid[])
returns jsonb language plpgsql volatile security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
begin
    perform public.require_auth_session();
    if p_conversation_ids is null or
        coalesce(pg_catalog.cardinality(p_conversation_ids), 0) not between 1 and 200 or
        pg_catalog.array_position(p_conversation_ids, null) is not null or
        (select count(distinct id) from pg_catalog.unnest(p_conversation_ids) as item(id))
            <> pg_catalog.cardinality(p_conversation_ids)
    then
        raise exception 'invalid_mls_routing_batch' using errcode = 'ML028';
    end if;
    if exists (
        select 1 from pg_catalog.unnest(p_conversation_ids) as item(id)
        where not exists (
            select 1 from public.conversation_participants cp
            where cp.conversation_id = item.id and cp.user_id = me
        )
    ) then
        raise exception 'conversation_not_found' using errcode = 'ML006';
    end if;
    return (
        select pg_catalog.jsonb_object_agg(item.id::text,
            public.is_mls_conversation_protected(item.id))
        from pg_catalog.unnest(p_conversation_ids) as item(id)
    );
end;
$$;
revoke execute on function public.get_conversation_mls_requirements(uuid[])
    from public, anon, authenticated;
grant execute on function public.get_conversation_mls_requirements(uuid[]) to authenticated;

comment on function public.get_conversation_mls_requirements(uuid[]) is
    'Bounded participant-only MLS-from-birth routing snapshot for private local widget/list filters. All IDs must be current memberships; missing or failed answers never mean legacy.';
notify pgrst, 'reload schema';
