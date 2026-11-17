-- P03-049: bound the group-commit event read, and make an empty page the only "caught up" signal.
--
-- The deployed `get_mls_group_commit_events(p_conversation_id, p_after_epoch)` returned
--     where e.epoch > greatest(coalesce(p_after_epoch, 0), 0) order by e.epoch asc
-- with no row cap and no byte cap. The row count is not small by accident: it is the number of epochs above the
-- caller's local epoch, which grows with membership churn for the whole lifetime of a conversation (the table's
-- own header says as much), and each row carries a Commit *and* a Welcome, each allowed up to 6,000,000
-- characters by the table's CHECK. So the response size was a function of how long a group had lived and how
-- many devices had joined and left — precisely the "response size grows with group history" this box names. The
-- table itself is unreachable from clients (RLS on, 0 policies, no grants), so this RPC is the only way to
-- read it, which is why the bound has to live here and not in a caller.
--
-- Why paging rather than a flat refusal, unlike P03-021a. `accept_mls_group_commit` requires
-- `epoch = current + 1`, so the event rows of a group are contiguous and every intermediate epoch is a Commit a
-- member must actually process — an OpenMLS group state cannot skip forward. A reader that is six months behind
-- therefore genuinely needs six months of events, and refusing the whole read would strand the device forever
-- with no local repair (the directory read has no such constraint: dropping a row there was fixable by the next
-- sync, this is not). What must never happen — the failure P03-021a was closed for, and the second half of this
-- box's acceptance — is a *truncated* list read as *complete*. So the RPC now returns one bounded page and the
-- caller loops until a page comes back empty: "no rows above my epoch" is the only completeness signal, and a
-- full page or a byte-cut page cannot be mistaken for one.
--
-- Both caps are about one response, never about the table:
--   * `max_page` (64) bounds how many events one call can return; the client asks for 32 per call by default.
--   * `max_response_bytes` (8 MiB of base64 text) bounds what one call can put on the wire, because the row
--     count alone says nothing when a Welcome may hold up to 64 KeyPackages.
-- The byte budget sums `char_length(e.commit) + char_length(e.welcome)` with no `coalesce`, and that is safe for
-- a measured reason: both columns are `attnotnull = true` in this project's `pg_attribute` for
-- `mls_group_commit_events`. A nullable column would turn the bound into a hole rather than a shortcut — a NULL
-- length makes `running_bytes` NULL, `NULL <= max_response_bytes` is false, and a row in the middle of a page
-- would vanish while looking like a cap. If either column ever becomes nullable, these sums need `coalesce(…, 0)`
-- and `tools/verify-mls-group-commit-paging.py` should grow a rule for it.
--
-- The `or o.page_row = 1` clause is deliberate and load-bearing: if the single oldest unread event is itself larger than
-- the byte budget, it still has to come back, otherwise the reader's cursor can never advance and the group is
-- unsyncable forever. A page can therefore exceed 8 MiB by one oversized row — bounded by the table's own CHECK
-- — which is the cheaper failure than a permanently stuck member.
--
-- Measured on a scratch clone (dev project, dropped afterwards): 200 events of 1.2 MB each, `p_limit` 32 and 64
-- both returned **6 rows / 7,200,000 bytes** (the byte cap binds first, a 7th row would have been 8.4 MB),
-- `p_limit` 4 returned 4, and the cursor semantics are exact (`p_after_epoch` 100 → first row epoch 101).
-- A page whose *first* row alone is 18 MB returned that row, so a large legitimate Commit cannot strand a member;
-- with the same 18 MB row *second* in the page, the page stopped at 1 row and the next page returned it; above the
-- newest epoch the read returned **0 rows**, which is the only caught-up signal. `p_limit` 65 raised `EE029`.
--
-- `p_limit` out of range raises `EE029` rather than being clamped: a caller that asks for 10,000 rows has a bug,
-- and quietly serving it 64 would hide the bug while keeping the response large.

-- Changing the argument list is NOT a replacement in PostgreSQL: `create or replace` with a different signature
-- leaves the old two-argument function in place and adds a second overload, and two overloads that both accept
-- `p_conversation_id` make every named-parameter REST call ambiguous. Measured on this project against a scratch
-- clone: with both signatures present, `select … from tmp_page(p_conversation_id => …)` fails
-- `42725: function … is not unique / Could not choose a best candidate function` — which is exactly what a
-- PostgREST RPC call becomes. The failure mode P03-093's `create or replace` note was about, so the old signature
-- is dropped first, inside the same migration transaction, and no moment exists in which a client sees both.
drop function if exists public.get_mls_group_commit_events(uuid, bigint);

create or replace function public.get_mls_group_commit_events(
    p_conversation_id uuid,
    p_after_epoch bigint default 0,
    p_limit integer default 32
) returns table (
    receipt_id uuid,
    group_id text,
    epoch bigint,
    commit text,
    commit_hash text,
    welcome text,
    sender_user_id uuid,
    sender_device_id text,
    recipient_device_ids text[],
    accepted_at timestamptz
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    max_page constant integer := 64;
    max_response_bytes constant bigint := 8388608;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;

    if p_limit is null or p_limit < 1 or p_limit > max_page then
        raise exception 'group_commit_page_invalid' using errcode = 'EE029';
    end if;

    if not exists (
        select 1 from public.conversation_participants cp
        join public.conversations c on c.id = cp.conversation_id
        where cp.conversation_id = p_conversation_id
          and cp.user_id = me
          and c.kind = 'group'
          and c.group_e2ee_enabled
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    return query
    select o.id, o.group_id, o.epoch, o.commit, o.commit_hash, o.welcome,
           o.sender_user_id, o.sender_device_id, o.recipient_device_ids, o.accepted_at
      from (
        select e.id, e.group_id, e.epoch, e.commit, e.commit_hash, e.welcome,
               e.sender_user_id, e.sender_device_id, e.recipient_device_ids, e.accepted_at,
               row_number() over (order by e.epoch asc) as page_row,
               sum(char_length(e.commit) + char_length(e.welcome))
                   over (order by e.epoch asc rows between unbounded preceding and current row) as running_bytes
          from public.mls_group_commit_events e
         where e.conversation_id = p_conversation_id
           and e.epoch > greatest(coalesce(p_after_epoch, 0), 0)
      ) o
     where o.page_row <= p_limit
       and (o.running_bytes <= max_response_bytes or o.page_row = 1)
     order by o.epoch asc;
end;
$$;

-- `create or replace` keeps the existing privileges, but the widening of the signature adds a third overload
-- argument, so restate the grant explicitly: this is a per-page read of other members' commits, and the only
-- caller that may hold it is an authenticated participant gated above.
revoke all on function public.get_mls_group_commit_events(uuid, bigint, integer) from public, anon, authenticated;
grant execute on function public.get_mls_group_commit_events(uuid, bigint, integer) to authenticated;

comment on function public.get_mls_group_commit_events(uuid, bigint, integer) is
    'Bounded page of MLS group Commit events above p_after_epoch for one caller (P03-049). At most max_page '
    'rows and roughly max_response_bytes of payload per call, oldest epoch first; a lone oversized first row '
    'is returned anyway so the caller''s cursor can advance. An empty result means the caller is caught up; a '
    'non-empty result means it must ask again. p_limit outside 1..max_page raises EE029.';

notify pgrst, 'reload schema';
