-- Copyright MetoChat contributors.
-- =============================================================================================
-- Server-authored link preview thumbnail dimensions (`image_width`, `image_height`) (ADR 0045):
--
--   Persisting verified raster dimensions alongside `image_url` allows clients (`LinkPreviewCard`)
--   to classify landscape hero banners (`16:9` / `1.91:1`) vs compact square thumbnails (`1:1`) on
--   Frame 0 before image decoding begins — eliminating layout shifts and scroll animation replays
--   inside `LazyColumn` even on cold offline launches (R-MOT-3).
-- =============================================================================================

alter table public.messages
    drop constraint if exists messages_link_preview_shape;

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
            and (
                not (link_preview ? 'image_width')
                or (
                    jsonb_typeof(link_preview -> 'image_width') = 'number'
                    and (link_preview -> 'image_width')::integer between 1 and 16384
                )
            )
            and (
                not (link_preview ? 'image_height')
                or (
                    jsonb_typeof(link_preview -> 'image_height') = 'number'
                    and (link_preview -> 'image_height')::integer between 1 and 16384
                )
            )
        )
    );

notify pgrst, 'reload schema';
