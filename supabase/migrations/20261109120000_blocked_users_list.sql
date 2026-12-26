-- Copyright MetoChat contributors.
-- The Profile tab's "Blocked accounts" glass sheet (ADR 0029 §3, second amendment).
--
-- A block is private and one-directional: only the blocker may read the row. The management sheet
-- therefore lists **outgoing** blocks only — the rows the signed-in user created that are still
-- active. Lifted blocks keep their row with `unblocked_at` set, so they are filtered out here.

-- ---------------------------------------------------------------------------------------------
-- 1. Keyset index
-- ---------------------------------------------------------------------------------------------

-- The sheet reads newest blocks first in pages. The total order is (created_at, blocked_id), both
-- descending (R-PAGE-1); the partial index covers only active blocks, which is all the RPC reads.
create index if not exists user_blocks_blocker_active_recent_idx
    on public.user_blocks (blocker_id, created_at desc, blocked_id desc)
    where unblocked_at is null;

-- ---------------------------------------------------------------------------------------------
-- 2. The list RPC
-- ---------------------------------------------------------------------------------------------

-- One page of the accounts the caller has blocked, newest first. `security invoker` is deliberate:
-- the existing `user_blocks` SELECT policy ("Users can read whom they blocked") already scopes the
-- rows to `auth.uid()`, so the function cannot be used to enumerate somebody else's blocks. The
-- join to `profiles` is readable by every signed-in user, like `get_friends`. An anonymous caller
-- has `auth.uid() = null` and receives no rows.
create or replace function public.get_blocked_users(
    p_before_created_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 50
)
returns table (
    user_id uuid,
    username text,
    display_name text,
    avatar_url text,
    created_at timestamptz
)
language sql
stable
security invoker
set search_path = ''
as $$
    select p.id, p.username, p.display_name, p.avatar_url, b.created_at
    from public.user_blocks b
    join public.profiles p on p.id = b.blocked_id
    where b.blocker_id = (select auth.uid())
      and b.unblocked_at is null
      and (
        p_before_created_at is null
        or b.created_at < p_before_created_at
        or (
          b.created_at = p_before_created_at
          and p_before_id is not null
          and b.blocked_id < p_before_id
        )
      )
    order by b.created_at desc, b.blocked_id desc
    limit greatest(1, least(coalesce(p_limit, 50), 100));
$$;

comment on function public.get_blocked_users(timestamptz, uuid, integer) is
    'Keyset page of the caller''s active outgoing blocks, newest first; used by the Profile tab''s blocked-accounts sheet.';

-- The other social RPCs are granted to authenticated only; here the default PUBLIC grant is
-- revoked explicitly as well, because the function names people the caller blocked (§17).
revoke all on function public.get_blocked_users(timestamptz, uuid, integer) from public, anon;
grant execute on function public.get_blocked_users(timestamptz, uuid, integer) to authenticated;
