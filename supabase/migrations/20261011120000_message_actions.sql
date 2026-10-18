-- Copyright MetoChat contributors.
-- =============================================================================================
-- Message actions: replies (quotes), editing, deleting messages (for me / for everyone),
-- reactions, deleting a chat, and change sync for messages already on the device (ADR 0005).
--
-- Design notes:
-- * Messages stay rows forever (until their conversation is deleted). "Delete for everyone" turns a
--   message into a tombstone: `deleted_at` is set, body, location, reactions and attachment rows
--   are removed. The sender's app then deletes the files from Storage: once no attachment row
--   references them, the existing storage policy "Senders can delete their unsent chat media"
--   allows it (SQL must not delete from storage.objects directly).
-- * "Delete for me" and "delete chat" are per user and never touch the message rows:
--     message_hidden                          messages one user removed from their own view
--     conversation_participants.cleared_at    messages up to this instant are gone for that user
--     conversation_participants.hidden_at     the chat is out of that user's list until a newer
--                                             message arrives (or they open it again)
-- * Every change of a stored message (edit, delete, reaction, a quoted message changing) bumps
--   `messages.updated_at`. Apps keep messages offline, so they ask `get_message_changes` for what
--   changed since their last sync instead of re-downloading whole conversations.
-- * Limits are enforced here, the app only mirrors them: edit within 15 minutes, delete for
--   everyone within 48 hours, own messages only, one reaction per user and message.
-- * New error codes (keep in sync with `core/data/.../common/RemoteErrorCodes.kt`):
--     MC010 message_action_not_allowed   not the sender, too late, already deleted, wrong kind
--     MC011 message_not_found            no such message in a conversation of the user
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. Columns and tables
-- ---------------------------------------------------------------------------------------------

alter table public.messages
    add column reply_to_id uuid references public.messages (id) on delete set null,
    add column edited_at timestamptz,
    add column deleted_at timestamptz,
    add column updated_at timestamptz not null default now();

-- Existing rows have never changed since they were sent.
update public.messages set updated_at = created_at;

comment on column public.messages.reply_to_id is 'The message this one quotes (same conversation).';
comment on column public.messages.updated_at is
    'Last change of anything get_message_changes returns: edit, delete, reactions, the quoted message.';

-- `get_message_changes` reads the changes of one conversation in this order.
create index messages_conversation_changes_idx on public.messages (conversation_id, updated_at, id);
-- Quotes of a message are refreshed when it is edited or deleted.
create index messages_reply_to_idx on public.messages (reply_to_id) where reply_to_id is not null;

-- A deleted message keeps its kind (so the app knows what it was) but carries no content.
alter table public.messages
    drop constraint messages_body_by_kind,
    drop constraint messages_location_by_kind;

alter table public.messages
    add constraint messages_body_by_kind check (
        case
            when deleted_at is not null then body is null
            when kind = 'text' then body is not null
            when kind in ('audio', 'location') then body is null
            else true
        end
    ),
    add constraint messages_location_by_kind check (
        (latitude is null) = (longitude is null)
        and (kind = 'location' and deleted_at is null) = (latitude is not null)
        and (latitude is null or latitude between -90 and 90)
        and (longitude is null or longitude between -180 and 180)
        and (location_label is null or (latitude is not null and char_length(location_label) between 1 and 200))
    ),
    add constraint messages_deleted_not_edited check (deleted_at is null or edited_at is null),
    add constraint messages_deleted_no_reply check (deleted_at is null or reply_to_id is null);

create table public.message_reactions (
    message_id uuid not null references public.messages (id) on delete cascade,
    user_id uuid not null references public.profiles (id) on delete cascade,
    -- One emoji (possibly several code points: skin tones, flags, ZWJ sequences).
    emoji text not null check (char_length(emoji) between 1 and 16 and emoji !~ '[[:space:]]'),
    created_at timestamptz not null default now(),
    primary key (message_id, user_id)
);

comment on table public.message_reactions is
    'One reaction per user and message. Written only through set_message_reaction().';

alter table public.message_reactions enable row level security;

create policy "Participants can read the reactions of their conversations"
    on public.message_reactions for select
    to authenticated
    using (
        exists (
            select 1
            from public.messages m
            where m.id = message_reactions.message_id
              and public.is_conversation_participant(m.conversation_id)
        )
    );

create table public.message_hidden (
    user_id uuid not null references public.profiles (id) on delete cascade,
    message_id uuid not null references public.messages (id) on delete cascade,
    hidden_at timestamptz not null default now(),
    primary key (user_id, message_id)
);

comment on table public.message_hidden is
    'Messages a user deleted for themselves. Written only through delete_messages_for_me().';

create index message_hidden_user_time_idx on public.message_hidden (user_id, hidden_at);

alter table public.message_hidden enable row level security;

create policy "Users can read the messages they hid"
    on public.message_hidden for select
    to authenticated
    using (user_id = (select auth.uid()));

alter table public.conversation_participants
    add column cleared_at timestamptz,
    add column hidden_at timestamptz;

comment on column public.conversation_participants.cleared_at is
    'Messages created at or before this instant are deleted for this participant.';
comment on column public.conversation_participants.hidden_at is
    'The chat is not listed for this participant unless a message arrived after this instant.';

-- ---------------------------------------------------------------------------------------------
-- 2. message_details: replies, edit / delete state and reactions
-- ---------------------------------------------------------------------------------------------

-- Functions returning the view's row type are recreated below.
drop function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb);
drop function public.get_messages(uuid, timestamptz, uuid, integer);

-- New columns are appended, so existing readers keep working.
create or replace view public.message_details
with (security_invoker = true)
as
select
    m.id,
    m.conversation_id,
    m.sender_id,
    m.client_id,
    m.kind,
    m.body,
    m.latitude,
    m.longitude,
    m.location_label,
    m.created_at,
    coalesce(
        (
            select jsonb_agg(
                jsonb_strip_nulls(
                    jsonb_build_object(
                        'position', a.position,
                        'storage_path', a.storage_path,
                        'mime_type', a.mime_type,
                        'size_bytes', a.size_bytes,
                        'file_name', a.file_name,
                        'width', a.width,
                        'height', a.height,
                        'duration_ms', a.duration_ms,
                        'thumbnail_path', a.thumbnail_path,
                        'waveform', a.waveform
                    )
                )
                order by a.position
            )
            from public.message_attachments a
            where a.message_id = m.id
        ),
        '[]'::jsonb
    ) as attachments,
    m.reply_to_id,
    m.edited_at,
    m.deleted_at,
    m.updated_at,
    -- What a quote shows: the quoted message shortened, with its first photo or video poster.
    (
        select jsonb_strip_nulls(
            jsonb_build_object(
                'id', r.id,
                'sender_id', r.sender_id,
                'kind', r.kind,
                'body', left(coalesce(r.body, r.location_label), 200),
                'deleted', r.deleted_at is not null,
                'file_name', first_file.file_name,
                'duration_ms', first_file.duration_ms,
                'thumbnail_path', first_file.thumbnail_path
            )
        )
        from public.messages r
        left join lateral (
            select
                a.file_name,
                a.duration_ms,
                case
                    when r.kind = 'video' then a.thumbnail_path
                    when r.kind in ('image', 'multi_image') then a.storage_path
                end as thumbnail_path
            from public.message_attachments a
            where a.message_id = r.id
            order by a.position
            limit 1
        ) first_file on true
        where r.id = m.reply_to_id
    ) as reply_to,
    coalesce(
        (
            select jsonb_agg(
                jsonb_build_object('user_id', x.user_id, 'emoji', x.emoji)
                order by x.created_at, x.user_id
            )
            from public.message_reactions x
            where x.message_id = m.id
        ),
        '[]'::jsonb
    ) as reactions
from public.messages m;

-- ---------------------------------------------------------------------------------------------
-- 3. Sending and reading
-- ---------------------------------------------------------------------------------------------

-- As in 20261009120000_media_messages.sql, plus `p_reply_to_id`: the message being quoted.
create function public.send_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_kind public.message_kind,
    p_body text default null,
    p_attachments jsonb default '[]'::jsonb,
    p_location jsonb default null,
    p_reply_to_id uuid default null
)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    existing public.messages;
    saved_id uuid;
    v_attachments jsonb := coalesce(p_attachments, '[]'::jsonb);
    attachment_count integer;
    is_valid_shape boolean;
    folder text;
    mime_prefix text;
    item jsonb;
    item_position integer;
    object_metadata jsonb;
    thumbnail text;
    v_latitude double precision;
    v_longitude double precision;
    v_label text;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_client_id is null or p_kind is null or jsonb_typeof(v_attachments) <> 'array' then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    if not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id
          and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    -- A retry after a lost response: return what was stored.
    select m.* into existing
    from public.messages m
    where m.sender_id = me
      and m.client_id = p_client_id;
    if existing.id is not null then
        -- The same client id was already used for another conversation: a client bug, not a retry.
        if existing.conversation_id <> p_conversation_id then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
        return query select d.* from public.message_details d where d.id = existing.id;
        return;
    end if;

    attachment_count := jsonb_array_length(v_attachments);
    if p_body is not null and (p_body !~ '[^[:space:]]' or char_length(p_body) > 4000) then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    -- Assigned first: inside IF, PL/pgSQL would end the condition at the first THEN of the CASE.
    is_valid_shape := case p_kind
        when 'text' then p_body is not null and attachment_count = 0
        when 'image' then attachment_count = 1
        when 'multi_image' then attachment_count between 2 and 10
        when 'video' then attachment_count = 1
        when 'audio' then attachment_count = 1 and p_body is null
        when 'document' then attachment_count = 1
        when 'location' then attachment_count = 0 and p_body is null and jsonb_typeof(p_location) = 'object'
    end;
    if not coalesce(is_valid_shape, false) then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    if p_kind <> 'location' and p_location is not null then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    -- A reply quotes a message of the same conversation that still exists for everyone.
    if p_reply_to_id is not null and not exists (
        select 1
        from public.messages r
        where r.id = p_reply_to_id
          and r.conversation_id = p_conversation_id
          and r.deleted_at is null
    ) then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    begin
        if p_kind = 'location' then
            v_latitude := (p_location ->> 'latitude')::double precision;
            v_longitude := (p_location ->> 'longitude')::double precision;
            v_label := nullif(btrim(p_location ->> 'label'), '');
            if v_latitude is null or v_longitude is null
                or v_latitude not between -90 and 90
                or v_longitude not between -180 and 180
                or char_length(v_label) > 200 then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
        end if;

        insert into public.messages (
            conversation_id, sender_id, client_id, kind, body, latitude, longitude, location_label, reply_to_id
        )
        values (p_conversation_id, me, p_client_id, p_kind, p_body, v_latitude, v_longitude, v_label, p_reply_to_id)
        returning id into saved_id;

        folder := p_conversation_id::text || '/' || me::text || '/' || p_client_id::text || '/';
        mime_prefix := case p_kind
            when 'image' then 'image/'
            when 'multi_image' then 'image/'
            when 'video' then 'video/'
            when 'audio' then 'audio/'
        end;

        for item, item_position in
            select value, ordinality - 1 from jsonb_array_elements(v_attachments) with ordinality
        loop
            if jsonb_typeof(item) <> 'object' then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
            object_metadata := public.verified_chat_media(item ->> 'path', folder, mime_prefix);

            thumbnail := null;
            if p_kind = 'video' and item ->> 'thumbnail_path' is not null then
                thumbnail := item ->> 'thumbnail_path';
                perform public.verified_chat_media(thumbnail, folder, 'image/');
            end if;
            if p_kind = 'audio' and item ->> 'duration_ms' is null then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
            if p_kind = 'document' and nullif(btrim(item ->> 'file_name'), '') is null then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;

            insert into public.message_attachments (
                message_id, position, storage_path, mime_type, size_bytes,
                file_name, width, height, duration_ms, thumbnail_path, waveform
            )
            values (
                saved_id,
                item_position,
                item ->> 'path',
                coalesce(object_metadata ->> 'mimetype', 'application/octet-stream'),
                (object_metadata ->> 'size')::bigint,
                case when p_kind = 'document' then btrim(item ->> 'file_name') end,
                case when p_kind in ('image', 'multi_image', 'video') then (item ->> 'width')::integer end,
                case when p_kind in ('image', 'multi_image', 'video') then (item ->> 'height')::integer end,
                case when p_kind in ('video', 'audio') then (item ->> 'duration_ms')::integer end,
                thumbnail,
                case when p_kind = 'audio' and jsonb_typeof(item -> 'waveform') = 'array' then
                    array(select (bar #>> '{}')::smallint from jsonb_array_elements(item -> 'waveform') as bar)
                end
            );
        end loop;
    exception
        -- Malformed numbers, values outside the column checks, a file used twice.
        when invalid_text_representation or numeric_value_out_of_range or check_violation
            or not_null_violation or datatype_mismatch then
            raise exception 'invalid_message' using errcode = 'MC008';
        when unique_violation then
            -- Either the same client id raced with itself (return the winner) or a file was reused.
            select m.* into existing
            from public.messages m
            where m.sender_id = me
              and m.client_id = p_client_id;
            if existing.id is null or existing.conversation_id <> p_conversation_id then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
            return query select d.* from public.message_details d where d.id = existing.id;
            return;
    end;

    return query select d.* from public.message_details d where d.id = saved_id;
end;
$$;

-- One page of the messages the current user can see, newest first: without a cursor the newest
-- page, with one (both values of the oldest loaded message) the page right before it. Messages
-- the user deleted for themselves, or that are older than their last "delete chat", are skipped.
create function public.get_messages(
    p_conversation_id uuid,
    p_before_created_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 50
)
returns setof public.message_details
language sql
stable
security invoker
set search_path = ''
as $$
    select d.*
    from public.message_details d
    join public.conversation_participants me
      on me.conversation_id = d.conversation_id
     and me.user_id = (select auth.uid())
    where d.conversation_id = p_conversation_id
      and (me.cleared_at is null or d.created_at > me.cleared_at)
      and not exists (
          select 1
          from public.message_hidden h
          where h.user_id = me.user_id
            and h.message_id = d.id
      )
      and (
          p_before_created_at is null
          or (d.created_at, d.id) < (p_before_created_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
      )
    order by d.created_at desc, d.id desc
    limit least(greatest(coalesce(p_limit, 50), 1), 100);
$$;

-- What changed in a conversation after `p_since` (edits, deletions, reactions, quotes), for apps
-- that keep messages on the device. Returns
--   { "messages":    [message_details rows the user can see, by updated_at],
--     "removed_ids": [messages the user deleted for themselves since then],
--     "cleared_at":  the user's last "delete chat" (drop every older message) or null,
--     "has_more":    more changes follow: call again with since = next_since,
--     "next_since":  where the next call continues }
-- `next_since` is the database time of this call when nothing more follows; callers should step
-- back a few seconds from it, because a change committed by a slower transaction may carry an
-- earlier `updated_at`. Applying a change twice is harmless.
create function public.get_message_changes(
    p_conversation_id uuid,
    p_since timestamptz,
    p_limit integer default 200
)
returns jsonb
language plpgsql
stable
security invoker
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    v_cleared_at timestamptz;
    v_limit integer := least(greatest(coalesce(p_limit, 200), 1), 500);
    v_rows jsonb;
    v_count integer;
    v_removed jsonb;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_since is null then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    select cp.cleared_at into v_cleared_at
    from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id
      and cp.user_id = me;
    if not found then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    -- One row more than asked tells whether more follow.
    select coalesce(jsonb_agg(to_jsonb(changed) order by changed.updated_at, changed.id), '[]'::jsonb), count(*)
    into v_rows, v_count
    from (
        select d.*
        from public.message_details d
        where d.conversation_id = p_conversation_id
          and d.updated_at > p_since
          and (v_cleared_at is null or d.created_at > v_cleared_at)
          and not exists (
              select 1
              from public.message_hidden h
              where h.user_id = me
                and h.message_id = d.id
          )
        order by d.updated_at, d.id
        limit v_limit + 1
    ) changed;

    select coalesce(jsonb_agg(h.message_id), '[]'::jsonb) into v_removed
    from (
        select h.message_id
        from public.message_hidden h
        join public.messages m on m.id = h.message_id
        where h.user_id = me
          and h.hidden_at > p_since
          and m.conversation_id = p_conversation_id
        order by h.hidden_at
        limit 1000
    ) h;

    if v_count > v_limit then
        v_rows := v_rows - v_limit;
        return jsonb_build_object(
            'messages', v_rows,
            'removed_ids', v_removed,
            'cleared_at', v_cleared_at,
            'has_more', true,
            'next_since', v_rows -> (v_limit - 1) -> 'updated_at'
        );
    end if;
    return jsonb_build_object(
        'messages', v_rows,
        'removed_ids', v_removed,
        'cleared_at', v_cleared_at,
        'has_more', false,
        'next_since', now()
    );
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- 4. Message actions
-- ---------------------------------------------------------------------------------------------

-- The message `p_message_id` locked for an update, when it belongs to a conversation of the
-- current user; raises MC401 / MC011 otherwise.
create function public.lock_message_of_participant(p_message_id uuid)
returns public.messages
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    target public.messages;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    select m.* into target
    from public.messages m
    where m.id = p_message_id
    for update;
    if target.id is null or not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = target.conversation_id
          and cp.user_id = me
    ) then
        raise exception 'message_not_found' using errcode = 'MC011';
    end if;
    return target;
end;
$$;

revoke execute on function public.lock_message_of_participant(uuid) from public, anon, authenticated;

-- Replaces the text (or the caption: null removes it) of one of the user's own messages, at most
-- 15 minutes after it was sent. Returns the updated message.
create function public.edit_message(p_message_id uuid, p_body text)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    v_body text := case when p_body ~ '[^[:space:]]' then p_body end;
begin
    if target.sender_id <> auth.uid()
        or target.deleted_at is not null
        or target.kind not in ('text', 'image', 'multi_image', 'video', 'document')
        or target.created_at < now() - interval '15 minutes' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;
    if (target.kind = 'text' and v_body is null) or char_length(v_body) > 4000 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    if v_body is distinct from target.body then
        update public.messages
        set body = v_body, edited_at = now(), updated_at = now()
        where id = target.id;
        -- Quotes of it show the new text.
        update public.messages
        set updated_at = now()
        where reply_to_id = target.id;
    end if;

    return query select d.* from public.message_details d where d.id = target.id;
end;
$$;

-- Deletes one of the user's own messages for everyone, at most 48 hours after it was sent. The
-- message stays as a "deleted" placeholder. Returns the Storage paths of its files, which the
-- caller deletes from the `chat-media` bucket. Calling it again returns an empty array.
create function public.delete_message_for_everyone(p_message_id uuid)
returns text[]
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    paths text[];
begin
    if target.sender_id <> auth.uid() then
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

-- Removes up to 100 messages from the current user's view only. Ids of messages that do not exist
-- or are not in a conversation of the user are ignored.
create function public.delete_messages_for_me(p_message_ids uuid[])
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
            on conflict do nothing
            returning message_id
        )
        select distinct m.conversation_id
        from hidden
        join public.messages m on m.id = hidden.message_id
    loop
        -- The user's other devices: open chats and the chat list (its preview may change).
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

-- Sets (or with null removes) the current user's reaction to a message. Returns the message.
create function public.set_message_reaction(p_message_id uuid, p_emoji text default null)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    me uuid := auth.uid();
begin
    if target.deleted_at is not null then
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

-- Deletes a chat for the current user: every message so far disappears for them and the chat
-- leaves their list until a new message arrives. The other participant keeps everything.
create function public.delete_conversation(p_conversation_id uuid)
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

    -- The read cursor is left alone: the peer must not see "seen" ticks for unread messages.
    update public.conversation_participants
    set cleared_at = now(), hidden_at = now()
    where conversation_id = p_conversation_id
      and user_id = me;
    if not found then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    -- Hidden messages before the cut are covered by cleared_at now.
    delete from public.message_hidden h
    using public.messages m
    where h.user_id = me
      and m.id = h.message_id
      and m.conversation_id = p_conversation_id;

    perform public.broadcast_signal(
        'inbox:' || me,
        'conversations_changed',
        jsonb_build_object('conversation_id', p_conversation_id)
    );
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- 5. Realtime signals for changed messages
-- ---------------------------------------------------------------------------------------------

-- Once per statement and conversation: open chat screens re-sync; chat lists refresh when a text
-- or the deleted state changed (the preview may show it).
create function public.handle_messages_updated()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    conversation uuid;
    preview_changed boolean;
begin
    for conversation, preview_changed in
        select n.conversation_id, bool_or(n.body is distinct from o.body or n.deleted_at is distinct from o.deleted_at)
        from new_rows n
        join old_rows o on o.id = n.id
        where n.updated_at is distinct from o.updated_at
        group by n.conversation_id
    loop
        perform public.broadcast_signal(
            'conversation:' || conversation,
            'messages_changed',
            jsonb_build_object('conversation_id', conversation)
        );
        if preview_changed then
            perform public.signal_conversation_participants(conversation);
        end if;
    end loop;
    return null;
end;
$$;

create trigger messages_after_update
    after update on public.messages
    referencing old table as old_rows new table as new_rows
    for each statement execute function public.handle_messages_updated();

-- ---------------------------------------------------------------------------------------------
-- 6. Chat list and opening a chat
-- ---------------------------------------------------------------------------------------------

-- Opening a chat with a friend lists it again after "delete chat" (its old messages stay deleted).
create or replace function public.create_direct_conversation(p_friend_id uuid)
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

    update public.conversation_participants
    set hidden_at = null
    where conversation_id = v_conversation_id
      and user_id = me
      and hidden_at is not null;
    if found then
        perform public.broadcast_signal(
            'inbox:' || me,
            'conversations_changed',
            jsonb_build_object('conversation_id', v_conversation_id)
        );
    end if;

    return v_conversation_id;
end;
$$;

drop function public.get_my_conversations(uuid, timestamptz, uuid, integer);

-- As in 20261010120000_pagination.sql, but per user: chats deleted with `delete_conversation`
-- are left out of the list until a newer message arrives (a single chat asked for by id is always
-- returned), and the preview and unread count skip messages deleted for the user. Deleted-for-
-- everyone messages are previewed as such (`last_message_deleted`) and never count as unread.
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
    unread_count integer,
    last_message_deleted boolean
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
            mine.cleared_at as my_cleared_at
        from public.conversation_participants mine
        join public.conversations c on c.id = mine.conversation_id and c.kind = 'direct'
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
        unread.total,
        coalesce(last_message.is_deleted, false)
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
    order by c.activity_at desc, c.id desc;
$$;

-- ---------------------------------------------------------------------------------------------
-- 7. Privileges: RPCs are for signed-in users only
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb, uuid) from public, anon;
revoke execute on function public.get_messages(uuid, timestamptz, uuid, integer) from public, anon;
revoke execute on function public.get_message_changes(uuid, timestamptz, integer) from public, anon;
revoke execute on function public.edit_message(uuid, text) from public, anon;
revoke execute on function public.delete_message_for_everyone(uuid) from public, anon;
revoke execute on function public.delete_messages_for_me(uuid[]) from public, anon;
revoke execute on function public.set_message_reaction(uuid, text) from public, anon;
revoke execute on function public.delete_conversation(uuid) from public, anon;
revoke execute on function public.get_my_conversations(uuid, timestamptz, uuid, integer) from public, anon;
revoke execute on function public.handle_messages_updated() from public, anon, authenticated;

grant execute on function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb, uuid) to authenticated;
grant execute on function public.get_messages(uuid, timestamptz, uuid, integer) to authenticated;
grant execute on function public.get_message_changes(uuid, timestamptz, integer) to authenticated;
grant execute on function public.edit_message(uuid, text) to authenticated;
grant execute on function public.delete_message_for_everyone(uuid) to authenticated;
grant execute on function public.delete_messages_for_me(uuid[]) to authenticated;
grant execute on function public.set_message_reaction(uuid, text) to authenticated;
grant execute on function public.delete_conversation(uuid) to authenticated;
grant execute on function public.get_my_conversations(uuid, timestamptz, uuid, integer) to authenticated;

revoke all on public.message_reactions, public.message_hidden from anon;
grant select on public.message_reactions, public.message_hidden to authenticated;
