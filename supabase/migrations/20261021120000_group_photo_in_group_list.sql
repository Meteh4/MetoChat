-- Copyright MetoChat contributors.
-- Group photos (ADR 0018): the group list RPC returns `group_photo_path` again.
--
-- 20261015120800 added `group_photo_path` to `get_my_group_conversations`, and 20261016120000
-- recreated the function for `muted_until` from an older copy of its definition, dropping the
-- column. Since then no client ever received a group's photo path: uploads succeeded and
-- `set_group_photo` stored the path, but the refreshed row came back without it, so the photo was
-- never shown and seemed impossible to change. The return type changes, hence drop + create; the
-- body is the current one plus the column.

drop function public.get_my_group_conversations(uuid, timestamptz, uuid, integer);

create function public.get_my_group_conversations(
    p_conversation_id uuid default null,
    p_before_activity_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 50
)
returns table (
    conversation_id uuid,
    created_at timestamptz,
    last_message_at timestamptz,
    peer_id uuid,
    peer_username text,
    peer_display_name text,
    peer_avatar_url text,
    peer_last_read_at timestamptz,
    last_message_id uuid,
    last_message_sender_id uuid,
    last_message_kind public.message_kind,
    last_message_body text,
    last_message_attachment_count integer,
    last_message_file_name text,
    last_message_duration_ms integer,
    last_message_created_at timestamptz,
    unread_count integer,
    last_message_deleted boolean,
    conversation_kind text,
    conversation_title text,
    group_photo_path text,
    current_user_role text,
    participants jsonb,
    muted_until timestamptz
)
language sql
stable
security invoker
set search_path = ''
as $$
    with page as materialized (
        select
            c.id,
            c.created_at,
            c.last_message_at,
            coalesce(c.last_message_at, c.created_at) as activity_at,
            mine.user_id as my_id,
            mine.role as my_role,
            mine.last_read_at as my_last_read_at,
            mine.cleared_at as my_cleared_at,
            mine.muted_until as my_muted_until
        from public.conversation_participants mine
        join public.conversations c on c.id = mine.conversation_id and c.kind = 'group'
        where mine.user_id = (select auth.uid())
          and (p_conversation_id is null or c.id = p_conversation_id)
          and (
              p_conversation_id is not null
              or mine.hidden_at is null
              or c.last_message_at > mine.hidden_at
          )
          and (
              p_before_activity_at is null
              or (coalesce(c.last_message_at, c.created_at), c.id)
                  < (p_before_activity_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
          )
        order by activity_at desc, c.id desc
        limit least(greatest(coalesce(p_limit, 50), 1), 100)
    )
    select
        c.id,
        c.created_at,
        c.last_message_at,
        null::uuid,
        null::text,
        null::text,
        null::text,
        group_reads.last_read_at,
        last_message.id,
        last_message.sender_id,
        last_message.kind,
        last_message.body,
        last_message.attachment_count,
        last_message.file_name,
        last_message.duration_ms,
        last_message.created_at,
        unread.total,
        coalesce(last_message.is_deleted, false),
        'group'::text,
        conversation.title,
        conversation.group_photo_path,
        c.my_role,
        members.participants,
        c.my_muted_until
    from page c
    join public.conversations conversation on conversation.id = c.id
    left join lateral (
        select case
            when count(*) > 0 and count(participant.last_read_at) = count(*)
                then min(participant.last_read_at)
            else null
        end as last_read_at
        from public.conversation_participants participant
        where participant.conversation_id = c.id and participant.user_id <> c.my_id
    ) group_reads on true
    left join lateral (
        select
            m.id,
            m.sender_id,
            m.kind,
            left(coalesce(m.body, m.location_label), 200) as body,
            m.created_at,
            m.deleted_at is not null as is_deleted,
            files.attachment_count,
            files.file_name,
            files.duration_ms
        from public.messages m
        cross join lateral (
            select
                count(*)::integer as attachment_count,
                min(a.file_name) as file_name,
                min(a.duration_ms) as duration_ms
            from public.message_attachments a
            where a.message_id = m.id
        ) files
        where m.conversation_id = c.id
          and (c.my_cleared_at is null or m.created_at > c.my_cleared_at)
          and not exists (
              select 1
              from public.message_hidden h
              where h.user_id = c.my_id
                and h.message_id = m.id
          )
        order by m.created_at desc, m.id desc
        limit 1
    ) last_message on true
    cross join lateral (
        select count(*)::integer as total
        from (
            select 1
            from public.messages m
            where m.conversation_id = c.id
              and m.sender_id <> c.my_id
              and m.deleted_at is null
              and (c.my_last_read_at is null or m.created_at > c.my_last_read_at)
              and (c.my_cleared_at is null or m.created_at > c.my_cleared_at)
              and not exists (
                  select 1
                  from public.message_hidden h
                  where h.user_id = c.my_id
                    and h.message_id = m.id
              )
            limit 100
        ) unread_messages
    ) unread
    cross join lateral (
        select coalesce(
            jsonb_agg(
                jsonb_build_object(
                    'user_id', participant.user_id,
                    'username', profile.username,
                    'display_name', profile.display_name,
                    'avatar_url', profile.avatar_url,
                    'role', participant.role
                )
                order by participant.joined_at, participant.user_id
            ),
            '[]'::jsonb
        ) as participants
        from public.conversation_participants participant
        join public.profiles profile on profile.id = participant.user_id
        where participant.conversation_id = c.id
    ) members
    order by c.activity_at desc, c.id desc;
$$;

revoke execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer) from public, anon;
grant execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer) to authenticated;
