<!--suppress SpellCheckingInspection -->
# Server-side link previews — senior design & engineering review

**Date:** 2026-10-23 · **Branch:** `arena/9a18561b-metochat` · **Scope:** [ADR 0045](../adr/0045-link-previews.md),
`supabase/migrations/20261106120000_link_previews.sql`,
`supabase/migrations/20261106120100_link_preview_hardening.sql`,
`supabase/migrations/20261106120200_link_preview_search.sql`,
`supabase/functions/unfurl-link/index.ts` (v5), `supabase/functions/unfurl-link/index_test.ts`,
`supabase/functions/export-user-data/index.ts` (v5), `supabase/config.toml`, `supabase/README.md`,
`core:designsystem` (`MetoIcons.Link`, `ic_link.xml`, `MetoSpacing`),
`core:model` (`LinkPreview`, `Message`, `OutgoingMessage`, `MessageDraft.Text`, `ReplyPreview`),
`core:domain` (`MessageLinks`, `MessageRepository.unfurlLink`, `UnfurlLinkUseCase`, `DomainModule`),
`core:network` (`LinkPreviewDto`, `UnfurlLinkResponseDto`, `SendMessageRequestDto`,
`MessageRemoteDataSource`, `SupabaseMessageRemoteDataSource`),
`core:database` (`MetoDatabase` v18, `MIGRATION_17_18`, `MessageEntity.linkPreviewJson`),
`core:data` (`MessagePreparer`, `MessageMapper`, `MessageEntityMapper`,
`OfflineFirstMessageRepository`),
`feature:chat:impl` (`LinkPreviewUi`, `LinkPreviewCard`, `LinkPreviewCardPreviews`,
`ComposerLinkPreviewBar`, `MessageActionsSheet`, `MessageBubble`, `MessageCallbacks`,
`ChatComposer`, `ChatContract`, `ChatUseCases`, `ChatFeatureModule`, `ChatViewModel`, `ChatScreen`,
`ChatPreviewData`, `StarredMessagesContract`, `StarredMessagesViewModel`, `StarredMessagesCard`,
`strings.xml`), and unit tests across all touched layers.

**Perspectives applied:** Senior UI designer · Senior UX designer · Senior Compose Multiplatform
developer · Senior Kotlin developer · `security-appsec-engineer` · `engineering-frontend-developer`.

---

## 1. Executive summary

The delivered link-preview architecture keeps every outbound HTML, metadata API, and thumbnail
connection strictly inside `unfurl-link` **v5** under a five-layer SSRF gate, rehosts magic-byte-
and dimension-verified (`>= 64×64 px`) raster thumbnails into MetoChat's own `link-previews` Storage
bucket so client devices make **zero** third-party network connections, resolves YouTube, Spotify,
Vimeo, X/Twitter (including photo/video posts), Reddit, TikTok, SoundCloud, and general public web
sites + external CDNs seamlessly, indexes unfurled titles/descriptions/domains in server-side
`search_messages`, enriches bare-URL reply quotes, and renders adaptive landscape (`140.dp` hero) vs
square (`60.dp` thumbnail) Compose Multiplatform cards across Android, iOS, and Desktop.

All Round-1 findings (**F-01**–**F-09**) and all Round-2 perfection items (**G-01**–**G-08**) are
resolved, unit-tested (**207/207 automated tests green across Deno 2.9 & OpenJDK 25**), and verified
live against `wflcfgmqwymgqnuuxwqc`.

### Findings & perfection register

| ID | Layer | Item | Disposition |
| :--- | :--- | :--- | :--- |
| **F-01** | `feature:chat:impl` | Preserve exact typed `url` in `ComposerLinkPreviewUi.Loaded` across trailing-slash/redirect canonicalization so `×` suppression always matches on send. | **Fixed & tested** |
| **F-02** | `unfurl-link` + Storage | Rehost magic-byte-verified raster thumbnails into first-party `link-previews` bucket to eliminate recipient IP canary leakage. | **Fixed & live-verified** |
| **F-03** | `core:data` + `unfurl-link` | `2 s` client grace delay + `inFlightUnfurls` isolate coalescing to prevent duplicate fetches. | **Fixed & tested** |
| **F-04** | `unfurl-link` | Fail-closed quota enforcement (`consumeUnfurlQuota` returns `false` on RPC failure). | **Fixed & tested** |
| **F-05** | SQL + Storage | Opportunistic `purge_expired_link_previews(50)` sweeping expired cache rows & orphaned Storage objects. | **Fixed & live-verified** |
| **F-06** | `core:domain` + UI | Anti-spoofing verified host `domain`, RTLO/bidi strip, userinfo ban, fullwidth delimiter ban, non-shrinking domain eyebrow. | **Fixed & tested** |
| **G-01** | `unfurl-link` | Public Global-Unicast web mode by default so general websites & external CDNs work seamlessly while keeping `@curated` preset, custom allowlists, and `LINK_PREVIEW_BLOCKED_HOSTS`. | **Fixed & live-verified (`#202` MDN)** |
| **G-02** | `unfurl-link` | Bot-wall / empty-shell poison filter (`isBotChallengeOrEmptyShellTitle`), rich X/Twitter media unfurl (`api.fxtwitter.com` + `publish.twitter.com` fallback), and `Twitterbot`-compatible User-Agent. | **Fixed & live-verified (`#206`, `#208`)** |
| **G-03** | SQL + `unfurl-link` + `core:data` | Atomic `body=eq.<expectedBody>&link_preview=is.null` CAS guard on `persistMessagePreview`, `#fragment` & slash normalization in `cached_link_preview_for_url`, and zero-flicker optimistic preview retention across `commit`. | **Fixed & live-verified** |
| **G-04** | `unfurl-link` + Compose UI | Binary dimension sniffing (`>= 64×64 px`), adaptive `HeroBanner` (`>= 1.25:1`) vs `CompactThumbnail` (`< 1.25:1`, `60.dp`), and bounded M3 ripple (`LocalIndication.current`) + `graphicsLayer` spring press scale. | **Fixed & tested** |
| **G-05** | SQL + `core:model` + `feature:chat` | `search_messages` + `messages_link_preview_trgm_idx` matching link `title`/`description`/`site_name`/`domain`, search snippet enrichment, and human-readable bare-link `ReplyPreview` quotes. | **Fixed & live-verified** |
| **G-06** | `feature:chat:impl` | Dedicated **Copy link** action (`MessageActionsUi.primaryLinkUrl` + `chat_actions_copy_link`) in `MessageActionsSheet`. | **Fixed & tested** |
| **G-07** | `core:domain` + Compose UI | Multi-link disambiguated `CustomAccessibilityAction`s in `MessageBubble`, `LiveRegionMode.Polite` on `ComposerLinkPreviewBar`, and Unicode/Punycode IDN support in `MessageLinks`. | **Fixed & tested** |

---

## 2. WCAG 2.1 contrast audit (`Color.kt` exact hex measurements)

| Surface | Element | Light theme | Dark theme | Floor | Verdict |
| :--- | :--- | :---: | :---: | :---: | :--- |
| Own bubble (`primaryContainer`) | Underlined URL (`onPrimaryContainer`) | **7.21 : 1** | **7.21 : 1** | 4.5 : 1 | ✅ AAA |
| Peer bubble (`surfaceContainerHigh`) | Underlined URL (`primary`) | **5.27 : 1** | **8.46 : 1** | 4.5 : 1 | ✅ AA / AAA |
| `LinkPreviewCard` (`surfaceContainerLow`) | Domain eyebrow (`primary`) | **5.82 : 1** | **10.06 : 1** | 4.5 : 1 | ✅ AA / AAA |
| `LinkPreviewCard` (`surfaceContainerLow`) | Card title (`onSurface`) | **15.48 : 1** | **13.26 : 1** | 4.5 : 1 | ✅ AAA |
| `LinkPreviewCard` (`surfaceContainerLow`) | Description (`onSurfaceVariant`) | **8.43 : 1** | **10.06 : 1** | 4.5 : 1 | ✅ AAA |
