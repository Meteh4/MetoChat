-- Copyright MetoChat contributors.
-- Media messages: photos, albums, videos, voice messages, documents and locations.
--
-- Design notes (ADR 0003):
-- * Files live in the PRIVATE Storage bucket `chat-media` at
--       <conversation_id>/<sender_id>/<client_id>/<file name>
--   Participants can read every file of their conversations; users can only upload into their own folder of a
--   conversation they belong to. Objects are immutable (no update policy, the app uploads with upsert = false),
--   so a path always means the same bytes and clients cache files forever.
-- * The app uploads first and then calls `send_message` with the uploaded paths. `send_message` checks that every
--   file exists in the folder of THIS message (`<conversation>/<me>/<client_id>/`) and takes size and MIME type from
--   Storage's own metadata, never from the client.
-- * Every file of a message is one row of `message_attachments` (ordered by `position`); a location is stored in
--   columns of `messages`. Both RPCs return rows of the `message_details` view (message + attachments as JSON).
-- * Message kinds an app version does not know are shown as "unsupported" by it, so new kinds can be added
--   without breaking older apps.
-- * New error code (keep in sync with `core/data/.../common/RemoteErrorCodes.kt`):
--     MC009 attachment_missing   a referenced file is not in Storage (the app uploads it again on retry)
-- * Not part of this migration (see ADR 0003, "Future work"): message events (confetti, ...), replies/quotes,
--   editing (`updated_at`) and deleting (`deleted_at`) messages, and an orphan-file cleanup job.

-- ---------------------------------------------------------------------------------------------
-- 1. Message kinds and location columns
-- ---------------------------------------------------------------------------------------------

create type public.message_kind as enum ('text', 'image', 'multi_image', 'video', 'audio', 'document', 'location');

alter table public.messages
    add column kind public.message_kind not null default 'text',
    add column latitude double precision,
    add column longitude double precision,
    add column location_label text,
    alter column body drop not null;

-- Existing rows are text messages; new rows must name their kind.
alter table public.messages alter column kind drop default;

comment on column public.messages.body is
    'Text of a text message, optional caption of image/multi_image/video/document messages, null otherwise.';

alter table public.messages drop constraint messages_body_not_blank;

alter table public.messages
    add constraint messages_body_not_blank check (body is null or body ~ '[^[:space:]]'),
    add constraint messages_body_by_kind check (
        case kind
            when 'text' then body is not null
            when 'audio' then body is null
            when 'location' then body is null
            else true
        end
    ),
    add constraint messages_location_by_kind check (
        (kind = 'location') = (latitude is not null)
        and (latitude is null) = (longitude is null)
        and (latitude is null or latitude between -90 and 90)
        and (longitude is null or longitude between -180 and 180)
        and (location_label is null or (kind = 'location' and char_length(location_label) between 1 and 200))
    );

comment on table public.messages is
    'Messages of every kind. Written only through send_message(); read by conversation participants.';

-- ---------------------------------------------------------------------------------------------
-- 2. Attachments
-- ---------------------------------------------------------------------------------------------

create table public.message_attachments (
    message_id uuid not null references public.messages (id) on delete cascade,
    -- Order inside the message (albums); 0 for single-file messages.
    position smallint not null check (position between 0 and 9),
    -- Object name in the `chat-media` bucket.
    storage_path text not null,
    -- Copied from Storage's metadata by send_message.
    mime_type text not null,
    size_bytes bigint not null check (size_bytes > 0),
    -- Original name of a document.
    file_name text check (file_name is null or char_length(file_name) between 1 and 255),
    -- Pixel size of images and videos (as displayed, i.e. after rotation).
    width integer check (width is null or width between 1 and 20000),
    height integer check (height is null or height between 1 and 20000),
    -- Length of videos and voice messages.
    duration_ms integer check (duration_ms is null or duration_ms between 0 and 86400000),
    -- Poster frame of a video (an image in the same folder).
    thumbnail_path text,
    -- Loudness of a voice message over time, 0..100 per bar.
    waveform smallint[] check (
        waveform is null or (cardinality(waveform) <= 100 and 0 <= all (waveform) and 100 >= all (waveform))
    ),
    primary key (message_id, position),
    constraint message_attachments_storage_path_key unique (storage_path)
);

comment on table public.message_attachments is
    'Files of a message (Storage bucket chat-media). Written only through send_message().';

alter table public.message_attachments enable row level security;

create policy "Participants can read the attachments of their conversations"
    on public.message_attachments for select
    to authenticated
    using (
        exists (
            select 1
            from public.messages m
            where m.id = message_attachments.message_id
              and public.is_conversation_participant(m.conversation_id)
        )
    );

-- A message with its attachments, as returned to the app. SECURITY INVOKER: the RLS policies above apply.
create view public.message_details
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
    ) as attachments
from public.messages m;

revoke all on public.message_details from public, anon;
grant select on public.message_details to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 3. Storage: the `chat-media` bucket
-- ---------------------------------------------------------------------------------------------

-- 50 MB is also the upload limit of the Supabase free plan. The app compresses photos before uploading.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
    'chat-media',
    'chat-media',
    false,
    52428800,
    array['image/*', 'video/*', 'audio/*', 'application/*', 'text/*']
)
on conflict (id) do update
set public = excluded.public,
    file_size_limit = excluded.file_size_limit,
    allowed_mime_types = excluded.allowed_mime_types;

-- Conversation id of a `chat-media` object name (its first folder), null when it is not a uuid.
create function public.chat_media_conversation_id(p_name text)
returns uuid
language sql
immutable
set search_path = ''
as $$
    select case
        when p_name ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/'
            then substr(p_name, 1, 36)::uuid
    end;
$$;

revoke execute on function public.chat_media_conversation_id(text) from public, anon;
grant execute on function public.chat_media_conversation_id(text) to authenticated;

create policy "Participants can read chat media"
    on storage.objects for select
    to authenticated
    using (
        bucket_id = 'chat-media'
        and public.is_conversation_participant(public.chat_media_conversation_id(name))
    );

-- Uploads go to <conversation_id>/<own user id>/<client_id>/<file>.
create policy "Participants can upload chat media into their own folder"
    on storage.objects for insert
    to authenticated
    with check (
        bucket_id = 'chat-media'
        and (storage.foldername(name))[2] = (select auth.uid())::text
        and array_length(storage.foldername(name), 1) = 3
        and public.is_conversation_participant(public.chat_media_conversation_id(name))
    );

-- Lets the app clean up the files of a message the user cancelled before it was sent.
create policy "Senders can delete their unsent chat media"
    on storage.objects for delete
    to authenticated
    using (
        bucket_id = 'chat-media'
        and owner_id = (select auth.uid())::text
        and not exists (
            select 1
            from public.message_attachments a
            where a.storage_path = objects.name
               or a.thumbnail_path = objects.name
        )
    );

-- ---------------------------------------------------------------------------------------------
-- 4. RPCs
-- ---------------------------------------------------------------------------------------------

-- Validates one attachment of a message being sent and returns the Storage metadata of the file.
-- Raises MC008 for invalid input and MC009 when the file is not in Storage.
create function public.verified_chat_media(p_path text, p_folder text, p_mime_prefix text)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    object_metadata jsonb;
begin
    if p_path is null
        or left(p_path, char_length(p_folder)) <> p_folder
        or position('/' in substr(p_path, char_length(p_folder) + 1)) > 0
        or char_length(p_path) = char_length(p_folder)
        or char_length(p_path) > 512 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    select o.metadata into object_metadata
    from storage.objects o
    where o.bucket_id = 'chat-media'
      and o.name = p_path;

    if object_metadata is null then
        raise exception 'attachment_missing' using errcode = 'MC009';
    end if;
    if p_mime_prefix is not null and coalesce(object_metadata ->> 'mimetype', '') not like p_mime_prefix || '%' then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    return object_metadata;
end;
$$;

revoke execute on function public.verified_chat_media(text, text, text) from public, anon, authenticated;

-- Stores a message from the current user and returns it with its attachments. Calling it again with the same
-- client id returns the stored message instead of creating a second one.
--
-- p_attachments: JSON array, one object per uploaded file, in display order:
--   { "path": "<conversation>/<me>/<client_id>/<file>",          required
--     "file_name": "report.pdf",                                  document
--     "width": 1080, "height": 1920,                              image, video (optional)
--     "duration_ms": 12000,                                       audio (required), video (optional)
--     "thumbnail_path": "<conversation>/<me>/<client_id>/<file>", video (optional)
--     "waveform": [0, 12, 80, ...] }                              audio (optional)
-- p_location: { "latitude": 41.29, "longitude": 36.33, "label": "Samsun" } for location messages.
drop function public.send_message(uuid, uuid, text);

create function public.send_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_kind public.message_kind,
    p_body text default null,
    p_attachments jsonb default '[]'::jsonb,
    p_location jsonb default null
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

        insert into public.messages (conversation_id, sender_id, client_id, kind, body, latitude, longitude, location_label)
        values (p_conversation_id, me, p_client_id, p_kind, p_body, v_latitude, v_longitude, v_label)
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

-- One page of messages with their attachments, newest first. Without a cursor: the newest page. With a cursor
-- (both values of the oldest loaded message): the page right before it.
drop function public.get_messages(uuid, timestamptz, uuid, integer);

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
    where d.conversation_id = p_conversation_id
      and (
          p_before_created_at is null
          or (d.created_at, d.id) < (p_before_created_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
      )
    order by d.created_at desc, d.id desc
    limit least(greatest(coalesce(p_limit, 50), 1), 100);
$$;

-- Direct conversations of the current user (or only [p_conversation_id]) with the other participant, a preview
-- of the last message and the number of unread messages (capped at 100), most recent first.
drop function public.get_my_conversations(uuid);

create function public.get_my_conversations(p_conversation_id uuid default null)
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
    unread_count integer
)
language sql
stable
security invoker
set search_path = ''
as $$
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
        unread.total
    from public.conversation_participants mine
    join public.conversations c on c.id = mine.conversation_id and c.kind = 'direct'
    join public.conversation_participants other
      on other.conversation_id = c.id and other.user_id <> mine.user_id
    join public.profiles p on p.id = other.user_id
    left join lateral (
        select
            m.id,
            m.sender_id,
            m.kind,
            left(coalesce(m.body, m.location_label), 200) as body,
            m.created_at,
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
        order by m.created_at desc, m.id desc
        limit 1
    ) last_message on true
    cross join lateral (
        select count(*)::integer as total
        from (
            select 1
            from public.messages m
            where m.conversation_id = c.id
              and m.sender_id <> mine.user_id
              and (mine.last_read_at is null or m.created_at > mine.last_read_at)
            limit 100
        ) unread_messages
    ) unread
    where mine.user_id = (select auth.uid())
      and (p_conversation_id is null or c.id = p_conversation_id)
    order by coalesce(c.last_message_at, c.created_at) desc;
$$;

-- RPCs are for signed-in users only.
revoke execute on function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb) from public, anon;
revoke execute on function public.get_messages(uuid, timestamptz, uuid, integer) from public, anon;
revoke execute on function public.get_my_conversations(uuid) from public, anon;
grant execute on function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb) to authenticated;
grant execute on function public.get_messages(uuid, timestamptz, uuid, integer) to authenticated;
grant execute on function public.get_my_conversations(uuid) to authenticated;
