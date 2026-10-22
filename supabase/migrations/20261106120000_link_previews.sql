-- Copyright MetoChat contributors.
-- =============================================================================================
-- Server-side link previews with SSRF allowlist (ADR 0045):
--
--   1. `public.messages.link_preview` (`jsonb`) & `public.messages.link_preview_suppressed`
--      (`boolean`): server-authored Open Graph / HTML card metadata for the primary URL of a
--      `text` message. Clients NEVER fetch third-party HTML and NEVER write `link_preview`
--      directly, preventing both client IP leakage and forged phishing preview cards.
--   2. `public.link_preview_cache`: server-only SHA-256 URL cache (positive & negative entries
--      with TTL) shared across conversations so repeated shares and composer-previewed sends
--      attach `link_preview` synchronously inside `send_message` / `edit_message` with zero extra
--      outbound HTTP calls.
--   3. `public.link_unfurl_rate_limits` & `public.consume_link_unfurl_quota`: atomic per-user
--      rate limiter enforced by `unfurl-link` so authenticated callers cannot abuse the Edge
--      Function as a high-volume outbound HTTP fetcher.
--   4. `public.extract_first_http_url`, `public.cached_link_preview_for_url`, and
--      `public.dispatch_link_unfurl`: pure URL span extraction, synchronous cache attachment, and
--      best-effort `pg_net` background dispatch to the `unfurl-link` Edge Function.
--   5. `public.message_details`, `send_message`, `edit_message`, `delete_message_for_everyone`,
--      and `forward_message`: full lifecycle support (compose/suppress, edit invalidation &
--      refresh, hard erasure on delete-for-everyone, zero-fetch copy on forward).
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. Columns and integrity constraints on `public.messages`
-- ---------------------------------------------------------------------------------------------

alter table public.messages
    add column link_preview jsonb,
    add column link_preview_suppressed boolean not null default false;

comment on column public.messages.link_preview is
    'Server-unfurled preview card JSON for the primary URL in a text message (ADR 0045). Written exclusively by server functions; cleared when edited away or deleted for everyone.';

comment on column public.messages.link_preview_suppressed is
    'True when the sender dismissed the link preview before sending, preventing automatic server unfurling for this message.';

alter table public.messages
    add constraint messages_link_preview_shape check (
        link_preview is null
        or (
            deleted_at is null
            and kind = 'text'
            and not link_preview_suppressed
            and jsonb_typeof(link_preview) = 'object'
            and jsonb_typeof(link_preview -> 'url') = 'string'
            and (link_preview ->> 'url') ~* '^https?://[^[:space:]]+$'
            and char_length(link_preview ->> 'url') <= 2048
            and jsonb_typeof(link_preview -> 'domain') = 'string'
            and char_length(btrim(link_preview ->> 'domain')) between 1 and 253
            and (
                not (link_preview ? 'title')
                or (
                    jsonb_typeof(link_preview -> 'title') = 'string'
                    and char_length(link_preview ->> 'title') between 1 and 200
                )
            )
            and (
                not (link_preview ? 'description')
                or (
                    jsonb_typeof(link_preview -> 'description') = 'string'
                    and char_length(link_preview ->> 'description') between 1 and 400
                )
            )
            and (
                not (link_preview ? 'site_name')
                or (
                    jsonb_typeof(link_preview -> 'site_name') = 'string'
                    and char_length(link_preview ->> 'site_name') between 1 and 80
                )
            )
            and (
                not (link_preview ? 'image_url')
                or (
                    jsonb_typeof(link_preview -> 'image_url') = 'string'
                    and (link_preview ->> 'image_url') ~* '^https://[^[:space:]]+$'
                    and char_length(link_preview ->> 'image_url') <= 2048
                )
            )
        )
    );

-- ---------------------------------------------------------------------------------------------
-- 2. Server-only URL preview cache & per-user unfurl rate limiter
-- ---------------------------------------------------------------------------------------------

create table public.link_preview_cache (
    url_hash text primary key check (url_hash ~ '^[0-9a-f]{64}$'),
    normalized_url text not null check (char_length(normalized_url) between 8 and 2048),
    status text not null check (status in ('ready', 'empty')),
    preview jsonb check (
        (status = 'ready' and preview is not null and jsonb_typeof(preview) = 'object')
        or (status = 'empty' and preview is null)
    ),
    fetched_at timestamptz not null default now(),
    expires_at timestamptz not null
);

comment on table public.link_preview_cache is
    'Server-only cache of SSRF-validated URL unfurl results (ADR 0045). No direct client access.';

create index link_preview_cache_expires_idx
    on public.link_preview_cache (expires_at);

alter table public.link_preview_cache enable row level security;

revoke all on public.link_preview_cache from public, anon, authenticated;
grant select, insert, update, delete on public.link_preview_cache to service_role;

create table public.link_unfurl_rate_limits (
    user_id uuid primary key references auth.users (id) on delete cascade,
    window_started_at timestamptz not null default now(),
    request_count integer not null default 1 check (request_count >= 0)
);

comment on table public.link_unfurl_rate_limits is
    'Fixed-window per-user rate limit state for live outbound link unfurls (ADR 0045).';

alter table public.link_unfurl_rate_limits enable row level security;

revoke all on public.link_unfurl_rate_limits from public, anon, authenticated;
grant select, insert, update, delete on public.link_unfurl_rate_limits to service_role;

create or replace function public.consume_link_unfurl_quota(
    p_user_id uuid,
    p_limit integer default 20
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_count integer;
begin
    if p_user_id is null then
        return false;
    end if;

    insert into public.link_unfurl_rate_limits (user_id, window_started_at, request_count)
    values (p_user_id, now(), 1)
    on conflict (user_id) do update
        set request_count = case
                when link_unfurl_rate_limits.window_started_at <= now() - interval '1 minute' then 1
                else link_unfurl_rate_limits.request_count + 1
            end,
            window_started_at = case
                when link_unfurl_rate_limits.window_started_at <= now() - interval '1 minute' then now()
                else link_unfurl_rate_limits.window_started_at
            end
    returning request_count into v_count;

    return v_count <= greatest(coalesce(p_limit, 20), 1);
end;
$$;

revoke execute on function public.consume_link_unfurl_quota(uuid, integer) from public, anon, authenticated;
grant execute on function public.consume_link_unfurl_quota(uuid, integer) to service_role;

-- ---------------------------------------------------------------------------------------------
-- 3. URL extraction, synchronous cache lookup, and asynchronous `pg_net` worker dispatch
-- ---------------------------------------------------------------------------------------------

create or replace function public.extract_first_http_url(p_text text)
returns text
language plpgsql
immutable
set search_path = ''
as $$
declare
    v_match text[];
    v_candidate text;
    v_open_parens integer;
    v_close_parens integer;
begin
    if p_text is null or p_text !~* 'https?://' then
        return null;
    end if;

    v_match := regexp_match(
        p_text,
        '(?:^|[^[:alnum:]])((https?://[^[:space:]<>"]+))',
        'i'
    );
    if v_match is null or v_match[1] is null then
        return null;
    end if;

    v_candidate := v_match[1];

    loop
        v_candidate := regexp_replace(v_candidate, '[.,!?;:''`\]}>]+$', '');
        if right(v_candidate, 1) = ')' then
            v_open_parens := length(v_candidate) - length(replace(v_candidate, '(', ''));
            v_close_parens := length(v_candidate) - length(replace(v_candidate, ')', ''));
            if v_close_parens > v_open_parens then
                v_candidate := left(v_candidate, length(v_candidate) - 1);
                continue;
            end if;
        end if;
        exit;
    end loop;

    if char_length(v_candidate) > 2048 or v_candidate !~* '^https?://[^/?#[:space:]@]+(?:/.*|\?.*|#.*)?$' then
        return null;
    end if;

    return v_candidate;
end;
$$;

revoke execute on function public.extract_first_http_url(text) from public, anon, authenticated;

create or replace function public.cached_link_preview_for_url(
    p_url text,
    out cache_hit boolean,
    out preview jsonb
)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_hash text;
    v_row public.link_preview_cache;
begin
    cache_hit := false;
    preview := null;

    if p_url is null or char_length(p_url) > 2048 then
        return;
    end if;

    v_hash := encode(extensions.digest(convert_to(p_url, 'UTF8'), 'sha256'), 'hex');
    select c.* into v_row
    from public.link_preview_cache c
    where c.url_hash = v_hash
      and c.expires_at > now();

    if found then
        cache_hit := true;
        preview := case when v_row.status = 'ready' then v_row.preview else null end;
    end if;
end;
$$;

revoke execute on function public.cached_link_preview_for_url(text) from public, anon, authenticated;

create or replace function public.dispatch_link_unfurl(p_message_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    endpoint text;
    push_endpoint text;
    secret text;
begin
    select decrypted_secret into endpoint
    from vault.decrypted_secrets
    where name = 'link_preview_worker_url';

    if endpoint is null then
        select decrypted_secret into push_endpoint
        from vault.decrypted_secrets
        where name = 'notification_push_url';

        if push_endpoint is not null then
            endpoint := regexp_replace(push_endpoint, '/send-push/?$', '/unfurl-link');
        end if;
    end if;

    select decrypted_secret into secret
    from vault.decrypted_secrets
    where name = 'notification_push_secret';

    if endpoint is null or secret is null then
        raise warning
            'link-preview: link_preview_worker_url / notification_push_secret are missing in Vault; '
            'relying on authenticated client trigger for message %',
            p_message_id;
        return;
    end if;

    perform net.http_post(
        url := endpoint,
        headers := jsonb_build_object(
            'Content-Type', 'application/json',
            'x-metochat-push-secret', secret
        ),
        body := jsonb_build_object(
            'message_id', p_message_id
        ),
        timeout_milliseconds := 5000
    );
exception when others then
    -- Never fail message delivery or editing because background preview dispatch failed.
    raise warning 'dispatch_link_unfurl(%) failed: %', p_message_id, sqlerrm;
end;
$$;

revoke execute on function public.dispatch_link_unfurl(uuid) from public, anon, authenticated;

-- ---------------------------------------------------------------------------------------------
-- 4. `public.message_details`: append `link_preview` as the trailing column so all existing
--    `select d.*` RPCs (`get_messages`, `search_messages`, `get_message_changes`,
--    `get_starred_messages`, `send_message`, `edit_message`, `forward_message`, etc.) expose it
--    automatically while staying backward-compatible with older clients.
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
    ) as mentioned_user_ids,
    case when m.deleted_at is null then m.link_preview end as link_preview
from public.messages m;

-- ---------------------------------------------------------------------------------------------
-- 5. `send_message`: ninth optional parameter `p_suppress_link_preview boolean default false`.
--    Attaches fresh server-cached `link_preview` synchronously when available; otherwise dispatches
--    `unfurl-link` asynchronously without delaying message commit.
-- ---------------------------------------------------------------------------------------------

drop function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb, uuid, jsonb);

create function public.send_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_kind public.message_kind,
    p_body text default null,
    p_attachments jsonb default '[]'::jsonb,
    p_location jsonb default null,
    p_reply_to_id uuid default null,
    p_mentions jsonb default '[]'::jsonb,
    p_suppress_link_preview boolean default false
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
    v_suppress_preview boolean := coalesce(p_suppress_link_preview, false) and p_kind = 'text';
    v_first_url text;
    v_cache_hit boolean := false;
    v_cached_preview jsonb := null;
    v_needs_unfurl boolean := false;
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

    select m.* into existing
    from public.messages m
    where m.sender_id = me
      and m.client_id = p_client_id;
    if existing.id is not null then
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
        if exists (
            select 1
            from jsonb_array_elements(v_mentions) as entry(value)
            where jsonb_typeof(entry.value) <> 'string'
               or (entry.value #>> '{}') !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
        ) then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
        if p_kind <> 'text' or not exists (
            select 1
            from public.conversations c
            where c.id = p_conversation_id
              and c.kind = 'group'
        ) then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
    end if;

    attachment_count := jsonb_array_length(v_attachments);
    if p_body is not null and (p_body !~ '[^[:space:]]' or char_length(p_body) > 4000) then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    is_valid_shape := case p_kind
        when 'text' then p_body is not null and attachment_count = 0
        when 'image' then attachment_count = 1
        when 'multi_image' then attachment_count between 2 and 10
        when 'video' then attachment_count = 1
        when 'audio' then attachment_count = 1 and p_body is null
        when 'audio_file' then attachment_count = 1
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
    if p_reply_to_id is not null and not exists (
        select 1
        from public.messages r
        where r.id = p_reply_to_id
          and r.conversation_id = p_conversation_id
          and r.deleted_at is null
    ) then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    if p_kind = 'text' and not v_suppress_preview then
        v_first_url := public.extract_first_http_url(p_body);
        if v_first_url is not null then
            select c.cache_hit, c.preview
            into v_cache_hit, v_cached_preview
            from public.cached_link_preview_for_url(v_first_url) c;
            v_needs_unfurl := not coalesce(v_cache_hit, false);
        end if;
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
            conversation_id, sender_id, client_id, kind, body, latitude, longitude, location_label,
            reply_to_id, link_preview, link_preview_suppressed
        )
        values (
            p_conversation_id, me, p_client_id, p_kind, p_body, v_latitude, v_longitude, v_label,
            p_reply_to_id, v_cached_preview, v_suppress_preview
        )
        returning id into saved_id;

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

        if v_needs_unfurl then
            perform public.dispatch_link_unfurl(saved_id);
        end if;
    exception
        when invalid_text_representation or numeric_value_out_of_range or check_violation
            or not_null_violation or datatype_mismatch then
            raise exception 'invalid_message' using errcode = 'MC008';
        when unique_violation then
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

revoke execute on function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb, uuid, jsonb, boolean)
    from public, anon;
grant execute on function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb, uuid, jsonb, boolean)
    to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 6. `edit_message`, `delete_message_for_everyone`, and `forward_message`
-- ---------------------------------------------------------------------------------------------

create or replace function public.edit_message(p_message_id uuid, p_body text)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    v_body text := case when p_body ~ '[^[:space:]]' then p_body end;
    v_old_url text;
    v_new_url text;
    v_cache_hit boolean := false;
    v_cached_preview jsonb := null;
    v_next_preview jsonb;
    v_next_suppressed boolean;
    v_dispatch boolean := false;
begin
    if target.sender_id <> auth.uid()
        or target.deleted_at is not null
        or target.kind not in ('text', 'image', 'multi_image', 'video', 'audio_file', 'document')
        or target.created_at < now() - interval '15 minutes' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;
    if (target.kind = 'text' and v_body is null) or char_length(v_body) > 4000 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    if v_body is distinct from target.body then
        if target.kind = 'text' then
            v_old_url := public.extract_first_http_url(target.body);
            v_new_url := public.extract_first_http_url(v_body);
            if v_new_url is null then
                v_next_preview := null;
                v_next_suppressed := false;
            elsif v_new_url is not distinct from v_old_url then
                v_next_preview := target.link_preview;
                v_next_suppressed := target.link_preview_suppressed;
            else
                v_next_suppressed := false;
                select c.cache_hit, c.preview
                into v_cache_hit, v_cached_preview
                from public.cached_link_preview_for_url(v_new_url) c;
                v_next_preview := v_cached_preview;
                v_dispatch := not coalesce(v_cache_hit, false);
            end if;
        else
            v_next_preview := null;
            v_next_suppressed := false;
        end if;

        update public.messages
        set body = v_body,
            link_preview = v_next_preview,
            link_preview_suppressed = v_next_suppressed,
            edited_at = now(),
            updated_at = now()
        where id = target.id;

        update public.messages
        set updated_at = now()
        where reply_to_id = target.id;

        if v_dispatch then
            perform public.dispatch_link_unfurl(target.id);
        end if;
    end if;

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
        link_preview = null,
        link_preview_suppressed = false,
        reply_to_id = null,
        edited_at = null,
        deleted_at = now(),
        updated_at = now()
    where id = target.id;

    update public.messages
    set updated_at = now()
    where reply_to_id = target.id;

    return paths;
end;
$$;

create or replace function public.forward_message(
    p_source_message_id uuid,
    p_target_conversation_id uuid,
    p_client_id uuid
)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    source public.messages;
    existing public.messages;
    saved_id uuid;
    v_copied_preview jsonb;
    v_needs_unfurl boolean := false;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_source_message_id is null or p_target_conversation_id is null or p_client_id is null then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    if not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = p_target_conversation_id
          and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    select m.* into existing
    from public.messages m
    where m.sender_id = me
      and m.client_id = p_client_id;
    if existing.id is not null then
        if existing.conversation_id <> p_target_conversation_id then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
        return query select d.* from public.message_details d where d.id = existing.id;
        return;
    end if;

    select m.* into source from public.messages m where m.id = p_source_message_id;

    if source.id is null or not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = source.conversation_id
          and cp.user_id = me
    ) then
        raise exception 'message_not_found' using errcode = 'MC011';
    end if;

    if source.deleted_at is not null
       or source.kind in ('system', 'image', 'multi_image', 'video', 'audio', 'audio_file', 'document')
       or exists (
           select 1 from public.message_attachments a where a.message_id = source.id
       )
    then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;

    v_copied_preview := case when source.link_preview_suppressed then null else source.link_preview end;
    if source.kind = 'text'
       and not source.link_preview_suppressed
       and v_copied_preview is null
       and public.extract_first_http_url(source.body) is not null
    then
        v_needs_unfurl := true;
    end if;

    begin
        insert into public.messages (
            conversation_id, sender_id, client_id, kind, body, latitude, longitude, location_label,
            link_preview, link_preview_suppressed
        )
        values (
            p_target_conversation_id, me, p_client_id, source.kind, source.body,
            source.latitude, source.longitude, source.location_label,
            v_copied_preview, source.link_preview_suppressed
        )
        returning id into saved_id;

        insert into public.message_polls (message_id, multiple)
        select saved_id, p.multiple
        from public.message_polls p
        where p.message_id = source.id;

        insert into public.message_poll_options (message_id, position, text)
        select saved_id, o.position, o.text
        from public.message_poll_options o
        where o.message_id = source.id;

        if v_needs_unfurl then
            perform public.dispatch_link_unfurl(saved_id);
        end if;
    exception
        when unique_violation then
            select m.* into existing
            from public.messages m
            where m.sender_id = me
              and m.client_id = p_client_id;
            if existing.id is null or existing.conversation_id <> p_target_conversation_id then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
            return query select d.* from public.message_details d where d.id = existing.id;
            return;
    end;

    return query select d.* from public.message_details d where d.id = saved_id;
end;
$$;

notify pgrst, 'reload schema';
