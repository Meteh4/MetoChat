-- Copyright MetoChat contributors.
-- User relationships for the contact info screen (ADR 0029): blocking, reporting, unfriending,
-- and one query that tells a user where they stand with another.
--
-- A block is one-directional and private: the blocked user is never told. While either user has
-- blocked the other, direct messages between them are refused, no friend request passes between
-- them and no direct conversation is created; pending requests between them are declined when the
-- block is made. Group messages are not affected (a group is the group's business).
--
-- Blocks are rows that are switched off, never deleted, so changes reach Realtime as UPDATE
-- events, which RLS filters per subscriber (DELETE events carry only the key).

-- ---------------------------------------------------------------------------------------------
-- 1. Blocks
-- ---------------------------------------------------------------------------------------------

create table public.user_blocks (
    blocker_id uuid not null references public.profiles (id) on delete cascade,
    blocked_id uuid not null references public.profiles (id) on delete cascade,
    created_at timestamptz not null default now(),
    -- Set when the block is lifted; the row stays (see above) and is reused by a new block.
    unblocked_at timestamptz,
    primary key (blocker_id, blocked_id),
    constraint user_blocks_not_self check (blocker_id <> blocked_id)
);

comment on table public.user_blocks is
    'One row per (blocker, blocked) pair; a lifted block keeps its row with unblocked_at set, so changes stay UPDATE events for Realtime.';

create index user_blocks_blocked_active_idx on public.user_blocks (blocked_id) where unblocked_at is null;

alter table public.user_blocks enable row level security;

-- Only the blocker sees a block; the blocked user is never told.
create policy "Users can read whom they blocked"
    on public.user_blocks for select
    to authenticated
    using (blocker_id = (select auth.uid()));

alter publication supabase_realtime add table public.user_blocks;

-- Whether either of two users has blocked the other.
create function public.users_block_each_other(p_user_a uuid, p_user_b uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (
        select 1
        from public.user_blocks b
        where b.unblocked_at is null
          and ((b.blocker_id = p_user_a and b.blocked_id = p_user_b)
            or (b.blocker_id = p_user_b and b.blocked_id = p_user_a))
    );
$$;

-- Blocks a user: nothing passes between the two until the block is lifted. Pending friend
-- requests between them are declined; an accepted friendship is left as it is (unblocking
-- brings the two back to where they were). Idempotent.
create function public.block_user(p_user_id uuid)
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
    if p_user_id = me then
        raise exception 'cannot_add_self' using errcode = 'MC002';
    end if;
    if not exists (select 1 from public.profiles where id = p_user_id) then
        raise exception 'user_not_found' using errcode = 'MC001';
    end if;

    insert into public.user_blocks as b (blocker_id, blocked_id)
    values (me, p_user_id)
    on conflict (blocker_id, blocked_id) do update
        set created_at = now(), unblocked_at = null
        where b.unblocked_at is not null;

    update public.friendships
    set status = 'declined', responded_at = now()
    where status = 'pending'
      and least(requester_id, addressee_id) = least(me, p_user_id)
      and greatest(requester_id, addressee_id) = greatest(me, p_user_id);
end;
$$;

-- Lifts a block the current user made. Idempotent.
create function public.unblock_user(p_user_id uuid)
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

    update public.user_blocks
    set unblocked_at = now()
    where blocker_id = me
      and blocked_id = p_user_id
      and unblocked_at is null;
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- 2. Enforcement: a block refuses direct messages, friend requests and new direct chats
-- ---------------------------------------------------------------------------------------------

-- Direct messages: refused while either user has blocked the other. send_message() is left as it
-- is (it is long and redefined by several migrations); the trigger guards every insert.
create function public.refuse_blocked_direct_message()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    other uuid;
begin
    select cp.user_id into other
    from public.conversation_participants cp
    join public.conversations c on c.id = cp.conversation_id
    where cp.conversation_id = new.conversation_id
      and c.kind = 'direct'
      and cp.user_id <> new.sender_id
    limit 1;

    if other is not null and public.users_block_each_other(new.sender_id, other) then
        raise exception 'user_blocked' using errcode = 'MC017';
    end if;
    return new;
end;
$$;

create trigger messages_refuse_blocked
    before insert on public.messages
    for each row execute function public.refuse_blocked_direct_message();

-- Friend requests and acceptances: refused while either user has blocked the other. Declining
-- and the block's own clean-up still pass.
create function public.refuse_blocked_friendship()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if new.status in ('pending', 'accepted')
       and (tg_op = 'INSERT' or new.status is distinct from old.status)
       and public.users_block_each_other(new.requester_id, new.addressee_id) then
        raise exception 'user_blocked' using errcode = 'MC017';
    end if;
    return new;
end;
$$;

create trigger friendships_refuse_blocked
    before insert or update on public.friendships
    for each row execute function public.refuse_blocked_friendship();

-- New direct conversations: refused while either user has blocked the other. An existing
-- conversation stays (its messages are refused above).
create function public.refuse_blocked_direct_conversation()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    other uuid;
begin
    select cp.user_id into other
    from public.conversation_participants cp
    join public.conversations c on c.id = cp.conversation_id
    where cp.conversation_id = new.conversation_id
      and c.kind = 'direct'
      and cp.user_id <> new.user_id
    limit 1;

    if other is not null and public.users_block_each_other(new.user_id, other) then
        raise exception 'user_blocked' using errcode = 'MC017';
    end if;
    return new;
end;
$$;

create trigger conversation_participants_refuse_blocked
    before insert on public.conversation_participants
    for each row execute function public.refuse_blocked_direct_conversation();

-- ---------------------------------------------------------------------------------------------
-- 3. Unfriending
-- ---------------------------------------------------------------------------------------------

-- Ends an accepted friendship. The row becomes 'declined' (kept, like answered requests, so the
-- change is an UPDATE event for both users' friend lists); either user may ask again later.
create function public.remove_friend(p_user_id uuid)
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

    update public.friendships
    set status = 'declined', responded_at = now()
    where status = 'accepted'
      and least(requester_id, addressee_id) = least(me, p_user_id)
      and greatest(requester_id, addressee_id) = greatest(me, p_user_id);
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- 4. Where the current user stands with another user
-- ---------------------------------------------------------------------------------------------

-- The friendship (none, pending — and who asked —, accepted) and whether the current user has
-- blocked the other. A block made by the other user is not revealed.
create function public.get_user_relationship(p_user_id uuid)
returns table (
    friendship_status public.friendship_status,
    requested_by_me boolean,
    request_id uuid,
    blocked_by_me boolean
)
language sql
stable
security definer
set search_path = ''
as $$
    select
        f.status,
        f.requester_id = auth.uid(),
        case when f.status = 'pending' then f.id end,
        exists (
            select 1 from public.user_blocks b
            where b.blocker_id = auth.uid() and b.blocked_id = p_user_id and b.unblocked_at is null
        )
    from (select 1) as one
    left join public.friendships f
        on f.status in ('pending', 'accepted')
       and least(f.requester_id, f.addressee_id) = least(auth.uid(), p_user_id)
       and greatest(f.requester_id, f.addressee_id) = greatest(auth.uid(), p_user_id)
    where auth.uid() is not null
    limit 1;
$$;

-- ---------------------------------------------------------------------------------------------
-- 5. Reports
-- ---------------------------------------------------------------------------------------------

create table public.user_reports (
    id uuid primary key default gen_random_uuid(),
    reporter_id uuid not null references public.profiles (id) on delete cascade,
    reported_id uuid not null references public.profiles (id) on delete cascade,
    reason text not null check (reason in ('spam', 'harassment', 'inappropriate', 'impersonation', 'other')),
    details text check (details is null or char_length(details) <= 500),
    -- The chat the report was made from, if any (for reviewing the messages).
    conversation_id uuid references public.conversations (id) on delete set null,
    created_at timestamptz not null default now(),
    constraint user_reports_not_self check (reporter_id <> reported_id)
);

comment on table public.user_reports is
    'Reports of users, written through report_user(); read by moderators with the service role only.';

create index user_reports_reported_idx on public.user_reports (reported_id, created_at desc);

-- No policies: clients neither read nor write the table directly.
alter table public.user_reports enable row level security;

-- Files a report. At most one report of the same user per day from the same reporter counts.
create function public.report_user(
    p_user_id uuid,
    p_reason text,
    p_details text default null,
    p_conversation_id uuid default null
)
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
    if p_user_id = me then
        raise exception 'cannot_add_self' using errcode = 'MC002';
    end if;
    if not exists (select 1 from public.profiles where id = p_user_id) then
        raise exception 'user_not_found' using errcode = 'MC001';
    end if;
    if exists (
        select 1 from public.user_reports r
        where r.reporter_id = me and r.reported_id = p_user_id and r.created_at > now() - interval '1 day'
    ) then
        return;
    end if;

    insert into public.user_reports (reporter_id, reported_id, reason, details, conversation_id)
    values (
        me,
        p_user_id,
        p_reason,
        nullif(btrim(coalesce(p_details, '')), ''),
        case
            when p_conversation_id is not null
                 and public.is_conversation_participant(p_conversation_id) then p_conversation_id
        end
    );
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- 6. Grants
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.users_block_each_other(uuid, uuid) from public, anon;
revoke execute on function public.block_user(uuid) from public, anon;
revoke execute on function public.unblock_user(uuid) from public, anon;
revoke execute on function public.remove_friend(uuid) from public, anon;
revoke execute on function public.get_user_relationship(uuid) from public, anon;
revoke execute on function public.report_user(uuid, text, text, uuid) from public, anon;
revoke execute on function public.refuse_blocked_direct_message() from public, anon;
revoke execute on function public.refuse_blocked_friendship() from public, anon;
revoke execute on function public.refuse_blocked_direct_conversation() from public, anon;

notify pgrst, 'reload schema';
