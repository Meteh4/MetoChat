-- Copyright MetoChat contributors.
-- Search the chat list on the server.
--
-- The list reads `get_my_conversations` page by page and the device keeps only the pages it has
-- shown, so a search that filtered what is stored would silently miss conversations that were
-- never loaded (PROJECT_RULES §8.4, R-PAGE-8). Searching is therefore a question for the server —
-- its own RPC, like `search_messages` is for one chat — and the keyset pagination stays the same:
-- the matches are a filtered subset of the same `(coalesce(last_message_at, created_at) desc,
-- id desc)` order, so a page continues exactly where the previous one ended.
--
-- `p_query` matches the peer's username or display name, or the newest visible message's text,
-- case-insensitively, anywhere in it (`ilike '%…%'`); a leading `@` is dropped the same way the
-- search field does it, and the wildcards of the term itself are escaped, so a name containing `%`
-- or `_` searches for that character instead of matching everything. A blank term matches nothing:
-- an empty search box is the list itself, not a query.
--
-- `get_my_conversations` is left alone on purpose. Its plan cuts the page first and does the
-- per-row work (newest message, unread count) for at most `p_limit` conversations; a search cannot
-- do that, because the term may match the newest message's text, so the newest message has to be
-- read for every candidate. That cost belongs to the search alone, not to every list load.

create function public.search_my_conversations(
    p_query text,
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
    -- Text, caption or location name, shortened to 200 characters.
    last_message_body text,
    last_message_attachment_count integer,
    last_message_file_name text,
    last_message_duration_ms integer,
    last_message_created_at timestamptz,
    unread_count integer,
    last_message_deleted boolean,
    muted_until timestamptz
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
            mine.muted_until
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
              or (coalesce(c.last_message_at, c.created_at), c.id)
                  < (p_before_activity_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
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
        order by candidates.activity_at desc, candidates.id desc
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
        page.muted_until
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
    order by page.activity_at desc, page.id desc;
$$;

comment on function public.search_my_conversations(text, timestamptz, uuid, integer) is
    'Direct conversations of the signed-in user matching p_query in the peer''s name or handle or '
    'in the newest message''s text (substring, case-insensitive), most recent activity first, '
    'keyset-paginated.';

revoke execute on function public.search_my_conversations(text, timestamptz, uuid, integer) from public, anon;
grant execute on function public.search_my_conversations(text, timestamptz, uuid, integer) to authenticated;
