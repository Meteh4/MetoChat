-- Copyright MetoChat contributors.
-- =============================================================================================
-- Archived conversations (ADR 0033).
--
-- Archiving is per participant, like a mute or a pin: `archived_at` sits on
-- `conversation_participants` and `set_conversation_archived` is the only writer. An archived
-- chat keeps every message and its place in the conversation; it simply lives in the user's
-- Archive instead of the Chats list. That is the point of the feature: putting a chat away stops
-- being the same act as deleting it (ADR 0005), which clears the history for that user.
--
-- The archive is a second list, not a filter applied after the fact: `get_my_conversations` and
-- `search_my_conversations` gain `p_archived` (default `false`), and the two lists are disjoint —
-- a chat is in exactly one of them. Each list keeps the order the list always had (pinned chats
-- first, then `coalesce(last_message_at, created_at) desc, id desc`), so the keyset cursor
-- (`p_before_pinned`, `p_before_activity_at`, `p_before_id`) is unchanged and pages never mix.
--
-- `p_archived` defaults to `false`, so an app that does not send it pages the Chats list exactly
-- as before and merely never sees the archived chats (which it did not know about anyway). It is
-- added before `p_limit`, so a positional call of the old five-argument function would need the new
-- argument spelled out; every caller in the app names its arguments.
--
-- Leaving the archive is deliberate (ADR 0033 §3): a new message does **not** unarchive a chat —
-- unlike `hidden_at`, which brings a deleted chat back when someone writes again. `hidden_at`
-- keeps its own meaning and its own rule; the two columns are independent, and this migration
-- does not touch `hidden_at` or `pinned_at`.
--
-- The return types change (`archived_at` is new), hence `drop function` + `create function` and
-- the grants again. The bodies are the current ones (20261027120000) with the archive column, the
-- extra argument and the two filters; nothing else moved.
-- =============================================================================================

alter table public.conversation_participants
    add column archived_at timestamptz;

comment on column public.conversation_participants.archived_at is
    'When the participant archived the conversation; NULL when it is not archived. Archived chats live in the user''s Archive, not in the chat list.';

-- The Archive is a small list, and it is always read as "mine and archived": a partial index
-- keeps it that way without widening the index the chat list already uses.
create index conversation_participants_archived_idx
    on public.conversation_participants (user_id)
    where archived_at is not null;

-- Archives the conversation for the signed-in participant, or unarchives it. Archiving an already
-- archived conversation keeps the original instant (a second tap cannot reorder the Archive, and
-- the chat does not jump when it is archived again). Archiving never touches the messages, the pin
-- or the mute, and unarchiving a conversation that is not archived is a no-op.
create function public.set_conversation_archived(p_conversation_id uuid, p_archived boolean)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    update public.conversation_participants
    set archived_at = case
        when coalesce(p_archived, false) then coalesce(archived_at, now())
        else null
    end
    where conversation_id = p_conversation_id
      and user_id = me;

    if not found then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
end;
$$;

comment on function public.set_conversation_archived(uuid, boolean) is
    'Archives the chat for the signed-in participant (keeping the first archive instant), or unarchives it with false.';

-- ---------------------------------------------------------------------------------------------
-- Deleting a chat also ends its archive
-- ---------------------------------------------------------------------------------------------

-- As in 20261011120000_message_actions.sql, plus: a deleted chat leaves the Archive as well. The
-- delete is the stronger intent of the two, so it clears the archive flag instead of leaving a
-- chat that is gone from the list but present in the Archive; when a newer message brings the chat
-- back (hidden_at's rule), it comes back to the Chats list, not to the Archive.
create or replace function public.delete_conversation(p_conversation_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    -- The read cursor is left alone: the peer must not see "seen" ticks for unread messages.
    update public.conversation_participants
    set cleared_at = now(), hidden_at = now(), archived_at = null
    where conversation_id = p_conversation_id
      and user_id = me;
    if not found then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    -- Hidden messages before the cut are covered by cleared_at now.
    delete from public.message_hidden h
    using public.messages m
    where h.user_id = me
      and m.id = h.message_id
      and m.conversation_id = p_conversation_id;

    perform public.broadcast_signal(
        'inbox:' || me,
        'conversations_changed',
        jsonb_build_object('conversation_id', p_conversation_id)
    );
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- The chat lists: the Chats list and the Archive
-- ---------------------------------------------------------------------------------------------

drop function public.get_my_conversations(uuid, timestamptz, uuid, boolean, integer);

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
    archived_at timestamptz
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
        c.my_archived_at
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
    order by c.is_pinned desc, c.activity_at desc, c.id desc;
$$;

comment on function public.get_my_conversations(uuid, timestamptz, uuid, boolean, boolean, integer) is
    'Direct conversations of the signed-in user in one of their two lists — the chat list, or the '
    'Archive with p_archived = true: pinned chats first, then by latest activity, keyset-paginated '
    '(pin flag, activity, id).';

-- ---------------------------------------------------------------------------------------------
-- The chat search, in the list's order and in the list it was asked for
-- ---------------------------------------------------------------------------------------------

drop function public.search_my_conversations(text, timestamptz, uuid, boolean, integer);

create function public.search_my_conversations(
    p_query text,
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
    archived_at timestamptz
)
language sql
stable
security invoker
set search_path = ''
as $$
    with search as (
        -- The term is what the search field sends: trimmed, never longer than it allows.
        select left(btrim(coalesce(p_query, '')), 64) as query_text
    ),
    term as (
        -- A leading `@` is how people write a handle; it is not part of the name.
        select
            case
                when search.query_text like '@%' then nullif(btrim(substr(search.query_text, 2)), '')
                else nullif(search.query_text, '')
            end as raw
        from search
    ),
    pattern as (
        -- `\`, `%` and `_` are wildcards to `like`; searching for them is not what the user meant.
        select
            raw,
            replace(replace(replace(raw, '\', '\\'), '%', '\%'), '_', '\_') as escaped
        from term
        where raw is not null
    ),
    -- Every conversation of the user whose peer, handle or newest visible message matches, with that
    -- newest message read once here and reused for the row.
    candidates as materialized (
        select
            c.id,
            c.created_at,
            c.last_message_at,
            coalesce(c.last_message_at, c.created_at) as activity_at,
            mine.user_id as my_id,
            mine.last_read_at as my_last_read_at,
            mine.cleared_at as my_cleared_at,
            other.user_id as peer_id,
            profile.username,
            profile.display_name,
            profile.avatar_url,
            other.last_read_at as peer_last_read_at,
            newest.id as last_message_id,
            newest.sender_id as last_message_sender_id,
            newest.kind as last_message_kind,
            newest.body as last_message_body,
            coalesce(newest.attachment_count, 0) as last_message_attachment_count,
            newest.file_name as last_message_file_name,
            newest.duration_ms as last_message_duration_ms,
            newest.created_at as last_message_created_at,
            coalesce(newest.is_deleted, false) as last_message_deleted,
            mine.muted_until,
            mine.pinned_at as my_pinned_at,
            mine.archived_at as my_archived_at,
            (mine.pinned_at is not null) as is_pinned
        from public.conversation_participants mine
        join public.conversations c on c.id = mine.conversation_id and c.kind = 'direct'
        join public.conversation_participants other
          on other.conversation_id = c.id and other.user_id <> mine.user_id
        join public.profiles profile on profile.id = other.user_id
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
              and (mine.cleared_at is null or m.created_at > mine.cleared_at)
              and not exists (
                  select 1
                  from public.message_hidden h
                  where h.user_id = mine.user_id
                    and h.message_id = m.id
              )
            order by m.created_at desc, m.id desc
            limit 1
        ) newest on true
        where mine.user_id = (select auth.uid())
          and (mine.hidden_at is null or c.last_message_at > mine.hidden_at)
          -- A search answers inside the list it was asked for (R-PAGE-8): the Chats list, or the
          -- Archive with p_archived = true.
          and case
              when coalesce(p_archived, false) then mine.archived_at is not null
              else mine.archived_at is null
          end
          and (
              p_before_activity_at is null
              or (mine.pinned_at is not null) < coalesce(p_before_pinned, false)
              or (
                  (mine.pinned_at is not null) = coalesce(p_before_pinned, false)
                  and (coalesce(c.last_message_at, c.created_at), c.id)
                      < (p_before_activity_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
              )
          )
          and (select raw from pattern) is not null
          and (
              profile.username ilike ('%' || (select escaped from pattern) || '%') escape '\'
              or profile.display_name ilike ('%' || (select escaped from pattern) || '%') escape '\'
              or newest.body ilike ('%' || (select escaped from pattern) || '%') escape '\'
          )
    ),
    page as materialized (
        select candidates.*
        from candidates
        order by candidates.is_pinned desc, candidates.activity_at desc, candidates.id desc
        limit least(greatest(coalesce(p_limit, 50), 1), 100)
    )
    select
        page.id,
        page.created_at,
        page.last_message_at,
        page.peer_id,
        page.username,
        page.display_name,
        page.avatar_url,
        page.peer_last_read_at,
        page.last_message_id,
        page.last_message_sender_id,
        page.last_message_kind,
        page.last_message_body,
        page.last_message_attachment_count,
        page.last_message_file_name,
        page.last_message_duration_ms,
        page.last_message_created_at,
        unread.total,
        page.last_message_deleted,
        page.muted_until,
        page.my_pinned_at,
        page.my_archived_at
    from page
    cross join lateral (
        select count(*)::integer as total
        from (
            select 1
            from public.messages m
            where m.conversation_id = page.id
              and m.sender_id <> page.my_id
              and m.deleted_at is null
              and (page.my_last_read_at is null or m.created_at > page.my_last_read_at)
              and (page.my_cleared_at is null or m.created_at > page.my_cleared_at)
              and not exists (
                  select 1
                  from public.message_hidden h
                  where h.user_id = page.my_id
                    and h.message_id = m.id
              )
            limit 100
        ) unread_messages
    ) unread
    order by page.is_pinned desc, page.activity_at desc, page.id desc;
$$;

comment on function public.search_my_conversations(text, timestamptz, uuid, boolean, boolean, integer) is
    'Direct conversations of the signed-in user, in the Chats list or in the Archive (p_archived), '
    'matching p_query in the peer''s name or handle or in the newest message''s text (substring, '
    'case-insensitive), pinned chats first and then by latest activity, keyset-paginated.';

-- ---------------------------------------------------------------------------------------------
-- Privileges: the RPCs are for signed-in users only
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.set_conversation_archived(uuid, boolean) from public, anon;
revoke execute on function public.get_my_conversations(uuid, timestamptz, uuid, boolean, boolean, integer) from public, anon;
revoke execute on function public.search_my_conversations(text, timestamptz, uuid, boolean, boolean, integer) from public, anon;

grant execute on function public.set_conversation_archived(uuid, boolean) to authenticated;
grant execute on function public.get_my_conversations(uuid, timestamptz, uuid, boolean, boolean, integer) to authenticated;
grant execute on function public.search_my_conversations(text, timestamptz, uuid, boolean, boolean, integer) to authenticated;

notify pgrst, 'reload schema';
