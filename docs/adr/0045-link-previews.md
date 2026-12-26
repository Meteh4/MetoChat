<!--suppress SpellCheckingInspection -->
# ADR 0045: Server-side link previews with SSRF protection, Storage rehosting, and adaptive bubble cards

- **Status:** Accepted
- **Date:** 2026-10-23

## Context

URLs shared in MetoChat messages previously appeared as unstyled, non-clickable plain text with no
card summary. Readers could not tell whether a link pointed to an article, documentation page,
media post, repository, or suspicious site before copying and opening it manually.

Unfurling URLs directly on client devices introduces severe security, privacy, and UX defects:

1. **Client IP disclosure & tracking beacons (`security-appsec-engineer`):** if every recipient's
   phone or desktop fetches the target page HTML (or even external `og:image` URLs directly), an
   attacker can send one URL to a 50-person group and harvest the real IP addresses, User-Agents,
   and read timestamps of every participant the instant they open the chat.
2. **Client-supplied phishing spoofing:** if clients unfurl locally and send `{ title, domain,
   description, image_url }` inside `send_message`, a modified client can attach a fake card
   claiming `domain: "bank.example"` to `url: "https://phishing.example"`.
3. **Server-Side Request Forgery (SSRF):** moving HTML and image fetching to a Supabase Edge
   Function shifts the attack surface to the server network perimeter unless outbound targets,
   redirects, DNS records, ports, protocols, MIME types, dimensions, and byte budgets are strictly
   validated on every hop.

## Decisions

### 1. Server-only unfurling via `unfurl-link` with five-layer SSRF protection (`index.ts` v6)

All HTML, oEmbed, rich media, and thumbnail fetching runs exclusively inside
`supabase/functions/unfurl-link/index.ts`. Clients **never** fetch third-party HTML or third-party
preview thumbnails directly.

Every candidate page URL, every manual HTTP redirect hop (`redirect: "manual"`, max 4 hops), every
oEmbed/API call, and every candidate `og:image` URL passes a five-layer SSRF gate:

1. **Protocol allowlist:** `https:` and `http:` only for target pages (`https:` → `http:` redirect
   downgrades are blocked with `protocol_downgrade_blocked`), and **`https:` strictly** for
   subresources and metadata APIs.
2. **Port, authority & Unicode hygiene:** default ports only (`443` for `https:`, `80` for `http:`),
   zero userinfo credentials (`user:pass@host` rejected), max length 2,048 characters, zero control
   or bidirectional override characters (`U+202A..U+202E`, `U+2066..U+2069`), and full Punycode IDN
   normalization with fullwidth delimiter spoofing rejection (`MessageLinks`).
3. **Host policy (`LINK_PREVIEW_ALLOWED_HOSTS` & `LINK_PREVIEW_BLOCKED_HOSTS`):** raw
   IPv4/IPv6/hex/octal/integer literals, single-label names, reserved internal suffixes
   (`.localhost`, `.local`, `.internal`, `.home.arpa`, `.lan`, `.corp`, `.intranet`, `.onion`,
   `.invalid`), `metadata.google.internal`, and the project's own Supabase hostname are unconditionally
   rejected. By default (`LINK_PREVIEW_ALLOWED_HOSTS` unset or `"*"`), `unfurl-link` runs in public
   Global-Unicast web mode so general websites and external CDNs work seamlessly while every hop
   enforces full DNS Global Unicast verification; operators can lock deployments to a curated preset
   (`"@curated"` / `"+extra.app"`), a custom allowlist, or block specific domains via
   `LINK_PREVIEW_BLOCKED_HOSTS`.
4. **Pre-hop & post-header DNS Global Unicast verification:** `A` and `AAAA` records are resolved
   before each hop and re-verified after receiving response headers (defeating 0-TTL DNS
   rebinding). At least one address must resolve, and **every** resolved IP must belong to public
   IANA Global Unicast space — blocking RFC 1918 private ranges, `127.0.0.0/8`, link-local / cloud
   IMDS `169.254.0.0/16`, CGNAT `100.64.0.0/10`, multicast, broadcast, non-`2000::/3` IPv6 (`::1`,
   `::ffff:0:0/96`, `fc00::/7`, `fe80::/10`), Teredo, documentation/benchmark prefixes, and
   private IPv4 embeds inside `2002::/16` (6to4) and `64:ff9b::/96` (NAT64).
5. **Curated oEmbed + rich X media, bot-wall filtering, raster dimension sniffing & Storage rehosting:**
   - SPA/media platforms (`YouTube` including `youtu.be`, `/shorts/`, `/live/`, `/playlist`,
     `Spotify`, `Vimeo`, `Reddit`, `TikTok`, `SoundCloud`) resolve through verified HTTPS first-party
     oEmbed endpoints (`64 KiB` max JSON, native `1280×720` `maxresdefault.jpg` preferred for
     YouTube), and `X` / `Twitter` status links resolve rich text + photo/video thumbnails via
     `api.fxtwitter.com` with automatic `publish.twitter.com/oembed` fallback.
   - General web pages read only `text/html` and `application/xhtml+xml` up to `</head>` or
     `512 KiB` (`MAX_HTML_BYTES`) under a `5,000 ms` `AbortController` deadline, filtering out
     Cloudflare/WAF/interstitial challenge titles (`isBotChallengeOrEmptyShellTitle`) so poison
     pages are never cached as ready cards.
   - Every candidate thumbnail (`2 MiB` max, `3,500 ms` timeout) is magic-byte- and dimension-verified
     (`sniffSafeRasterImage`: `JPEG`, `PNG`, `WebP`, `GIF` only, `>= 64×64 px` — rejecting SVGs,
     HTML polyglots, `1×1` tracking pixels, and tiny favicons) and rehosted into the public
     `link-previews` Supabase Storage bucket.

### 2. Schema, caching, concurrency, search, and lifecycle (`20261106120000..20261106120300`)

- `public.messages` stores `link_preview jsonb` and `link_preview_suppressed boolean not null default false`,
  enforced by `messages_link_preview_shape` (`CHECK` constraint, including optional positive raster
  `image_width` and `image_height` added in `20261106120300_link_preview_dimensions.sql`).
- `persistMessagePreview` uses an atomic compare-and-set filter (`body=eq.<expectedBody>&link_preview=is.null`)
  so slow background workers never overwrite concurrent `edit_message` updates.
- `public.cached_link_preview_for_url` normalizes URL `#fragment` suffixes and bare-origin trailing
  slashes so composer-previewed links attach synchronously inside `send_message` and `edit_message`
  with zero flicker on commit (`OfflineFirstMessageRepository.commit` also preserves local optimistic
  cards across server round trips).
- `public.message_details` enriches `reply_to.body` for bare-URL text messages with the unfurled
  `link_preview ->> 'title'` (matching client `Message.toReplyPreview()`), and `public.search_messages`
  (backed by partial `pg_trgm` GIN index `messages_link_preview_trgm_idx`) matches `title`,
  `description`, `site_name`, and `domain` alongside `body`.
- `public.purge_expired_link_previews` sweeps expired `link_preview_cache` entries and unreferenced
  `link-previews` Storage thumbnails opportunistically during `consume_link_unfurl_quota` (fail-closed,
  20 live outbound fetches/minute/user).
- `delete_message_for_everyone` wipes `link_preview = null`; `forward_message` copies validated
  `link_preview` metadata with zero re-fetch; `export-user-data` exports non-deleted `link_preview`s.

### 3. Client architecture, adaptive layout, contrast, actions, and accessibility

- **Three-layer model separation & Room v18 migration (`MIGRATION_17_18`):** `LinkPreviewDto` →
  sanitized `LinkPreview` (`MessageLinks`) → `@Immutable` `LinkPreviewUi` / `TextLinkUi` /
  `ComposerLinkPreviewUi`, persisted offline in `messages.link_preview_json`.
- **Adaptive `LinkPreviewCard` (`16:9` Hero vs `1:1` Compact Thumbnail):** inspects decoded image
  aspect ratio via `resolveLinkPreviewImageLayout` — landscape banners (`>= 1.25:1`) expand into a
  `140.dp` top hero banner while `1:1` / portrait art (`< 1.25:1`, e.g. Spotify album art, GitHub
  avatars) renders uncropped in a `60.dp` rounded side-by-side thumbnail, pairing bounded M3 ripple
  (`LocalIndication.current`) with `0.985f` spring press feedback in `graphicsLayer`.
- **Actions, search & screen-reader parity:** the message menu (`MessageActionsMenu`, formerly
  `MessageActionsSheet`, [ADR 0005](0005-message-actions.md) §7) exposes a dedicated **Copy link**
  action (`primaryLinkUrl`), `ChatViewModel` surfaces unfurled titles & domains in in-chat search
  snippets, `ComposerLinkPreviewBar` announces state changes politely via `LiveRegionMode.Polite`,
  and `MessageBubble` registers disambiguated `CustomAccessibilityAction`s for every link in
  multi-link messages.
