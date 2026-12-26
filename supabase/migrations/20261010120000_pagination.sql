-- Copyright MetoChat contributors.
-- =============================================================================================
-- Pagination of every list that can grow without bound (PROJECT_RULES §8.4, ADR 0004).
--
-- * Keyset (cursor) pagination only, never OFFSET: a page is "the rows strictly after the last row
--   the client already has", in a total order that ends with the primary key, so rows are never
--   skipped or repeated while the list changes.
-- * Every list RPC takes the cursor columns plus `p_limit` (default 50, clamped to 1..100). Called
--   without a cursor it returns the first page, so older app versions keep working.
-- * The app caches these lists on the device (offline first). The order is chosen so that the
--   device's SQLite can reproduce it exactly:
--     - times are compared as `timestamptz` (the app stores microseconds),
--     - uuids compare like their lower-case text form,
--     - names are compared through `profile_sort_key(...)` with `collate "C"` (byte order), which is
--       what SQLite's default BINARY collation does.
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. Sort key of a person's name
-- ---------------------------------------------------------------------------------------------

-- Display name (or username), lower-cased, with common accented Latin letters (Turkish included)
-- folded to their base letter, so that byte order is close to alphabetical order: "Élodie" sorts
-- with "e", not after "z". Clients never compute it: they store the value the server returns.
create function public.profile_sort_key(p_display_name text, p_username text)
returns text
language sql
immutable
parallel safe
set search_path = ''
as $$
    select lower(translate(
        coalesce(nullif(btrim(p_display_name), ''), p_username),
        'ÇĞİIÖŞÜÂÊÎÔÛÀÈÌÒÙÁÉÍÓÚÄËÏÑçğıöşüâêîôûàèìòùáéíóúäëïñ',
        'CGIIOSUAEIOUAEIOUAEIOUAEINcgiosuaeiouaeiouaeiouaein'
    ));
$$;

revoke execute on function public.profile_sort_key(text, text) from public, anon;
grant execute on function public.profile_sort_key(text, text) to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 2. Friends, by name
-- ---------------------------------------------------------------------------------------------

drop function public.get_friends();

-- Accepted friends of the current user ordered by (sort_key, user_id), byte-wise; the page after
-- (p_after_sort_key, p_after_id) when given.
create function public.get_friends(
    p_after_sort_key text default null,
    p_after_id uuid default null,
    p_limit integer default 50
)
returns table (
    user_id uuid,
    sort_key text,
    username text,
    display_name text,
    avatar_url text
)
language sql
stable
security invoker
set search_path = ''
as $$
    select friend.id, friend.sort_key, friend.username, friend.display_name, friend.avatar_url
    from (
        select
            p.id,
            public.profile_sort_key(p.display_name, p.username) collate "C" as sort_key,
            p.username,
            p.display_name,
            p.avatar_url
        from public.friendships f
        join public.profiles p
          on p.id = case when f.requester_id = (select auth.uid()) then f.addressee_id else f.requester_id end
        where (select auth.uid()) in (f.requester_id, f.addressee_id)
          and f.status = 'accepted'
    ) friend
    where p_after_sort_key is null
       or (friend.sort_key, friend.id) > (
           p_after_sort_key collate "C",
           coalesce(p_after_id, '00000000-0000-0000-0000-000000000000'::uuid)
       )
    order by friend.sort_key, friend.id
    limit least(greatest(coalesce(p_limit, 50), 1), 100);
$$;

-- ---------------------------------------------------------------------------------------------
-- 3. Incoming friend requests, newest first
-- ---------------------------------------------------------------------------------------------

drop function public.get_incoming_friend_requests();

create index friendships_incoming_pending_idx
    on public.friendships (addressee_id, created_at desc, id desc)
    where status = 'pending';

-- Pending requests addressed to the current user ordered by (sent_at desc, request_id desc); the page
-- after (p_before_sent_at, p_before_id) when given.
create function public.get_incoming_friend_requests(
    p_before_sent_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 50
)
returns table (
    request_id uuid,
    sent_at timestamptz,
    user_id uuid,
    username text,
    display_name text,
    avatar_url text
)
language sql
stable
security invoker
set search_path = ''
as $$
    select f.id, f.created_at, p.id, p.username, p.display_name, p.avatar_url
    from public.friendships f
    join public.profiles p on p.id = f.requester_id
    where f.addressee_id = (select auth.uid())
      and f.status = 'pending'
      and (
          p_before_sent_at is null
          or (f.created_at, f.id) < (p_before_sent_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
      )
    order by f.created_at desc, f.id desc
    limit least(greatest(coalesce(p_limit, 50), 1), 100);
$$;

-- ---------------------------------------------------------------------------------------------
-- 4. Conversations, most recent activity first
-- ---------------------------------------------------------------------------------------------

drop function public.get_my_conversations(uuid);

-- Direct conversations of the current user (or only [p_conversation_id]) with the other participant,
-- a preview of the last message and the number of unread messages (capped at 100), ordered by
-- (coalesce(last_message_at, created_at) desc, id desc); the page after
-- (p_before_activity_at, p_before_id) when given.
--
-- The page is chosen first (`page`), so the per-row work (last message, unread count) is done for
-- at most p_limit conversations, however many the user has.
create function public.get_my_conversations(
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
    -- Text, caption or location name, shortened to 200 characters.
    last_message_body text,
    last_message_attachment_count integer,
    last_message_file_name text,
    last_message_duration_ms integer,
    last_message_created_at timestamptz,
    unread_count integer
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
            mine.last_read_at as my_last_read_at
        from public.conversation_participants mine
        join public.conversations c on c.id = mine.conversation_id and c.kind = 'direct'
        where mine.user_id = (select auth.uid())
          and (p_conversation_id is null or c.id = p_conversation_id)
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
        p.id,
        p.username,
        p.display_name,
        p.avatar_url,
        other.last_read_at,
        last_message.id,
        last_message.sender_id,
        last_message.kind,
        last_message.body,
        last_message.attachment_count,
        last_message.file_name,
        last_message.duration_ms,
        last_message.created_at,
        unread.total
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
              and (c.my_last_read_at is null or m.created_at > c.my_last_read_at)
            limit 100
        ) unread_messages
    ) unread
    order by c.activity_at desc, c.id desc;
$$;

-- ---------------------------------------------------------------------------------------------
-- 5. Privileges: RPCs are for signed-in users only
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.get_friends(text, uuid, integer) from public, anon;
revoke execute on function public.get_incoming_friend_requests(timestamptz, uuid, integer) from public, anon;
revoke execute on function public.get_my_conversations(uuid, timestamptz, uuid, integer) from public, anon;
grant execute on function public.get_friends(text, uuid, integer) to authenticated;
grant execute on function public.get_incoming_friend_requests(timestamptz, uuid, integer) to authenticated;
grant execute on function public.get_my_conversations(uuid, timestamptz, uuid, integer) to authenticated;
