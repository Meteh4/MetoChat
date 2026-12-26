-- Copyright MetoChat contributors.
-- =============================================================================================
-- Pinned conversations (ADR 0032).
--
-- A pin belongs to the person who made it, not to the conversation: `pinned_at` sits on
-- `conversation_participants`, exactly like `muted_until`, so pinning a chat changes nobody
-- else's chat list. `set_conversation_pinned` is the only writer.
--
-- The pinned chats lead the chat list, newest activity first inside that group, then the rest in
-- the order they always had. It is still a total order — the pin flag, then
-- `coalesce(last_message_at, created_at)`, then `id` — so the keyset pagination of ADR 0004 keeps
-- working: the cursor gains the pin flag (`p_before_pinned`), a page continues inside the group it
-- started in, and the first unpinned page follows the last pinned one. `p_before_pinned` defaults
-- to NULL, which reads as "unpinned": an older app that does not send it still pages the rest of
-- the list instead of failing, it merely never continues into the pinned group.
--
-- The return types change (`pinned_at` is new), hence `drop function` + `create function` and the
-- grants again. The bodies are the current ones (20261024120000 and 20261026120000) with the pin
-- column, the extra cursor argument and the leading `pinned` sort key; nothing else moved.
--
-- A search keeps the same order (pinned matches first, then by activity) so its pages continue
-- where the previous one ended, exactly like the list's pages do (R-PAGE-1, R-PAGE-8).
-- =============================================================================================

alter table public.conversation_participants
    add column pinned_at timestamptz;

comment on column public.conversation_participants.pinned_at is
    'When the participant pinned the conversation; NULL when it is not pinned. Pinned chats lead the chat list.';

-- Pins the conversation for the signed-in participant, or unpins it. Pinning an already pinned
-- conversation keeps the original instant (a second tap cannot reorder the list), and unpinning a
-- conversation that is not pinned is a no-op. Pinning never touches the messages.
create function public.set_conversation_pinned(p_conversation_id uuid, p_pinned boolean)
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
    set pinned_at = case
        when coalesce(p_pinned, false) then coalesce(pinned_at, now())
        else null
    end
    where conversation_id = p_conversation_id
      and user_id = me;

    if not found then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
end;
$$;

comment on function public.set_conversation_pinned(uuid, boolean) is
    'Pins the chat for the signed-in participant (keeping the first pin instant), or unpins it with false.';

-- ---------------------------------------------------------------------------------------------
-- The direct chat list, pinned first
-- ---------------------------------------------------------------------------------------------

drop function public.get_my_conversations(uuid, timestamptz, uuid, integer);

create function public.get_my_conversations(
    p_conversation_id uuid default null,
    p_before_activity_at timestamptz default null,
    p_before_id uuid default null,
    p_before_pinned boolean default null,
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
    pinned_at timestamptz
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
            (mine.pinned_at is not null) as is_pinned
        from public.conversation_participants mine
        join public.conversations c on c.id = mine.conversation_id and c.kind = 'direct'
        where mine.user_id = (select auth.uid())
          and (p_conversation_id is null or c.id = p_conversation_id)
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
        c.my_pinned_at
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

comment on function public.get_my_conversations(uuid, timestamptz, uuid, boolean, integer) is
    'Direct conversations of the signed-in user: pinned chats first, then by latest activity, '
    'keyset-paginated (pin flag, activity, id).';

-- ---------------------------------------------------------------------------------------------
-- The chat search, in the list's order
-- ---------------------------------------------------------------------------------------------

drop function public.search_my_conversations(text, timestamptz, uuid, integer);

create function public.search_my_conversations(
    p_query text,
    p_before_activity_at timestamptz default null,
    p_before_id uuid default null,
    p_before_pinned boolean default null,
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
    pinned_at timestamptz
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
        page.my_pinned_at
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

comment on function public.search_my_conversations(text, timestamptz, uuid, boolean, integer) is
    'Direct conversations of the signed-in user matching p_query in the peer''s name or handle or '
    'in the newest message''s text (substring, case-insensitive), pinned chats first and then by '
    'latest activity, keyset-paginated.';

-- ---------------------------------------------------------------------------------------------
-- Privileges: the RPCs are for signed-in users only
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.set_conversation_pinned(uuid, boolean) from public, anon;
revoke execute on function public.get_my_conversations(uuid, timestamptz, uuid, boolean, integer) from public, anon;
revoke execute on function public.search_my_conversations(text, timestamptz, uuid, boolean, integer) from public, anon;

grant execute on function public.set_conversation_pinned(uuid, boolean) to authenticated;
grant execute on function public.get_my_conversations(uuid, timestamptz, uuid, boolean, integer) to authenticated;
grant execute on function public.search_my_conversations(text, timestamptz, uuid, boolean, integer) to authenticated;

notify pgrst, 'reload schema';
