-- Copyright MetoChat contributors.
-- =============================================================================================
-- Group read receipts per member (ADR 0046, extending ADR 0002 decision 2).
--
-- Every participant already has its own read cursor, `conversation_participants.last_read_at`,
-- written by `mark_conversation_read`. Until now a group only exposed the earliest cursor of the
-- other members (`peer_last_read_at`, null until everyone has read), so "seen" in a group could
-- not say who had read a message and who had not. This migration adds each other member's cursor
-- to the `participants` JSON of `get_my_group_conversations`, so the client can list, per message,
-- the members who have seen it. The join time is included for the same reason: a member added after
-- a message was sent is not one who has not seen it.
--
-- No new table, column, index, or realtime channel: the read event already signals every
-- participant's inbox (`handle_participant_read`), so the open chat refreshes through the same path.
--
-- Privacy: a member's cursor is already visible to the other members through `peer_last_read_at`
-- (the earliest of them); this only resolves it per member. Read receipts have no opt-out today.
-- The function is otherwise unchanged; it is redefined with `create or replace` (same signature,
-- grants kept), copied from `20261105120000_in_app_mentions.sql`.
-- =============================================================================================

create or replace function public.get_my_group_conversations(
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
    muted_until timestamptz,
    -- Whether the newest message calls the signed-in user by name (ADR 0040).
    last_message_mentions_me boolean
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
        coalesce(last_message.attachment_count, 0),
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
        c.my_muted_until,
        coalesce(last_message.mentions_me, false)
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
            files.duration_ms,
            exists (
                select 1
                from public.message_mentions n
                where n.message_id = m.id
                  and n.user_id = c.my_id
            ) as mentions_me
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
                    'role', participant.role,
                    -- The member's own read cursor (null until they have read the chat) and when
                    -- they joined, so a message sent before that is not waiting for them.
                    'last_read_at', participant.last_read_at,
                    'joined_at', participant.joined_at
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
