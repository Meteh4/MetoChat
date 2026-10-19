-- Copyright MetoChat contributors.
-- Search the friend list on the server.
--
-- The lists read `get_friends` page by page, and the device only holds the pages it has shown, so a
-- search that filters what is stored would silently miss friends that were never loaded (PROJECT_RULES
-- §8.4, R-PAGE-2). Searching is therefore a question for the server, and the keyset pagination stays
-- the same: the matches are a filtered subset of the same `(profile_sort_key, id)` order, so a page
-- continues exactly where the previous one ended.
--
-- `p_query` matches the username or the display name, case-insensitively, anywhere in the name
-- (`ilike '%…%'`), and `@` in front of it is dropped the same way the search fields do it. The
-- wildcards of the query itself are escaped, so a name containing `%` or `_` searches for that
-- character instead of matching everything.

-- Trigram indexes keep `ilike '%…%'` fast once there are many profiles. Not every installation can
-- install extensions (`pg_trgm` ships with Supabase, but a stripped local stack may miss it), so
-- both statements are best-effort: without them the search returns the same rows, just slower.
do $$
begin
    create extension if not exists pg_trgm with schema extensions;
exception when others then
    raise warning 'pg_trgm is not available; friend search will scan the table: %', sqlerrm;
end;
$$;

do $$
begin
    if exists (select 1 from pg_extension where extname = 'pg_trgm') then
        create index if not exists profiles_username_trgm_idx
            on public.profiles using gin (username extensions.gin_trgm_ops);
        create index if not exists profiles_display_name_trgm_idx
            on public.profiles using gin (display_name extensions.gin_trgm_ops);
    end if;
exception when others then
    raise warning 'Trigram indexes for friend search could not be created: %', sqlerrm;
end;
$$;

-- The old signature is gone for good: two `get_friends` would make PostgREST answer every call with
-- "function is not unique" (PGRST203).
drop function if exists public.get_friends(text, uuid, integer);

-- Accepted friends of the current user ordered by (sort_key, user_id), byte-wise; the page after
-- (p_after_sort_key, p_after_id) when given, and only those matching `p_query` when it is not blank.
create function public.get_friends(
    p_query text default null,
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
    with search as (
        -- The term is what the search fields send: trimmed, never longer than they allow.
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
    )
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
    where (
        -- No term (an empty row) means the whole list: that is the paging call.
        (select raw from pattern) is null
        or friend.username ilike ('%' || (select escaped from pattern) || '%') escape '\'
        or friend.display_name ilike ('%' || (select escaped from pattern) || '%') escape '\'
    )
      and (
          p_after_sort_key is null
          or (friend.sort_key, friend.id) > (
              p_after_sort_key collate "C",
              coalesce(p_after_id, '00000000-0000-0000-0000-000000000000'::uuid)
          )
      )
    order by friend.sort_key, friend.id
    limit least(greatest(coalesce(p_limit, 50), 1), 100);
$$;

comment on function public.get_friends(text, text, uuid, integer) is
    'Friends of the signed-in user, name-ordered, keyset-paginated; p_query filters by username or '
    'display name (substring, case-insensitive).';

revoke execute on function public.get_friends(text, text, uuid, integer) from public, anon;
grant execute on function public.get_friends(text, text, uuid, integer) to authenticated;
