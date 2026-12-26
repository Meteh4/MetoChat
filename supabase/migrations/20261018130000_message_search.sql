-- Copyright MetoChat contributors.
-- Search the messages of one conversation on the server.
--
-- The message list is keyset-paginated (`get_messages`) and the device holds only the pages it has
-- shown, so a search over what is stored would silently miss everything older (PROJECT_RULES §8.4,
-- R-PAGE-2). `search_messages` therefore takes the term from the search field and returns a page of
-- the matches in the same `(created_at, id)` order as `get_messages`: the matches are a filtered
-- subset of the timeline, so a page continues exactly where the previous one ended.
--
-- Only the text of a message matches — `body`, which is the text of a text message and the caption
-- of an attachment (`message_details`), never an attachment itself. A message deleted for everyone
-- has no body and is out; a message the signed-in user deleted for themselves, or that is older than
-- their "delete chat", is skipped exactly as `get_messages` skips it.

-- Trigram index, so `body ilike '%…%'` stays fast in a conversation with a long history. Best
-- effort like the friend search: without `pg_trgm` the query returns the same rows, just slower.
do $$
begin
    if exists (select 1 from pg_extension where extname = 'pg_trgm') then
        create index if not exists messages_body_trgm_idx
            on public.messages using gin (body extensions.gin_trgm_ops);
    end if;
exception when others then
    raise warning 'Trigram index for message search could not be created: %', sqlerrm;
end;
$$;

-- One page of the messages of `p_conversation_id` whose text matches `p_query`, newest first: the
-- newest matches, or — with a cursor (both values of the oldest match loaded so far) — the page
-- right before them. The visibility rules are `get_messages`': the caller must be a participant,
-- and their deleted-for-me rows and cleared history are skipped.
create function public.search_messages(
    p_conversation_id uuid,
    p_query text,
    p_before_created_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 30
)
returns setof public.message_details
language sql
stable
security invoker
set search_path = ''
as $$
    with search as (
        -- The term is what the search field sends: trimmed, never longer than it allows.
        select left(btrim(coalesce(p_query, '')), 64) as term
    ),
    pattern as (
        -- `\`, `%` and `_` are wildcards to `like`; searching for them is not what the user meant.
        select replace(replace(replace(search.term, '\', '\\'), '%', '\%'), '_', '\_') as escaped
        from search
        where search.term <> ''
    )
    select d.*
    from public.message_details d
    join public.conversation_participants me
      on me.conversation_id = d.conversation_id
     and me.user_id = (select auth.uid())
    where d.conversation_id = p_conversation_id
      and d.deleted_at is null
      and d.body is not null
      and (me.cleared_at is null or d.created_at > me.cleared_at)
      and not exists (
          select 1
          from public.message_hidden h
          where h.user_id = me.user_id
            and h.message_id = d.id
      )
      -- An empty term leaves `pattern` without a row, and the match below is then null for every
      -- message: searching for nothing returns nothing (the list itself is what to show).
      and d.body ilike ('%' || (select escaped from pattern) || '%') escape '\'
      and (
          p_before_created_at is null
          or (d.created_at, d.id) < (
              p_before_created_at,
              coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid)
          )
      )
    order by d.created_at desc, d.id desc
    limit least(greatest(coalesce(p_limit, 30), 1), 100);
$$;

comment on function public.search_messages(uuid, text, timestamptz, uuid, integer) is
    'Messages of one conversation whose text (or caption) contains p_query, newest first and '
    'keyset-paginated; the same visibility rules as get_messages.';

revoke execute on function public.search_messages(uuid, text, timestamptz, uuid, integer) from public, anon;
grant execute on function public.search_messages(uuid, text, timestamptz, uuid, integer) to authenticated;
