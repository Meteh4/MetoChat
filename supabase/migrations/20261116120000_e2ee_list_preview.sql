-- Copyright MetoChat contributors.
-- ---------------------------------------------------------------------------------------------
-- 1. The chat list can say what a sealed message says (ADR 0048 §2.10)
-- ---------------------------------------------------------------------------------------------
-- A sealed row has no `body`: the server stores ciphertext only, so `last_message_body` is null and
-- the list could show nothing but "encrypted message" — honest, but not what a chat list is for.
-- The newest message's ciphertext, nonce and sender key id therefore travel with the row, and the
-- client opens them locally with the same primitive it uses for the timeline. The server still
-- cannot read a word of it; it only hands the addressee their own mail.
--
-- Nothing else changes: the RPC stays `security invoker`, so `messages` RLS decides who may read
-- the ciphertext, and the columns are null for every plaintext row (and for the null newest
-- message of an empty chat).
--
-- The return type is explicit, so one more column is a new signature: the function is dropped and
-- recreated. Old clients ignore keys they do not know (the DTO has defaults).
--
-- The group list keeps the plaintext-only shape: groups are not E2EE yet (ADR 0048 §2.4).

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
    -- Text, caption or location name, shortened to 200 characters. Null for a sealed row: the
    -- server holds ciphertext only (ADR 0048 §2.10).
    last_message_body text,
    -- The sealed preview of the newest message: the client opens it locally, so the chat list can
    -- show what the message says without the server ever reading it (ADR 0048 §2.10).
    last_message_ciphertext text,
    last_message_nonce text,
    last_message_sender_key_id text,
    last_message_is_encrypted boolean,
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
        last_message.ciphertext,
        last_message.nonce,
        last_message.sender_key_id,
        coalesce(last_message.is_encrypted, false),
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
            m.ciphertext,
            m.nonce,
            m.sender_key_id,
            m.is_encrypted,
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
    'The chat list of the signed-in user. A sealed newest message arrives as ciphertext, nonce and '
    'sender key id — the client opens it locally (ADR 0048 §2.10); last_message_mentions_me tells '
    'whether it calls them by name (ADR 0040).';
