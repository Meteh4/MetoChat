-- A selected group name exists only in the owner's native SQLCipher intent until it can be
-- sent as a verified, conversation-bound MLS application event. The relay gets a random UUID
-- and a member set, NEVER a name or an encrypted title draft. Retrying after an uncertain RPC
-- result must return the exact same conversation, not create another unnamed group.
create function public.create_mls_group_conversation_with_id(
    p_conversation_id uuid, p_member_ids uuid[]
)
returns uuid language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    created uuid;
    saved public.conversations%rowtype;
    chosen uuid[];
    actual uuid[];
begin
    perform public.require_auth_session();
    if me is null or p_conversation_id is null or
       p_conversation_id::text !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$' or
       p_member_ids is null or cardinality(p_member_ids) > 100 or exists (
           select 1 from unnest(p_member_ids) selected(user_id) where selected.user_id is null
       ) then
        raise exception 'invalid_mls_group_request' using errcode = 'ML017';
    end if;
    select array_agg(distinct selected.user_id order by selected.user_id) into chosen
    from unnest(p_member_ids || array[me]) selected(user_id);
    if array_length(chosen, 1) not between 2 and 100 then
        raise exception 'mls_member_count_invalid' using errcode = 'ML017';
    end if;

    -- Only a new random ID can create a row. The unique-key conflict waits for the first
    -- transaction; a retry then locks and checks the fully committed member set below.
    insert into public.conversations(id, kind, title, created_by, mls_from_creation)
    values (p_conversation_id, 'group', null, me, true)
    on conflict (id) do nothing returning id into created;
    if created is not null then
        if exists (
            select 1 from unnest(chosen) selected(user_id)
            where selected.user_id <> me and not exists (
                select 1 from public.friendships f where f.status = 'accepted'
                  and least(f.requester_id, f.addressee_id) = least(me, selected.user_id)
                  and greatest(f.requester_id, f.addressee_id) = greatest(me, selected.user_id)
            )
        ) then
            raise exception 'mls_peer_unavailable' using errcode = 'ML006';
        end if;
        insert into public.conversation_participants(conversation_id, user_id, role)
        select p_conversation_id, member.user_id,
               case when member.user_id = me then 'admin' else 'member' end
        from unnest(chosen) member(user_id);
        return p_conversation_id;
    end if;

    select c.* into saved from public.conversations c
    where c.id = p_conversation_id for update;
    if not found or saved.created_by is distinct from me or
       saved.kind is distinct from 'group' or saved.mls_from_creation is distinct from true or
       saved.title is not null or saved.group_photo_path is not null
    then
        raise exception 'mls_group_birth_conflict' using errcode = 'ML016';
    end if;
    select array_agg(cp.user_id order by cp.user_id) into actual
    from public.conversation_participants cp where cp.conversation_id = p_conversation_id;
    if actual is distinct from chosen then
        raise exception 'mls_group_birth_conflict' using errcode = 'ML016';
    end if;
    return p_conversation_id;
end;
$$;
revoke execute on function public.create_mls_group_conversation_with_id(uuid, uuid[])
    from public, anon, authenticated;
grant execute on function public.create_mls_group_conversation_with_id(uuid, uuid[]) to authenticated;
-- The old server-selected-ID group birth cannot be resumed after a lost response. No product
-- caller uses it; do not let an older client silently create an unrecoverable unnamed group.
revoke execute on function public.create_mls_group_conversation(uuid[]) from authenticated;
notify pgrst, 'reload schema';
