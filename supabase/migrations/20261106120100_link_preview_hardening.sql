-- Copyright MetoChat contributors.
-- =============================================================================================
-- Link preview security & operational hardening (ADR 0045, review F-02 & F-05):
--
--   1. `link-previews` public read-only Storage bucket (2 MiB max, raster MIME allowlist
--      `image/jpeg`, `image/png`, `image/webp`, `image/gif`): `unfurl-link` downloads, magic-byte
--      verifies, and rehosts Open Graph thumbnails on Supabase Storage so recipient devices NEVER
--      connect directly to third-party servers even for preview images (eliminating zero-click IP
--      canary tracking and client-side LAN image redirects).
--   2. `public.purge_expired_link_previews(p_batch_limit)`: bounded opportunistic garbage
--      collector deleting expired `link_preview_cache` rows and their orphaned `link-previews`
--      Storage objects without requiring `pg_cron`, invoked automatically during quota checks.
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. First-party `link-previews` Storage bucket for server-verified Open Graph thumbnails
-- ---------------------------------------------------------------------------------------------

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
    'link-previews',
    'link-previews',
    true,
    2097152,
    array['image/jpeg', 'image/png', 'image/webp', 'image/gif']
)
on conflict (id) do update
    set public = excluded.public,
        file_size_limit = excluded.file_size_limit,
        allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists "Anyone can read cached link preview thumbnails" on storage.objects;

create policy "Anyone can read cached link preview thumbnails"
    on storage.objects for select
    to public
    using (bucket_id = 'link-previews');

-- ---------------------------------------------------------------------------------------------
-- 2. Bounded garbage collection of expired cache entries & orphaned rehosted thumbnails
-- ---------------------------------------------------------------------------------------------

create or replace function public.purge_expired_link_previews(p_batch_limit integer default 50)
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_deleted integer := 0;
    v_orphan_names text[];
begin
    with doomed as (
        select c.url_hash, c.preview ->> 'image_url' as image_url
        from public.link_preview_cache c
        where c.expires_at <= now()
        order by c.expires_at asc
        limit least(greatest(coalesce(p_batch_limit, 50), 1), 200)
        for update skip locked
    ),
    deleted_rows as (
        delete from public.link_preview_cache c
        using doomed d
        where c.url_hash = d.url_hash
        returning d.image_url
    )
    select
        count(*),
        coalesce(
            array_agg(distinct regexp_replace(dr.image_url, '^.*/storage/v1/object/public/link-previews/', ''))
            filter (where dr.image_url like '%/storage/v1/object/public/link-previews/%'),
            '{}'::text[]
        )
    into v_deleted, v_orphan_names
    from deleted_rows dr;

    if cardinality(v_orphan_names) > 0 then
        perform set_config('storage.allow_delete_query', 'true', true);
        delete from storage.objects o
        where o.bucket_id = 'link-previews'
          and o.name = any (v_orphan_names)
          and not exists (
              select 1
              from public.messages m
              where m.deleted_at is null
                and (m.link_preview ->> 'image_url') like ('%/storage/v1/object/public/link-previews/' || o.name)
          )
          and not exists (
              select 1
              from public.link_preview_cache c
              where c.expires_at > now()
                and (c.preview ->> 'image_url') like ('%/storage/v1/object/public/link-previews/' || o.name)
          );
    end if;

    return v_deleted;
end;
$$;

revoke execute on function public.purge_expired_link_previews(integer) from public, anon, authenticated;
grant execute on function public.purge_expired_link_previews(integer) to service_role;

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

    perform public.purge_expired_link_previews(50);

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

notify pgrst, 'reload schema';
