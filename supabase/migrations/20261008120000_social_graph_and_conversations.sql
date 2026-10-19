-- Copyright MetoChat contributors.
-- Social graph (usernames, friendships), direct conversations and online presence.
--
-- Design notes:
-- * Clients only READ these tables (RLS-scoped). Every write goes through a SECURITY DEFINER
--   RPC below, so invariants (no self-friendship, friends-only chats, one direct chat per pair)
--   are enforced atomically on the server and cannot be bypassed by a modified client.
-- * Domain errors are raised with custom SQLSTATE codes (class "MC") that the app maps to typed
--   errors. Keep them in sync with `core/data/.../common/RemoteErrorCodes.kt`:
--     MC001 user_not_found        MC002 cannot_add_self      MC003 already_friends
--     MC004 request_already_sent  MC005 request_not_found    MC006 not_friends
--     MC401 not_authenticated

-- ---------------------------------------------------------------------------------------------
-- 1. Usernames
-- ---------------------------------------------------------------------------------------------

-- Lower-case handle used to find people ("@username"). Generated on sign-up, editable later.
alter table public.profiles add column username text;

-- Turns any text (display name, e-mail local part, ...) into a valid username base:
-- "René Claire" -> "rene_claire", "jane.doe-92" -> "jane_doe_92". At most 15 characters, so a
-- "_1234" suffix still fits the 20-character limit. Returns null when fewer than 3 characters remain.
create function public.username_base(seed text)
returns text
language sql
immutable
set search_path = ''
as $$
    select nullif(
        left(
            trim(both '_' from regexp_replace(
                regexp_replace(
                    lower(translate(
                        coalesce(seed, ''),
                        'ÇĞİIÖŞÜÂÎÛÉÈÊËÁÀÄÍÌÏÓÒÔÚÙÑçğıöşüâîûéèêëáàäíìïóòôúùñß',
                        'CGIIOSUAIUEEEEAAAIIIOOOUUNcgiosuaiueeeeaaaiiiooouuns'
                    )),
                    '[^a-z0-9]+', '_', 'g'      -- spaces, dots, dashes, ... become one underscore
                ),
                '_+', '_', 'g'
            )),
            15
        ),
        ''
    )
$$;

-- A free username derived from [seed]: the clean base when it is still available ("mete_bordo"),
-- otherwise the base plus a random 4-digit suffix ("mete_bordo_4821").
create function public.generate_username(seed text)
returns text
language plpgsql
volatile
set search_path = ''
as $$
declare
    base text := trim(both '_' from public.username_base(seed));
    candidate text;
begin
    if base is null or char_length(base) < 3 then
        base := 'user';
    elsif not exists (select 1 from public.profiles where username = base) then
        return base;
    end if;
    loop
        candidate := base || '_' || lpad(floor(random() * 10000)::int::text, 4, '0');
        exit when not exists (select 1 from public.profiles where username = candidate);
    end loop;
    return candidate;
end;
$$;

revoke execute on function public.username_base(text) from public, anon, authenticated;
revoke execute on function public.generate_username(text) from public, anon, authenticated;

-- Existing accounts, oldest first (so they get the clean names): display name, else e-mail.
do $$
declare
    account record;
begin
    for account in
        select p.id, coalesce(p.display_name, split_part(u.email, '@', 1)) as seed
        from public.profiles p
        left join auth.users u on u.id = p.id
        where p.username is null
        order by p.created_at, p.id
    loop
        update public.profiles
        set username = public.generate_username(account.seed)
        where id = account.id;
    end loop;
end;
$$;

alter table public.profiles
    alter column username set not null,
    add constraint profiles_username_format check (username ~ '^[a-z0-9_]{3,20}$'),
    add constraint profiles_username_key unique (username);

-- Profile creation on sign-up now also assigns a username. Two simultaneous sign-ups may pick the
-- same free name; the loser of that race simply retries with a new one.
create or replace function public.handle_new_user()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    raw_name text := nullif(trim(coalesce(
        new.raw_user_meta_data ->> 'display_name',
        new.raw_user_meta_data ->> 'full_name',
        new.raw_user_meta_data ->> 'name'
    )), '');
    seed text := coalesce(raw_name, split_part(new.email, '@', 1));
    attempt int := 0;
    violated_constraint text;
begin
    loop
        begin
            insert into public.profiles (id, display_name, avatar_url, username)
            values (
                new.id,
                case when char_length(raw_name) between 2 and 32 then raw_name else null end,
                new.raw_user_meta_data ->> 'avatar_url',
                public.generate_username(seed)
            );
            return new;
        exception when unique_violation then
            get stacked diagnostics violated_constraint = constraint_name;
            attempt := attempt + 1;
            if violated_constraint <> 'profiles_username_key' or attempt >= 5 then
                raise;
            end if;
        end;
    end loop;
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- 2. Friendships
-- ---------------------------------------------------------------------------------------------

create type public.friendship_status as enum ('pending', 'accepted', 'declined');

create table public.friendships (
    id uuid primary key default gen_random_uuid(),
    requester_id uuid not null references public.profiles (id) on delete cascade,
    addressee_id uuid not null references public.profiles (id) on delete cascade,
    status public.friendship_status not null default 'pending',
    created_at timestamptz not null default now(),
    responded_at timestamptz,
    constraint friendships_not_self check (requester_id <> addressee_id)
);

comment on table public.friendships is
    'One row per user pair. Declined rows are kept (and reused) so changes stay UPDATE events for Realtime.';

-- At most one row per unordered pair.
create unique index friendships_pair_key
    on public.friendships (least(requester_id, addressee_id), greatest(requester_id, addressee_id));
create index friendships_addressee_status_idx on public.friendships (addressee_id, status);
create index friendships_requester_status_idx on public.friendships (requester_id, status);

alter table public.friendships enable row level security;

create policy "Users can read their own friendships"
    on public.friendships for select
    to authenticated
    using ((select auth.uid()) in (requester_id, addressee_id));

-- Sends a friend request. If the other user already asked us, the friendship is accepted instead.
-- Returns the resulting status ('pending' or 'accepted').
create function public.send_friend_request(p_addressee_id uuid)
returns public.friendship_status
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    existing public.friendships%rowtype;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_addressee_id = me then
        raise exception 'cannot_add_self' using errcode = 'MC002';
    end if;
    if not exists (select 1 from public.profiles where id = p_addressee_id) then
        raise exception 'user_not_found' using errcode = 'MC001';
    end if;

    select * into existing
    from public.friendships
    where least(requester_id, addressee_id) = least(me, p_addressee_id)
      and greatest(requester_id, addressee_id) = greatest(me, p_addressee_id)
    for update;

    if not found then
        insert into public.friendships (requester_id, addressee_id) values (me, p_addressee_id);
        return 'pending';
    end if;

    if existing.status = 'accepted' then
        raise exception 'already_friends' using errcode = 'MC003';
    end if;

    if existing.status = 'pending' then
        if existing.requester_id = me then
            raise exception 'request_already_sent' using errcode = 'MC004';
        end if;
        update public.friendships
        set status = 'accepted', responded_at = now()
        where id = existing.id;
        return 'accepted';
    end if;

    -- Declined earlier: reuse the row as a fresh request from the current user.
    update public.friendships
    set requester_id = me,
        addressee_id = p_addressee_id,
        status = 'pending',
        created_at = now(),
        responded_at = null
    where id = existing.id;
    return 'pending';
end;
$$;

-- Accepts or declines a pending request addressed to the current user.
create function public.respond_to_friend_request(p_request_id uuid, p_accept boolean)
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
    set status = case when p_accept then 'accepted'::public.friendship_status
                      else 'declined'::public.friendship_status end,
        responded_at = now()
    where id = p_request_id
      and addressee_id = me
      and status = 'pending';

    if not found then
        raise exception 'request_not_found' using errcode = 'MC005';
    end if;
end;
$$;

-- Pending requests addressed to the current user, newest first.
create function public.get_incoming_friend_requests()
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
    order by f.created_at desc;
$$;

-- Accepted friends of the current user, alphabetically.
create function public.get_friends()
returns table (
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
    select p.id, p.username, p.display_name, p.avatar_url
    from public.friendships f
    join public.profiles p
      on p.id = case when f.requester_id = (select auth.uid()) then f.addressee_id else f.requester_id end
    where (select auth.uid()) in (f.requester_id, f.addressee_id)
      and f.status = 'accepted'
    order by coalesce(p.display_name, p.username);
$$;

-- ---------------------------------------------------------------------------------------------
-- 3. Conversations
-- ---------------------------------------------------------------------------------------------

create type public.conversation_kind as enum ('direct', 'group');

create table public.conversations (
    id uuid primary key default gen_random_uuid(),
    kind public.conversation_kind not null,
    -- "<smaller uuid>:<larger uuid>" for direct chats; guarantees one direct chat per pair.
    direct_key text unique,
    title text check (title is null or char_length(title) between 1 and 64),
    created_by uuid references public.profiles (id) on delete set null,
    created_at timestamptz not null default now(),
    -- Bumped by the messages feature; drives the chat list order.
    last_message_at timestamptz,
    constraint conversations_direct_key_matches_kind check ((kind = 'direct') = (direct_key is not null))
);

create table public.conversation_participants (
    conversation_id uuid not null references public.conversations (id) on delete cascade,
    user_id uuid not null references public.profiles (id) on delete cascade,
    joined_at timestamptz not null default now(),
    primary key (conversation_id, user_id)
);

create index conversation_participants_user_id_idx on public.conversation_participants (user_id);

alter table public.conversations enable row level security;
alter table public.conversation_participants enable row level security;

-- SECURITY DEFINER so policies on conversation_participants can use it without recursing.
create function public.is_conversation_participant(p_conversation_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (
        select 1
        from public.conversation_participants
        where conversation_id = p_conversation_id
          and user_id = (select auth.uid())
    );
$$;

revoke execute on function public.is_conversation_participant(uuid) from public, anon;
grant execute on function public.is_conversation_participant(uuid) to authenticated;

create policy "Participants can read their conversations"
    on public.conversations for select
    to authenticated
    using (public.is_conversation_participant(id));

create policy "Participants can read the members of their conversations"
    on public.conversation_participants for select
    to authenticated
    using (public.is_conversation_participant(conversation_id));

-- Returns the direct conversation with a friend, creating it (and both memberships) if needed.
create function public.create_direct_conversation(p_friend_id uuid)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    pair_key text;
    v_conversation_id uuid;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_friend_id = me then
        raise exception 'cannot_add_self' using errcode = 'MC002';
    end if;
    if not exists (
        select 1
        from public.friendships
        where status = 'accepted'
          and least(requester_id, addressee_id) = least(me, p_friend_id)
          and greatest(requester_id, addressee_id) = greatest(me, p_friend_id)
    ) then
        raise exception 'not_friends' using errcode = 'MC006';
    end if;

    pair_key := least(me, p_friend_id)::text || ':' || greatest(me, p_friend_id)::text;

    insert into public.conversations (kind, direct_key, created_by)
    values ('direct', pair_key, me)
    on conflict (direct_key) do nothing
    returning id into v_conversation_id;

    if v_conversation_id is null then
        select id into v_conversation_id from public.conversations where direct_key = pair_key;
    end if;

    insert into public.conversation_participants (conversation_id, user_id)
    values (v_conversation_id, me), (v_conversation_id, p_friend_id)
    on conflict do nothing;

    return v_conversation_id;
end;
$$;

-- Direct conversations of the current user with the other participant's profile, most recent first.
create function public.get_my_conversations()
returns table (
    conversation_id uuid,
    created_at timestamptz,
    last_message_at timestamptz,
    peer_id uuid,
    peer_username text,
    peer_display_name text,
    peer_avatar_url text
)
language sql
stable
security invoker
set search_path = ''
as $$
    select c.id, c.created_at, c.last_message_at, p.id, p.username, p.display_name, p.avatar_url
    from public.conversation_participants mine
    join public.conversations c on c.id = mine.conversation_id and c.kind = 'direct'
    join public.conversation_participants other
      on other.conversation_id = c.id and other.user_id <> mine.user_id
    join public.profiles p on p.id = other.user_id
    where mine.user_id = (select auth.uid())
    order by coalesce(c.last_message_at, c.created_at) desc;
$$;

-- RPCs are for signed-in users only.
revoke execute on function public.send_friend_request(uuid) from public, anon;
revoke execute on function public.respond_to_friend_request(uuid, boolean) from public, anon;
revoke execute on function public.get_incoming_friend_requests() from public, anon;
revoke execute on function public.get_friends() from public, anon;
revoke execute on function public.create_direct_conversation(uuid) from public, anon;
revoke execute on function public.get_my_conversations() from public, anon;
grant execute on function public.send_friend_request(uuid) to authenticated;
grant execute on function public.respond_to_friend_request(uuid, boolean) to authenticated;
grant execute on function public.get_incoming_friend_requests() to authenticated;
grant execute on function public.get_friends() to authenticated;
grant execute on function public.create_direct_conversation(uuid) to authenticated;
grant execute on function public.get_my_conversations() to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 4. Realtime
-- ---------------------------------------------------------------------------------------------

-- Postgres Changes (RLS-filtered per subscriber) tell the app when to refetch its lists.
alter publication supabase_realtime add table public.friendships, public.conversation_participants;

-- Online status uses the private Presence channel "online-users" (Realtime Authorization).
create policy "Signed-in users can receive online presence"
    on realtime.messages for select
    to authenticated
    using ((select realtime.topic()) = 'online-users' and realtime.messages.extension = 'presence');

create policy "Signed-in users can share their online presence"
    on realtime.messages for insert
    to authenticated
    with check ((select realtime.topic()) = 'online-users' and realtime.messages.extension = 'presence');
