-- Copyright MetoChat contributors.
-- Create admin-only group-photo RPCs and durable membership-event messages.
-- The preceding migration adds `system` to message_kind and commits that enum value first.

-- Private chat-media paths remain readable only to group participants; only this admin-checked
-- RPC can make an uploaded object the group's current photo.
create or replace function public.set_group_photo(p_conversation_id uuid, p_photo_path text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    expected_folder text;
    object_metadata jsonb;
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

    expected_folder := p_conversation_id::text || '/' || me::text || '/';
    if p_photo_path is null
        or char_length(p_photo_path) > 512
        or left(p_photo_path, char_length(expected_folder)) <> expected_folder
        or coalesce(array_length(storage.foldername(p_photo_path), 1), 0) <> 3 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    select object.metadata into object_metadata
    from storage.objects object
    where object.bucket_id = 'chat-media'
      and object.name = p_photo_path
      and object.owner_id = me::text;
    if object_metadata is null then
        raise exception 'attachment_missing' using errcode = 'MC009';
    end if;
    if coalesce(object_metadata ->> 'mimetype', '') not like 'image/%'
        or not (case
            when coalesce(object_metadata ->> 'size', '') ~ '^[0-9]+$'
                then (object_metadata ->> 'size')::bigint between 1 and 52428800
            else false
        end) then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    update public.conversations
    set group_photo_path = p_photo_path
    where id = p_conversation_id;
end;
$$;

-- A server-authored event is immutable and carries a localized event code plus name snapshots.
create or replace function public.insert_group_membership_event(
    p_conversation_id uuid,
    p_event text,
    p_actor_id uuid,
    p_member_id uuid
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    actor_name text;
    member_name text;
begin
    if p_event not in ('member_added', 'member_removed', 'member_left') then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    select coalesce(nullif(btrim(profile.display_name), ''), '@' || profile.username)
    into actor_name
    from public.profiles profile
    where profile.id = p_actor_id;
    select coalesce(nullif(btrim(profile.display_name), ''), '@' || profile.username)
    into member_name
    from public.profiles profile
    where profile.id = p_member_id;

    if actor_name is null or member_name is null then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    insert into public.messages (conversation_id, sender_id, client_id, kind, body)
    values (
        p_conversation_id,
        p_actor_id,
        gen_random_uuid(),
        'system',
        jsonb_build_object(
            'event', p_event,
            'actor_name', actor_name,
            'member_name', member_name
        )::text
    );
end;
$$;

revoke execute on function public.insert_group_membership_event(uuid, text, uuid, uuid) from public, anon, authenticated;

-- The RPC's return table gains one field; drop only this exact signature, then restore its normal
-- authenticated-only access after recreating it.
drop function if exists public.get_my_group_conversations(uuid, timestamptz, uuid, integer);
create function public.get_my_group_conversations(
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
    group_photo_path text,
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
        conversation.group_photo_path,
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
    added_member uuid;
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

    for added_member in
        select distinct selected.user_id
        from unnest(p_member_ids) as selected(user_id)
        where selected.user_id <> me
        order by selected.user_id
    loop
        perform public.insert_group_membership_event(v_conversation_id, 'member_added', me, added_member);
    end loop;

    return v_conversation_id;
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
    added_member uuid;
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

    for added_member in
        with inserted as (
            insert into public.conversation_participants (conversation_id, user_id, role)
            select p_conversation_id, chosen.user_id, 'member'
            from (select distinct selected.user_id from unnest(p_member_ids) as selected(user_id)) chosen
            where chosen.user_id <> me
            on conflict (conversation_id, user_id) do nothing
            returning user_id
        )
        select user_id from inserted
    loop
        perform public.insert_group_membership_event(p_conversation_id, 'member_added', me, added_member);
    end loop;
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

    perform public.insert_group_membership_event(p_conversation_id, 'member_removed', me, p_member_id);

    delete from public.conversation_participants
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

    perform public.insert_group_membership_event(p_conversation_id, 'member_left', me, me);

    delete from public.conversation_participants
    where conversation_id = p_conversation_id and user_id = me;

    if participant_count = 1 then
        delete from public.conversations where id = p_conversation_id;
    end if;
end;
$$;

-- Only admins can change the current group-photo path. The trigger below refreshes every member.
revoke execute on function public.set_group_photo(uuid, text) from public, anon;
grant execute on function public.set_group_photo(uuid, text) to authenticated;

create or replace function public.handle_group_photo_changed()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if new.kind = 'group' and new.group_photo_path is distinct from old.group_photo_path then
        perform public.signal_conversation_participants(new.id);
    end if;
    return null;
end;
$$;

revoke execute on function public.handle_group_photo_changed() from public, anon, authenticated;
drop trigger if exists conversations_after_group_photo_update on public.conversations;
create trigger conversations_after_group_photo_update
    after update of group_photo_path on public.conversations
    for each row execute function public.handle_group_photo_changed();

-- System timeline items are immutable and cannot be starred. Editing is already restricted to a
-- fixed set of user-authored kinds by edit_message; reactions and deletes are guarded below.
create or replace function public.set_message_star(p_message_id uuid, p_starred boolean)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    target record;
begin
    select m.id, m.conversation_id, m.kind
      into target
      from public.messages m
     where m.id = p_message_id
       and public.is_conversation_participant(m.conversation_id);

    if not found then
        raise exception 'message_not_found' using errcode = 'MC011';
    end if;
    if target.kind = 'system' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;

    if p_starred then
        insert into public.message_stars (user_id, message_id)
        values (me, target.id)
        on conflict (user_id, message_id) do nothing;
    else
        delete from public.message_stars
         where user_id = me and message_id = target.id;
    end if;
end;
$$;

revoke execute on function public.set_message_star(uuid, boolean) from public, anon;
grant execute on function public.set_message_star(uuid, boolean) to authenticated;

-- System timeline items cannot be reacted to or deleted through message actions.
create or replace function public.set_message_reaction(p_message_id uuid, p_emoji text default null)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    me uuid := auth.uid();
begin
    if target.deleted_at is not null or target.kind = 'system' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;

    if p_emoji is null then
        delete from public.message_reactions where message_id = target.id and user_id = me;
    else
        begin
            insert into public.message_reactions (message_id, user_id, emoji)
            values (target.id, me, p_emoji)
            on conflict (message_id, user_id) do update
            set emoji = excluded.emoji, created_at = now()
            where message_reactions.emoji is distinct from excluded.emoji;
        exception when check_violation or not_null_violation then
            raise exception 'invalid_message' using errcode = 'MC008';
        end;
    end if;

    update public.messages set updated_at = now() where id = target.id;
    return query select d.* from public.message_details d where d.id = target.id;
end;
$$;

create or replace function public.delete_message_for_everyone(p_message_id uuid)
returns text[]
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    paths text[];
begin
    if target.kind = 'system' or target.sender_id <> auth.uid() then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;
    if target.deleted_at is not null then
        return '{}'::text[];
    end if;
    if target.created_at < now() - interval '48 hours' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;

    select coalesce(array_agg(path), '{}'::text[]) into paths
    from (
        select a.storage_path as path from public.message_attachments a where a.message_id = target.id
        union
        select a.thumbnail_path from public.message_attachments a
        where a.message_id = target.id and a.thumbnail_path is not null
    ) files;

    delete from public.message_attachments where message_id = target.id;
    delete from public.message_reactions where message_id = target.id;
    update public.messages
    set body = null,
        latitude = null,
        longitude = null,
        location_label = null,
        reply_to_id = null,
        edited_at = null,
        deleted_at = now(),
        updated_at = now()
    where id = target.id;
    -- Quotes of it show "deleted".
    update public.messages
    set updated_at = now()
    where reply_to_id = target.id;

    return paths;
end;
$$;

-- Removes up to 100 messages from the current user's view only. Server-authored events cannot be
-- hidden with this message action; ids of inaccessible messages are otherwise ignored.
create or replace function public.delete_messages_for_me(p_message_ids uuid[])
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    conversation uuid;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_message_ids is null or cardinality(p_message_ids) > 100 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    for conversation in
        with hidden as (
            insert into public.message_hidden (user_id, message_id)
            select me, m.id
            from public.messages m
            join public.conversation_participants cp
              on cp.conversation_id = m.conversation_id
             and cp.user_id = me
            where m.id = any (p_message_ids)
              and m.kind <> 'system'
            on conflict do nothing
            returning message_id
        )
        select distinct m.conversation_id
        from hidden
        join public.messages m on m.id = hidden.message_id
    loop
        perform public.broadcast_signal(
            'conversation:' || conversation,
            'messages_changed',
            jsonb_build_object('conversation_id', conversation)
        );
        perform public.broadcast_signal(
            'inbox:' || me,
            'conversations_changed',
            jsonb_build_object('conversation_id', conversation)
        );
    end loop;
end;
$$;

-- A system event is not a reply target. Enforce the domain rule at the database boundary in
-- addition to hiding reply gestures and composer actions in the client.
create or replace function public.reject_reply_to_system_event()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
    if new.reply_to_id is not null and exists (
        select 1 from public.messages quoted
        where quoted.id = new.reply_to_id and quoted.kind = 'system'
    ) then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;
    return new;
end;
$$;

revoke execute on function public.reject_reply_to_system_event() from public, anon, authenticated;
drop trigger if exists messages_reject_system_event_reply on public.messages;
create trigger messages_reject_system_event_reply
    before insert or update on public.messages
    for each row execute function public.reject_reply_to_system_event();

revoke execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer) from public, anon;
revoke execute on function public.create_group_conversation(text, uuid[]) from public, anon;
revoke execute on function public.add_group_members(uuid, uuid[]) from public, anon;
revoke execute on function public.remove_group_member(uuid, uuid) from public, anon;
revoke execute on function public.leave_group_conversation(uuid) from public, anon;
revoke execute on function public.set_message_reaction(uuid, text) from public, anon;
revoke execute on function public.delete_message_for_everyone(uuid) from public, anon;
revoke execute on function public.delete_messages_for_me(uuid[]) from public, anon;

grant execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer) to authenticated;
grant execute on function public.create_group_conversation(text, uuid[]) to authenticated;
grant execute on function public.add_group_members(uuid, uuid[]) to authenticated;
grant execute on function public.remove_group_member(uuid, uuid) to authenticated;
grant execute on function public.leave_group_conversation(uuid) to authenticated;
grant execute on function public.set_message_reaction(uuid, text) to authenticated;
grant execute on function public.delete_message_for_everyone(uuid) to authenticated;
grant execute on function public.delete_messages_for_me(uuid[]) to authenticated;

notify pgrst, 'reload schema';
