<!--suppress SpellCheckingInspection -->
# ADR 0045: Server-side link previews with SSRF allowlist and anti-spoofing bubble cards

- **Status:** Accepted
- **Date:** 2026-10-22

## Context

URLs shared in MetoChat messages previously appeared as unstyled, non-clickable plain text with no
card summary. Readers could not tell whether a link pointed to an article, documentation page,
repository, or suspicious site before copying and opening it manually.

Unfurling URLs directly on client devices introduces severe security, privacy, and UX defects:

1. **Client IP disclosure & tracking beacons (`security-appsec-engineer`):** if every recipient's
   phone or desktop fetches the target page HTML, an attacker can send one URL to a 50-person group
   and harvest the real IP addresses, User-Agents, and timestamps of every participant the instant
   they open the chat.
2. **Client-supplied phishing spoofing:** if clients unfurl locally and send `{ title, domain,
   description, image_url }` inside `send_message`, a modified client can attach a fake card
   claiming `domain: "bank.example"` to `url: "https://phishing.example"`.
3. **Server-Side Request Forgery (SSRF):** moving HTML fetching to a Supabase Edge Function shifts
   the attack surface to the server network perimeter unless outbound targets, redirects, DNS
   records, ports, protocols, MIME types, and byte budgets are strictly allowlisted.

## Decisions

### 1. Server-only unfurling via `unfurl-link` with multi-layer positive SSRF allowlist

All HTML metadata extraction runs exclusively inside `supabase/functions/unfurl-link/index.ts`.
Clients **never** fetch third-party HTML directly.

Every candidate page URL, every manual HTTP redirect hop (`redirect: "manual"`, max 3 hops), and
every candidate `og:image` URL is checked against a five-layer positive allowlist policy:

1. **Protocol allowlist:** `https:` and `http:` only for target pages (`https:` → `http:` redirect
   downgrades are blocked), and **`https:` strictly** for `image_url` subresources.
2. **Port & authority allowlist:** only default ports (`443` for `https:`, `80` for `http:`), zero
   userinfo credentials (`user:pass@host` rejected), max length 2,048 characters, no control/bidi
   characters.
3. **Hostname & default-deny domain allowlist:** raw IPv4/IPv6/hex/octal/integer literals,
   single-label names, reserved internal suffixes (`.localhost`, `.local`, `.internal`,
   `.home.arpa`, `.lan`, `.corp`, `.intranet`, `.onion`, `.invalid`), `metadata.google.internal`,
   and the project's own Supabase hostname are rejected. When `LINK_PREVIEW_ALLOWED_HOSTS` is unset,
   `unfurl-link` enforces the built-in default-deny `DEFAULT_ALLOWED_HOST_PATTERNS` allowlist
   (trusted developer, documentation, media, encyclopedic, and major international/Turkish news
   domains plus their CDNs — blocking unlisted domains pre-DNS with `host_not_allowlisted`).
   Operators can append extra domains via `LINK_PREVIEW_ALLOWED_HOSTS="+example.app"`, replace the
   list with a custom comma-separated set, or explicitly opt into public-web mode with `"*"`.
4. **Pre-hop & post-header DNS Global Unicast verification:** `A` and `AAAA` records are resolved
   before each hop and re-verified after receiving response headers (defeating 0-TTL DNS
   rebinding). At least one address must resolve, and **every** resolved IP must belong to public
   IANA Global Unicast space — blocking RFC 1918 private ranges, `127.0.0.0/8`, link-local / cloud
   IMDS `169.254.0.0/16`, CGNAT `100.64.0.0/10`, multicast, broadcast, non-`2000::/3` IPv6 (`::1`,
   `::ffff:0:0/96`, `fc00::/7`, `fe80::/10`), Teredo, documentation/benchmark prefixes, and
   private IPv4 embeds inside `2002::/16` (6to4) and `64:ff9b::/96` (NAT64).
5. **Curated first-party oEmbed, Content-Type allowlist, bounded streaming & thumbnail rehosting:**
   major SPA/media platforms that serve unpopulated client-rendered shells to cloud datacenter IPs
   (`YouTube` including `youtu.be`, `/shorts/`, `/live/`, `/playlist`, `Spotify`, `Vimeo`, `X`,
   `Reddit`, `TikTok`, and `SoundCloud`) resolve through hardcoded HTTPS first-party RFC oEmbed
   endpoints (`64 KiB` max JSON, full SSRF + DNS Global Unicast verification, preferring native
   16:9 `maxresdefault.jpg` thumbnails with automatic fallback to `oembed.thumbnail_url`). General
   web pages read only `text/html` and `application/xhtml+xml` responses up to `</head>` or
   `512 KiB` (`MAX_HTML_BYTES`) under a `5,000 ms` `AbortController` deadline. Every candidate
   thumbnail is fetched by `unfurl-link` under the same SSRF policy (`2 MiB` max, `3,500 ms`
   timeout), magic-byte-verified as `JPEG`, `PNG`, `WebP`, or `GIF` (`sniffSafeRasterImage` —
   rejecting SVG/HTML polyglots), and rehosted into the public `link-previews` Supabase Storage
   bucket so client devices make **zero** requests to third-party servers.

### 2. Schema, caching, rate limiting, and full message lifecycle (`20261106120000_link_previews.sql`)

- `public.messages` gains `link_preview jsonb` and `link_preview_suppressed boolean not null default false`,
  guarded by `messages_link_preview_shape` (`CHECK` constraint enforcing `kind = 'text'`,
  `deleted_at is null`, `not link_preview_suppressed`, `https://`-only `image_url`, and strict
  per-field character limits).
- `public.message_details` appends `case when m.deleted_at is null then m.link_preview end as link_preview`
  as its trailing column so `get_messages`, `get_message_changes`, `search_messages`,
  `get_starred_messages`, `send_message`, `edit_message`, and `forward_message` return it
  automatically without breaking older clients.
- `public.link_preview_cache` stores SHA-256-keyed positive (`ready`, 24h TTL) and negative
  (`empty`, 1h TTL) entries under `service_role`-only access. When a user previews a URL in the
  composer before sending, `send_message` hits `link_preview_cache` synchronously inside the same
  transaction so the stored row carries `link_preview` on commit with zero extra round trips; on a
  cache miss, `dispatch_link_unfurl` triggers `unfurl-link` asynchronously via `pg_net` (with a
  best-effort authenticated client fallback when Vault secrets are absent).
- `public.link_unfurl_rate_limits` + `consume_link_unfurl_quota` enforce a 20-requests-per-minute
  live unfurl budget per user.
- `edit_message` clears or refreshes `link_preview` whenever the primary URL changes or is removed;
  `delete_message_for_everyone` wipes `link_preview = null`; `forward_message` copies validated
  `link_preview` metadata onto the forwarded message without re-fetching; `export-user-data`
  includes `link_preview` for non-deleted messages in DSAR exports.

### 3. Client architecture, UI/UX, contrast, and motion (`core:*`, `feature:chat:impl`)

- **Three-layer model separation & Room migration (`17 → 18`):** `LinkPreviewDto` (`core:network`)
  → sanitized `LinkPreview` (`core:model` + `MessageLinks` in `core:domain`) → immutable
  `LinkPreviewUi` / `TextLinkUi` / `ComposerLinkPreviewUi` (`feature:chat:impl`), cached locally in
  `MessageEntity.link_preview_json` so link cards render offline without network access.
- **Anti-spoofing domain trust UX:** both `unfurl-link` and `MessageLinks.sanitizePreview` derive
  `domain` strictly from the verified destination URL host (ignoring `<meta property="og:url">`),
  strip Unicode bidirectional overrides (`U+202A..U+202E`, `U+2066..U+2069`), and render `domain`
  ahead of `siteName` so a long untrusted `og:site_name` never truncates the real target host.
- **WCAG AA/AAA contrast & gesture harmony:**
  - Inline clickable URLs use underlined `LinkAnnotation.Url` spans at `7.21:1` contrast on own
    bubbles and `5.27:1` (Light) / `8.46:1` (Dark) on received bubbles, gated by `interactive` so
    long-press selection and multi-selection taps never accidentally open links.
  - `LinkPreviewCard` renders on `surfaceContainerLow` (`15.48:1` / `13.26:1` title contrast,
    `8.43:1` / `10.06:1` description contrast, `5.82:1` / `10.06:1` domain contrast), smoothly
    expands below the message text via `AnimatedVisibility` without shifting text mid-read,
    collapses broken `og:image` loads gracefully, and exposes TalkBack/VoiceOver custom actions.
  - `ComposerLinkPreviewBar` shows live server unfurl progress above the composer and lets senders
    dismiss the preview (`×` → `p_suppress_link_preview = true`) before sending.
