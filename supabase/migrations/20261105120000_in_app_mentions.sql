-- Copyright MetoChat contributors.
-- ---------------------------------------------------------------------------------------------
-- 1. In-app mentions: the chat list says whether its newest message calls you by name
-- ---------------------------------------------------------------------------------------------
-- The push (`send-push`) already overrides a muted chat and the group switch when the message
-- calls the reader by name (ADR 0040). While the app is on screen no push is shown — the in-app
-- banner decides — so the decision needs the same fact. It travels with the chat-list row: one
-- boolean per conversation, computed from the newest visible message, which is exactly the
-- message the banner would announce.
--
-- Both functions return an explicit `table (…)`, so one more column is a new signature: they are
-- dropped and recreated, the same way the archive migration replaced the list function. Old
-- clients are unaffected — the JSON gains a key they ignore.
--
-- F-02 rides along: a mentioned id that is no longer a participant (the member left between the
-- chat list being fetched and the message being sent) is now dropped instead of failing the whole
-- message with MC008. The words stay; a mention row nobody can receive helps nobody, and a race
-- the sender cannot cause must not block their message.

-- ---------------------------------------------------------------------------------------------
-- 2. get_my_conversations (direct chats)
-- ---------------------------------------------------------------------------------------------
drop function public.get_my_conversations(uuid, timestamptz, uuid, boolean, boolean, integer);

create function public.get_my_conversations(
    p_conversation_id uuid default null,
    p_before_activity_at timestamptz default null,
    p_before_id uuid default null,
    p_before_pinned boolean default null,
    p_archived boolean default false,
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
    -- Text, caption or location name, shortened to 200 characters.
    last_message_body text,
    last_message_attachment_count integer,
    last_message_file_name text,
    last_message_duration_ms integer,
    last_message_created_at timestamptz,
    unread_count integer,
    last_message_deleted boolean,
    muted_until timestamptz,
    pinned_at timestamptz,
    archived_at timestamptz,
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
            mine.last_read_at as my_last_read_at,
            mine.cleared_at as my_cleared_at,
            mine.muted_until as my_muted_until,
            mine.pinned_at as my_pinned_at,
            mine.archived_at as my_archived_at,
            (mine.pinned_at is not null) as is_pinned
        from public.conversation_participants mine
        join public.conversations c on c.id = mine.conversation_id and c.kind = 'direct'
        where mine.user_id = (select auth.uid())
          and (p_conversation_id is null or c.id = p_conversation_id)
          -- The two lists are disjoint: `p_archived = false` is the Chats list, `true` the Archive.
          -- A single chat asked for by id is always returned, whichever list it is in. Spelled as a
          -- `case` rather than `(archived_at is null) <> p_archived`: with a constant argument the
          -- planner folds it into a plain null test, which is what the partial index
          -- `conversation_participants_archived_idx` was built for.
          and (
              p_conversation_id is not null
              or case
                  when coalesce(p_archived, false) then mine.archived_at is not null
                  else mine.archived_at is null
              end
          )
          and (
              p_conversation_id is not null
              or mine.hidden_at is null
              or c.last_message_at > mine.hidden_at
          )
          and (
              p_before_activity_at is null
              -- The pinned chats come first, so after a cursor on a pinned one the unpinned chats
              -- follow (a smaller flag), and nothing follows the unpinned ones.
              or (mine.pinned_at is not null) < coalesce(p_before_pinned, false)
              -- Inside the cursor's own group, the same `(activity, id)` keyset as before.
              or (
                  (mine.pinned_at is not null) = coalesce(p_before_pinned, false)
                  and (coalesce(c.last_message_at, c.created_at), c.id)
                      < (p_before_activity_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
              )
          )
        order by (mine.pinned_at is not null) desc, activity_at desc, c.id desc
        limit least(greatest(coalesce(p_limit, 50), 1), 100)
    )
    select
        c.id,
        c.created_at,
        c.last_message_at,
        p.id,
        p.username,
        p.display_name,
        p.avatar_url,
        other.last_read_at,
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
        c.my_muted_until,
        c.my_pinned_at,
        c.my_archived_at,
        coalesce(last_message.mentions_me, false)
    from page c
    join public.conversation_participants other
      on other.conversation_id = c.id and other.user_id <> c.my_id
    join public.profiles p on p.id = other.user_id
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
    order by c.is_pinned desc, c.activity_at desc, c.id desc;
$$;

revoke execute on function public.get_my_conversations(uuid, timestamptz, uuid, boolean, boolean, integer)
    from public, anon;
grant execute on function public.get_my_conversations(uuid, timestamptz, uuid, boolean, boolean, integer)
    to authenticated;

comment on function public.get_my_conversations(uuid, timestamptz, uuid, boolean, boolean, integer) is
    'The chat list of the signed-in user; last_message_mentions_me tells whether the newest visible '
    'message of the conversation mentions them (ADR 0040).';

-- ---------------------------------------------------------------------------------------------
-- 3. get_my_group_conversations (groups)
-- ---------------------------------------------------------------------------------------------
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

revoke execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer)
    from public, anon;
grant execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer)
    to authenticated;

comment on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer) is
    'The group list of the signed-in user; last_message_mentions_me tells whether the newest '
    'visible message of the group mentions them (ADR 0040).';

-- ---------------------------------------------------------------------------------------------
-- 4. PostgREST picks the new signatures up without a restart
-- ---------------------------------------------------------------------------------------------
notify pgrst, 'reload schema';
