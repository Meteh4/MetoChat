-- Copyright MetoChat contributors.
-- =============================================================================================
-- Group mentions (ADR 0040): a group message can call some of its members by name.
--
-- A mention is stored beside the message, never inside its text: `message_mentions` keeps one row
-- per called member, and `message_details` exposes the list as its last column. The composer
-- resolves the `@Name` tokens of what was typed into ids (the same rule the app uses to highlight
-- them), and `send_message` validates their shape and keeps only the ids that are still members of
-- that conversation.
--
--   * Only a `text` message of a *group* may mention anybody: an album's caption, a sticker or a
--     direct chat has nobody to address.
--   * A mentioned id that is not another participant of that same conversation is **dropped**:
--     a mention cannot reach a stranger, and it cannot address its own sender, but the race that
--     produces one (a member leaving, a hand-typed self-mention) must not block the message.
--   * At most 50 ids per message; the shape of the array is validated (MC008) before anything is
--     stored. The rows are stored beside the message in the same transaction, so the push trigger
--     fired by the insert can read them right after commit.
--   * A forward never copies the mentions: a mention is personal to the conversation it was
--     written in (`forward_message` only inserts the message).
--
-- `notification_preferences` gains `mentions_enabled` (ADR 0040): off means a mention stops
-- overriding the group switch and the chat's mute, and the push function reads it.
-- =============================================================================================

create table public.message_mentions (
    message_id uuid not null references public.messages (id) on delete cascade,
    user_id uuid not null references auth.users (id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (message_id, user_id)
);

comment on table public.message_mentions is
    'The members a group message calls by name (ADR 0040), written only by send_message.';

-- One row per called member; the primary key already answers "who does this message call?".
create index message_mentions_user_idx on public.message_mentions (user_id, created_at desc);

alter table public.message_mentions enable row level security;

revoke all on public.message_mentions from public, anon;
grant select on public.message_mentions to authenticated;

create policy "Participants can read the mentions of their conversations"
    on public.message_mentions for select
    to authenticated
    using (exists (
        select 1
        from public.messages m
        join public.conversation_participants cp on cp.conversation_id = m.conversation_id
        where m.id = message_mentions.message_id
          and cp.user_id = (select auth.uid())
    ));

-- ---------------------------------------------------------------------------------------------
-- message_details: who the message calls, as the last column. Readers built for the older view
-- (get_messages, search, get_message_changes) keep working; nothing is renamed or reordered.
-- ---------------------------------------------------------------------------------------------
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
    ) as reactions,
    exists (
        select 1
        from public.message_stars s
        where s.message_id = m.id
          and s.user_id = (select auth.uid())
    ) as starred,
    (
        select jsonb_build_object(
            'multiple', p.multiple,
            'options', coalesce(
                (
                    select jsonb_agg(
                        jsonb_build_object(
                            'id', o.id,
                            'text', o.text,
                            'position', o.position,
                            'votes', (
                                select count(*)
                                from public.message_poll_votes v
                                where v.option_id = o.id
                            ),
                            'selected', exists (
                                select 1
                                from public.message_poll_votes v
                                where v.option_id = o.id
                                  and v.user_id = (select auth.uid())
                            )
                        )
                        order by o.position
                    )
                    from public.message_poll_options o
                    where o.message_id = m.id
                ),
                '[]'::jsonb
            )
        )
        from public.message_polls p
        where p.message_id = m.id
    ) as poll,
    coalesce(
        (
            select jsonb_agg(n.user_id order by n.created_at, n.user_id)
            from public.message_mentions n
            where n.message_id = m.id
        ),
        '[]'::jsonb
    ) as mentioned_user_ids
from public.messages m;

-- ---------------------------------------------------------------------------------------------
-- send_message: the same contract with an eighth argument. The signature changes, so the old
-- function is dropped and the grants are given again after the create.
-- ---------------------------------------------------------------------------------------------
drop function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb, uuid);

create function public.send_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_kind public.message_kind,
    p_body text default null,
    p_attachments jsonb default '[]'::jsonb,
    p_location jsonb default null,
    p_reply_to_id uuid default null,
    p_mentions jsonb default '[]'::jsonb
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
    v_mentions jsonb := coalesce(p_mentions, '[]'::jsonb);
    v_mention_count integer;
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
    if p_client_id is null or p_kind is null
        or jsonb_typeof(v_attachments) <> 'array'
        or jsonb_typeof(v_mentions) <> 'array' then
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

    -- A retry after a lost response: return what was stored (the mentions went with it).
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

    v_mention_count := jsonb_array_length(v_mentions);
    if v_mention_count > 50 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    if v_mention_count > 0 then
        -- Every entry is a uuid string. Checking the text before the cast keeps a malformed
        -- array from escaping as a 22P02 instead of the MC008 the client knows.
        if exists (
            select 1
            from jsonb_array_elements(v_mentions) as entry(value)
            where jsonb_typeof(entry.value) <> 'string'
               or (entry.value #>> '{}') !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
        ) then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
        -- Only a group text message calls people: a caption or a sticker addresses nobody.
        if p_kind <> 'text' or not exists (
            select 1
            from public.conversations c
            where c.id = p_conversation_id
              and c.kind = 'group'
        ) then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
        -- Ids that no longer resolve — the member left between the chat list being fetched and
        -- the message being sent, or the text names the sender — are dropped when the rows are
        -- written, not raised: the message is not at fault and must still go out (F-02).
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

        -- Beside the message, in its transaction: the push trigger fired by the insert finds them
        -- as soon as this transaction commits.
        if v_mention_count > 0 then
            insert into public.message_mentions (message_id, user_id)
            select saved_id, mention.user_id
            from (
                select distinct (entry.value #>> '{}')::uuid as user_id
                from jsonb_array_elements(v_mentions) as entry(value)
            ) mention
            where mention.user_id <> me
              and exists (
                  select 1
                  from public.conversation_participants cp
                  where cp.conversation_id = p_conversation_id
                    and cp.user_id = mention.user_id
              )
            on conflict do nothing;
        end if;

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

revoke execute on function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb, uuid, jsonb)
    from public, anon;
grant execute on function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb, uuid, jsonb)
    to authenticated;

-- ---------------------------------------------------------------------------------------------
-- A fifth switch: a mention stops overriding the group switch and the mute when it is off.
-- ---------------------------------------------------------------------------------------------
alter table public.notification_preferences
    add column mentions_enabled boolean not null default true;

comment on column public.notification_preferences.mentions_enabled is
    'Off: a group mention is treated like any other group message (ADR 0040).';

drop function public.set_notification_preferences(boolean, boolean, boolean, boolean);

create function public.set_notification_preferences(
    p_messages_enabled boolean default true,
    p_groups_enabled boolean default true,
    p_friend_requests_enabled boolean default true,
    p_preview_enabled boolean default true,
    p_mentions_enabled boolean default true
)
returns public.notification_preferences
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    saved public.notification_preferences;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    insert into public.notification_preferences (
        user_id, messages_enabled, groups_enabled, friend_requests_enabled, preview_enabled,
        mentions_enabled, updated_at
    )
    values (
        me,
        coalesce(p_messages_enabled, true),
        coalesce(p_groups_enabled, true),
        coalesce(p_friend_requests_enabled, true),
        coalesce(p_preview_enabled, true),
        coalesce(p_mentions_enabled, true),
        now()
    )
    on conflict (user_id) do update
        set messages_enabled = excluded.messages_enabled,
            groups_enabled = excluded.groups_enabled,
            friend_requests_enabled = excluded.friend_requests_enabled,
            preview_enabled = excluded.preview_enabled,
            mentions_enabled = excluded.mentions_enabled,
            updated_at = now()
    returning * into saved;

    return saved;
end;
$$;

revoke execute on function public.set_notification_preferences(boolean, boolean, boolean, boolean, boolean)
    from public, anon;
grant execute on function public.set_notification_preferences(boolean, boolean, boolean, boolean, boolean)
    to authenticated;

notify pgrst, 'reload schema';
