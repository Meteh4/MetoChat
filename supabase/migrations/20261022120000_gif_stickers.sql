-- Copyright MetoChat contributors.
-- =============================================================================================
-- Animated stickers: GIF joins PNG and WebP as a sticker format (ADR 0022).
--
-- The client thins and re-encodes animations that exceed the sticker budget as GIF, so GIF is
-- the one new type the backup rows, the backup bucket and `send_message` must accept. Sizes are
-- unchanged (5 MiB). `send_message` keeps its signature, so `create or replace` keeps its
-- privileges; the body is 20261014120100_sticker_messages.sql with `image/gif` added to the
-- accepted sticker object types.
-- =============================================================================================

alter table public.sticker_pack_items
    drop constraint if exists sticker_pack_items_mime_type_check;
alter table public.sticker_pack_items
    add constraint sticker_pack_items_mime_type_check
        check (mime_type in ('image/png', 'image/webp', 'image/gif'));

alter table public.sticker_pack_items
    drop constraint if exists sticker_pack_items_storage_path_check;
alter table public.sticker_pack_items
    add constraint sticker_pack_items_storage_path_check check (
        storage_path = user_id::text || '/' || pack_id::text || '/' || id::text ||
            (case mime_type
                when 'image/png' then '.png'
                when 'image/webp' then '.webp'
                when 'image/gif' then '.gif'
            end)
    );

update storage.buckets
set allowed_mime_types = array['image/png', 'image/webp', 'image/gif']
where id = 'sticker-library';

create or replace function public.send_message(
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
        when 'audio_file' then attachment_count = 1
        -- Uploaded (one image file) or bundled (no file, the body names the sticker).
        when 'sticker' then (attachment_count = 1 and p_body is null)
            or (attachment_count = 0 and p_body ~ '^[a-z0-9][a-z0-9_-]{0,63}$')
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
            when 'audio_file' then 'audio/'
            when 'sticker' then 'image/'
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
            if p_kind = 'sticker' and object_metadata ->> 'mimetype' not in ('image/webp', 'image/png', 'image/gif') then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
            if p_kind in ('document', 'audio_file') and nullif(btrim(item ->> 'file_name'), '') is null then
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
                case when p_kind in ('document', 'audio_file') then btrim(item ->> 'file_name') end,
                case when p_kind in ('image', 'multi_image', 'video', 'sticker') then (item ->> 'width')::integer end,
                case when p_kind in ('image', 'multi_image', 'video', 'sticker') then (item ->> 'height')::integer end,
                case when p_kind in ('video', 'audio', 'audio_file') then (item ->> 'duration_ms')::integer end,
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
