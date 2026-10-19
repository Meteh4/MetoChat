-- Copyright MetoChat contributors.
-- Idempotently restore group conversation schema objects if migration history and schema drifted.
-- This includes the group RPCs, participant roles, triggers, and their privileges.

-- Group conversations: role-based membership, secure management RPCs and offline-list previews.
--
-- Group policy: the creator starts as an administrator; administrators can rename a group, add
-- friends, remove regular members and change roles. Members may leave. If the final administrator
-- leaves, the earliest remaining participant is promoted automatically.

-- ---------------------------------------------------------------------------------------------
-- 1. Participant roles
-- ---------------------------------------------------------------------------------------------

alter table public.conversation_participants
    add column if not exists role text not null default 'member';

alter table public.conversation_participants
    alter column role set default 'member';

update public.conversation_participants
set role = 'member'
where role is null;

alter table public.conversation_participants
    alter column role set not null;

do $$
begin
    if not exists (
        select 1
        from pg_constraint
        where conrelid = 'public.conversation_participants'::regclass
          and conname = 'conversation_participants_role_check'
    ) then
        alter table public.conversation_participants
            add constraint conversation_participants_role_check
            check (role in ('admin', 'member'));
    end if;
end;
$$;

update public.conversation_participants cp
set role = 'admin'
from public.conversations c
where c.id = cp.conversation_id
  and c.kind = 'group'
  and c.created_by = cp.user_id;

create index if not exists conversation_participants_group_role_idx
    on public.conversation_participants (conversation_id, role, joined_at, user_id);

-- ---------------------------------------------------------------------------------------------
-- 2. Group list and details
-- ---------------------------------------------------------------------------------------------

create or replace function public.get_my_group_conversations(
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
    last_message_body text,
    last_message_attachment_count integer,
    last_message_file_name text,
    last_message_duration_ms integer,
    last_message_created_at timestamptz,
    unread_count integer,
    last_message_deleted boolean,
    conversation_kind text,
    conversation_title text,
    current_user_role text,
    participants jsonb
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
            mine.role as my_role,
            mine.last_read_at as my_last_read_at,
            mine.cleared_at as my_cleared_at
        from public.conversation_participants mine
        join public.conversations c on c.id = mine.conversation_id and c.kind = 'group'
        where mine.user_id = (select auth.uid())
          and (p_conversation_id is null or c.id = p_conversation_id)
          and (
              p_conversation_id is not null
              or mine.hidden_at is null
              or c.last_message_at > mine.hidden_at
          )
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
        null::uuid,
        null::text,
        null::text,
        null::text,
        group_reads.last_read_at,
        last_message.id,
        last_message.sender_id,
        last_message.kind,
        last_message.body,
        last_message.attachment_count,
        last_message.file_name,
        last_message.duration_ms,
        last_message.created_at,
        unread.total,
        coalesce(last_message.is_deleted, false),
        'group'::text,
        conversation.title,
        c.my_role,
        members.participants
    from page c
    join public.conversations conversation on conversation.id = c.id
    left join lateral (
        select case
            when count(*) > 0 and count(participant.last_read_at) = count(*)
                then min(participant.last_read_at)
            else null
        end as last_read_at
        from public.conversation_participants participant
        where participant.conversation_id = c.id and participant.user_id <> c.my_id
    ) group_reads on true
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
    cross join lateral (
        select coalesce(
            jsonb_agg(
                jsonb_build_object(
                    'user_id', participant.user_id,
                    'username', profile.username,
                    'display_name', profile.display_name,
                    'avatar_url', profile.avatar_url,
                    'role', participant.role
                )
                order by participant.joined_at, participant.user_id
            ),
            '[]'::jsonb
        ) as participants
        from public.conversation_participants participant
        join public.profiles profile on profile.id = participant.user_id
        where participant.conversation_id = c.id
    ) members
    order by c.activity_at desc, c.id desc;
$$;

-- A new or existing group is listed for the current user, with the creator as its administrator.
create or replace function public.create_group_conversation(p_title text, p_member_ids uuid[])
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    normalized_title text := btrim(coalesce(p_title, ''));
    invited_count integer;
    v_conversation_id uuid;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if char_length(normalized_title) not between 1 and 64 then
        raise exception 'group_invalid_title' using errcode = 'MC012';
    end if;
    if p_member_ids is null or exists (
        select 1 from unnest(p_member_ids) as selected(user_id) where selected.user_id is null
    ) then
        raise exception 'group_member_required' using errcode = 'MC016';
    end if;

    select count(distinct selected.user_id)::integer
    into invited_count
    from unnest(p_member_ids) as selected(user_id)
    where selected.user_id <> me;

    if invited_count = 0 then
        raise exception 'group_member_required' using errcode = 'MC016';
    end if;
    if invited_count + 1 > 100 then
        raise exception 'group_too_many_members' using errcode = 'MC015';
    end if;
    if exists (
        select 1
        from (select distinct selected.user_id from unnest(p_member_ids) as selected(user_id)) chosen
        where chosen.user_id <> me
          and not exists (
              select 1
              from public.friendships friendship
              where friendship.status = 'accepted'
                and least(friendship.requester_id, friendship.addressee_id) = least(me, chosen.user_id)
                and greatest(friendship.requester_id, friendship.addressee_id) = greatest(me, chosen.user_id)
          )
    ) then
        raise exception 'not_friends' using errcode = 'MC006';
    end if;

    insert into public.conversations (kind, title, created_by)
    values ('group', normalized_title, me)
    returning id into v_conversation_id;

    insert into public.conversation_participants (conversation_id, user_id, role)
    values (v_conversation_id, me, 'admin');

    insert into public.conversation_participants (conversation_id, user_id, role)
    select v_conversation_id, chosen.user_id, 'member'
    from (select distinct selected.user_id from unnest(p_member_ids) as selected(user_id)) chosen
    where chosen.user_id <> me;

    return v_conversation_id;
end;
$$;

create or replace function public.rename_group_conversation(p_conversation_id uuid, p_title text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    normalized_title text := btrim(coalesce(p_title, ''));
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if char_length(normalized_title) not between 1 and 64 then
        raise exception 'group_invalid_title' using errcode = 'MC012';
    end if;
    perform 1 from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group'
    for update;
    if not found or not exists (
        select 1 from public.conversation_participants participant
        where participant.conversation_id = p_conversation_id and participant.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
    if not exists (
        select 1 from public.conversation_participants participant
        where participant.conversation_id = p_conversation_id
          and participant.user_id = me
          and participant.role = 'admin'
    ) then
        raise exception 'group_permission_denied' using errcode = 'MC013';
    end if;

    update public.conversations set title = normalized_title where id = p_conversation_id;
end;
$$;

create or replace function public.add_group_members(p_conversation_id uuid, p_member_ids uuid[])
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    new_member_count integer;
    existing_member_count integer;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    perform 1 from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group'
    for update;
    if not found or not exists (
        select 1 from public.conversation_participants participant
        where participant.conversation_id = p_conversation_id and participant.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
    if not exists (
        select 1 from public.conversation_participants participant
        where participant.conversation_id = p_conversation_id
          and participant.user_id = me
          and participant.role = 'admin'
    ) then
        raise exception 'group_permission_denied' using errcode = 'MC013';
    end if;
    if p_member_ids is null or exists (
        select 1 from unnest(p_member_ids) as selected(user_id) where selected.user_id is null
    ) then
        raise exception 'not_friends' using errcode = 'MC006';
    end if;

    select count(*)::integer into existing_member_count
    from public.conversation_participants participant
    where participant.conversation_id = p_conversation_id;

    select count(distinct selected.user_id)::integer
    into new_member_count
    from unnest(p_member_ids) as selected(user_id)
    where selected.user_id <> me
      and not exists (
          select 1 from public.conversation_participants participant
          where participant.conversation_id = p_conversation_id
            and participant.user_id = selected.user_id
      );

    if existing_member_count + new_member_count > 100 then
        raise exception 'group_too_many_members' using errcode = 'MC015';
    end if;
    if exists (
        select 1
        from (select distinct selected.user_id from unnest(p_member_ids) as selected(user_id)) chosen
        where chosen.user_id <> me
          and not exists (
              select 1 from public.conversation_participants participant
              where participant.conversation_id = p_conversation_id
                and participant.user_id = chosen.user_id
          )
          and not exists (
              select 1
              from public.friendships friendship
              where friendship.status = 'accepted'
                and least(friendship.requester_id, friendship.addressee_id) = least(me, chosen.user_id)
                and greatest(friendship.requester_id, friendship.addressee_id) = greatest(me, chosen.user_id)
          )
    ) then
        raise exception 'not_friends' using errcode = 'MC006';
    end if;

    insert into public.conversation_participants (conversation_id, user_id, role)
    select p_conversation_id, chosen.user_id, 'member'
    from (select distinct selected.user_id from unnest(p_member_ids) as selected(user_id)) chosen
    where chosen.user_id <> me
    on conflict (conversation_id, user_id) do nothing;
end;
$$;

create or replace function public.remove_group_member(p_conversation_id uuid, p_member_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    target_role text;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    perform 1 from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group'
    for update;
    if not found or not exists (
        select 1 from public.conversation_participants participant
        where participant.conversation_id = p_conversation_id and participant.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
    if not exists (
        select 1 from public.conversation_participants participant
        where participant.conversation_id = p_conversation_id
          and participant.user_id = me
          and participant.role = 'admin'
    ) or p_member_id = me then
        raise exception 'group_permission_denied' using errcode = 'MC013';
    end if;

    select participant.role into target_role
    from public.conversation_participants participant
    where participant.conversation_id = p_conversation_id and participant.user_id = p_member_id;
    if target_role is null then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
    if target_role = 'admin' then
        raise exception 'group_permission_denied' using errcode = 'MC013';
    end if;

    delete from public.conversation_participants
    where conversation_id = p_conversation_id and user_id = p_member_id;
end;
$$;

create or replace function public.set_group_member_role(p_conversation_id uuid, p_member_id uuid, p_role text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    target_role text;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_role is null or p_role not in ('admin', 'member') then
        raise exception 'group_permission_denied' using errcode = 'MC013';
    end if;
    perform 1 from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group'
    for update;
    if not found or not exists (
        select 1 from public.conversation_participants participant
        where participant.conversation_id = p_conversation_id and participant.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
    if not exists (
        select 1 from public.conversation_participants participant
        where participant.conversation_id = p_conversation_id
          and participant.user_id = me
          and participant.role = 'admin'
    ) then
        raise exception 'group_permission_denied' using errcode = 'MC013';
    end if;

    select participant.role into target_role
    from public.conversation_participants participant
    where participant.conversation_id = p_conversation_id and participant.user_id = p_member_id;
    if target_role is null then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
    if target_role = 'admin' and p_role = 'member'
       and (select count(*) from public.conversation_participants participant
            where participant.conversation_id = p_conversation_id and participant.role = 'admin') <= 1 then
        raise exception 'group_last_administrator' using errcode = 'MC014';
    end if;

    update public.conversation_participants
    set role = p_role
    where conversation_id = p_conversation_id and user_id = p_member_id;
end;
$$;

create or replace function public.leave_group_conversation(p_conversation_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    my_role text;
    next_admin uuid;
    participant_count integer;
    administrator_count integer;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    perform 1 from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group'
    for update;
    if not found then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    select participant.role into my_role
    from public.conversation_participants participant
    where participant.conversation_id = p_conversation_id and participant.user_id = me;
    if my_role is null then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    select count(*)::integer into participant_count
    from public.conversation_participants participant
    where participant.conversation_id = p_conversation_id;
    select count(*)::integer into administrator_count
    from public.conversation_participants participant
    where participant.conversation_id = p_conversation_id and participant.role = 'admin';

    if my_role = 'admin' and administrator_count <= 1 and participant_count > 1 then
        select participant.user_id into next_admin
        from public.conversation_participants participant
        where participant.conversation_id = p_conversation_id and participant.user_id <> me
        order by participant.joined_at, participant.user_id
        limit 1;
        update public.conversation_participants
        set role = 'admin'
        where conversation_id = p_conversation_id and user_id = next_admin;
    end if;

    delete from public.conversation_participants
    where conversation_id = p_conversation_id and user_id = me;

    if participant_count = 1 then
        delete from public.conversations where id = p_conversation_id;
    end if;
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- 3. Refresh lists when group metadata or membership changes
-- ---------------------------------------------------------------------------------------------

create or replace function public.handle_participant_inserted()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if exists (
        select 1 from public.conversations c
        where c.id = new.conversation_id and c.kind = 'group'
    ) then
        perform public.signal_conversation_participants(new.conversation_id);
    else
        perform public.broadcast_signal(
            'inbox:' || new.user_id,
            'conversations_changed',
            jsonb_build_object('conversation_id', new.conversation_id)
        );
    end if;
    return null;
end;
$$;

create or replace function public.handle_group_participant_deleted()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    perform public.broadcast_signal(
        'inbox:' || old.user_id,
        'conversations_changed',
        jsonb_build_object('conversation_id', old.conversation_id)
    );
    perform public.signal_conversation_participants(old.conversation_id);
    return null;
end;
$$;

drop trigger if exists conversation_participants_after_delete on public.conversation_participants;
create trigger conversation_participants_after_delete
    after delete on public.conversation_participants
    for each row execute function public.handle_group_participant_deleted();

create or replace function public.handle_group_role_changed()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    perform public.signal_conversation_participants(new.conversation_id);
    return null;
end;
$$;

drop trigger if exists conversation_participants_after_role_update on public.conversation_participants;
create trigger conversation_participants_after_role_update
    after update of role on public.conversation_participants
    for each row
    when (new.role is distinct from old.role)
    execute function public.handle_group_role_changed();

create or replace function public.handle_group_title_changed()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if new.kind = 'group' and new.title is distinct from old.title then
        perform public.signal_conversation_participants(new.id);
    end if;
    return null;
end;
$$;

drop trigger if exists conversations_after_group_title_update on public.conversations;
create trigger conversations_after_group_title_update
    after update of title on public.conversations
    for each row execute function public.handle_group_title_changed();

-- ---------------------------------------------------------------------------------------------
-- 4. Privileges
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer) from public, anon;
revoke execute on function public.create_group_conversation(text, uuid[]) from public, anon;
revoke execute on function public.rename_group_conversation(uuid, text) from public, anon;
revoke execute on function public.add_group_members(uuid, uuid[]) from public, anon;
revoke execute on function public.remove_group_member(uuid, uuid) from public, anon;
revoke execute on function public.set_group_member_role(uuid, uuid, text) from public, anon;
revoke execute on function public.leave_group_conversation(uuid) from public, anon;
revoke execute on function public.handle_participant_inserted() from public, anon, authenticated;
revoke execute on function public.handle_group_participant_deleted() from public, anon, authenticated;
revoke execute on function public.handle_group_role_changed() from public, anon, authenticated;
revoke execute on function public.handle_group_title_changed() from public, anon, authenticated;

grant execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer) to authenticated;
grant execute on function public.create_group_conversation(text, uuid[]) to authenticated;
grant execute on function public.rename_group_conversation(uuid, text) to authenticated;
grant execute on function public.add_group_members(uuid, uuid[]) to authenticated;
grant execute on function public.remove_group_member(uuid, uuid) to authenticated;
grant execute on function public.set_group_member_role(uuid, uuid, text) to authenticated;
grant execute on function public.leave_group_conversation(uuid) to authenticated;


-- Refresh PostgREST after restoring the RPC definitions.
notify pgrst, 'reload schema';
