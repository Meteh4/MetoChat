-- Copyright MetoChat contributors.
-- =============================================================================================
-- Link preview search, bare-link reply quotes, and canonical cache lookup (ADR 0045, G-03 & G-05):
--
--   1. `public.cached_link_preview_for_url(p_url)`: normalizes URL fragments (`#...`) and bare
--      origin trailing slashes (`https://example.com` <-> `https://example.com/`) when looking up
--      SHA-256 keys in `public.link_preview_cache`, guaranteeing synchronous 0ms attachment inside
--      `send_message` and `edit_message` even when fragments or trailing slashes differ.
--   2. `public.message_details`: enriches `reply_to.body` for bare-URL text messages with the
--      unfurled `link_preview ->> 'title'` when present so replies quote human-readable titles
--      (e.g. "Tame Impala - Loser (Official Video)") instead of opaque tracking query strings,
--      matching client-side `Message.toReplyPreview()`.
--   3. `public.search_messages`: extends server-side conversation search + best-effort `pg_trgm`
--      GIN index to match `link_preview` `title`, `description`, `site_name`, and `domain` alongside
--      `body` while preserving all visibility, clear-chat, hidden-message, and keyset cursor rules.
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. Fragment- and trailing-slash-aware synchronous cache lookup
-- ---------------------------------------------------------------------------------------------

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
    v_trimmed text;
    v_no_fragment text;
    v_with_slash text;
    v_hashes text[];
    v_row public.link_preview_cache;
begin
    cache_hit := false;
    preview := null;

    if p_url is null then
        return;
    end if;

    v_trimmed := btrim(p_url);
    if v_trimmed = '' or char_length(v_trimmed) > 2048 then
        return;
    end if;

    v_no_fragment := regexp_replace(v_trimmed, '#.*$', '');
    v_with_slash := case
        when v_no_fragment ~* '^https?://[^/?#]+$' then v_no_fragment || '/'
        else v_no_fragment
    end;

    v_hashes := array[
        encode(extensions.digest(convert_to(v_trimmed, 'UTF8'), 'sha256'), 'hex'),
        encode(extensions.digest(convert_to(v_no_fragment, 'UTF8'), 'sha256'), 'hex'),
        encode(extensions.digest(convert_to(v_with_slash, 'UTF8'), 'sha256'), 'hex')
    ];

    select c.* into v_row
    from public.link_preview_cache c
    where c.url_hash = any (v_hashes)
      and c.expires_at > now()
    order by (c.status = 'ready') desc, c.fetched_at desc
    limit 1;

    if found then
        cache_hit := true;
        preview := case when v_row.status = 'ready' then v_row.preview else null end;
    end if;
end;
$$;

revoke execute on function public.cached_link_preview_for_url(text) from public, anon, authenticated;

-- ---------------------------------------------------------------------------------------------
-- 2. `public.message_details`: human-readable reply quotes for bare-URL messages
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
                'body', left(
                    coalesce(
                        case
                            when r.kind = 'text'
                                 and r.deleted_at is null
                                 and nullif(btrim(r.link_preview ->> 'title'), '') is not null
                                 and btrim(r.body) ~* '^https?://[^[:space:]]+$'
                            then btrim(r.link_preview ->> 'title')
                        end,
                        r.body,
                        r.location_label
                    ),
                    200
                ),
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
-- 3. `public.search_messages`: match unfurled link titles, descriptions, site names, and domains
-- ---------------------------------------------------------------------------------------------

do $$
begin
    if exists (select 1 from pg_extension where extname = 'pg_trgm') then
        create index if not exists messages_link_preview_trgm_idx
            on public.messages
            using gin (
                (
                    coalesce(link_preview ->> 'title', '') || ' ' ||
                    coalesce(link_preview ->> 'description', '') || ' ' ||
                    coalesce(link_preview ->> 'site_name', '') || ' ' ||
                    coalesce(link_preview ->> 'domain', '')
                ) extensions.gin_trgm_ops
            )
            where link_preview is not null and deleted_at is null;
    end if;
exception when others then
    raise warning 'Trigram index for link preview search could not be created: %', sqlerrm;
end;
$$;

create or replace function public.search_messages(
    p_conversation_id uuid,
    p_query text,
    p_before_created_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 30
)
returns setof public.message_details
language sql
stable
security invoker
set search_path = ''
as $$
    with search as (
        select left(btrim(coalesce(p_query, '')), 64) as term
    ),
    pattern as (
        select replace(replace(replace(search.term, '\', '\\'), '%', '\%'), '_', '\_') as escaped
        from search
        where search.term <> ''
    )
    select d.*
    from public.message_details d
    join public.conversation_participants me
      on me.conversation_id = d.conversation_id
     and me.user_id = (select auth.uid())
    where d.conversation_id = p_conversation_id
      and d.deleted_at is null
      and d.body is not null
      and (me.cleared_at is null or d.created_at > me.cleared_at)
      and not exists (
          select 1
          from public.message_hidden h
          where h.user_id = me.user_id
            and h.message_id = d.id
      )
      and (
          d.body ilike ('%' || (select escaped from pattern) || '%') escape '\'
          or (
              d.link_preview is not null
              and (
                  (d.link_preview ->> 'title') ilike ('%' || (select escaped from pattern) || '%') escape '\'
                  or (d.link_preview ->> 'description') ilike ('%' || (select escaped from pattern) || '%') escape '\'
                  or (d.link_preview ->> 'site_name') ilike ('%' || (select escaped from pattern) || '%') escape '\'
                  or (d.link_preview ->> 'domain') ilike ('%' || (select escaped from pattern) || '%') escape '\'
              )
          )
      )
      and (
          p_before_created_at is null
          or (d.created_at, d.id) < (
              p_before_created_at,
              coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid)
          )
      )
    order by d.created_at desc, d.id desc
    limit least(greatest(coalesce(p_limit, 30), 1), 100);
$$;

comment on function public.search_messages(uuid, text, timestamptz, uuid, integer) is
    'Messages of one conversation whose text, caption, or unfurled link preview metadata contains '
    'p_query, newest first and keyset-paginated; the same visibility rules as get_messages.';

revoke execute on function public.search_messages(uuid, text, timestamptz, uuid, integer) from public, anon;
grant execute on function public.search_messages(uuid, text, timestamptz, uuid, integer) to authenticated;

notify pgrst, 'reload schema';
