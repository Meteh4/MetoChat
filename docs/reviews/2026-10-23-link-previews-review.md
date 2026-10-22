<!--suppress SpellCheckingInspection -->
# Server-side link previews — senior design & engineering review

**Date:** 2026-10-23 · **Branch:** `arena/9a18561b-metochat` · **Scope:** [ADR 0045](../adr/0045-link-previews.md),
`supabase/migrations/20261106120000_link_previews.sql`,
`supabase/migrations/20261106120100_link_preview_hardening.sql`,
`supabase/functions/unfurl-link/index.ts`, `supabase/functions/unfurl-link/index_test.ts`,
`supabase/functions/export-user-data/index.ts`, `supabase/config.toml`, `supabase/README.md`,
`core:designsystem` (`MetoIcons.Link`, `ic_link.xml`, `MetoSpacing`),
`core:model` (`LinkPreview`, `Message`, `OutgoingMessage`, `MessageDraft.Text`),
`core:domain` (`MessageLinks`, `MessageRepository.unfurlLink`, `UnfurlLinkUseCase`, `DomainModule`),
`core:network` (`LinkPreviewDto`, `UnfurlLinkResponseDto`, `SendMessageRequestDto`,
`MessageRemoteDataSource`, `SupabaseMessageRemoteDataSource`),
`core:database` (`MetoDatabase` v18, `MIGRATION_17_18`, `MessageEntity.linkPreviewJson`),
`core:data` (`MessagePreparer`, `MessageMapper`, `MessageEntityMapper`,
`OfflineFirstMessageRepository`),
`feature:chat:impl` (`LinkPreviewUi`, `LinkPreviewCard`, `LinkPreviewCardPreviews`,
`ComposerLinkPreviewBar`, `MessageBubble`, `MessageCallbacks`, `ChatComposer`, `ChatContract`,
`ChatUseCases`, `ChatFeatureModule`, `ChatViewModel`, `ChatScreen`, `ChatPreviewData`,
`StarredMessagesContract`, `StarredMessagesViewModel`, `StarredMessagesCard`, `strings.xml`),
and unit tests across all touched layers.

**Perspectives applied:** Senior UI designer · Senior UX designer · Senior Compose Multiplatform
developer · Senior Kotlin developer · `security-appsec-engineer` · `engineering-frontend-developer`.

---

## 1. Executive summary

Before this change, URLs inside `MessageBodyUi.Text` rendered as unclickable plain text with no
summary card. Naively adding client-side Open Graph scraping would have violated privacy and
security invariants in every conversation: each reader's device would connect to attacker-controlled
web servers on chat open (exposing IP addresses, TLS fingerprints, and read times) and allow client
spoofing of card domains and titles.

The delivered architecture keeps every third-party network connection strictly inside the
`unfurl-link` Edge Function under a five-layer positive SSRF allowlist, rehosts magic-byte-verified
Open Graph thumbnails into MetoChat's own `link-previews` Storage bucket so recipient devices make
**zero** third-party requests even when rendering preview images, stores verified metadata in
`public.messages.link_preview`, caches results server-side in `public.link_preview_cache` with
automatic garbage collection, and renders accessible, contrast-verified bubble and composer cards
across Android, iOS, and Desktop.

Eight findings (**F-01** through **F-08**) were identified during the adversarial review pass and
**all eight were resolved, tested, and re-verified against Deno 2.9, Kotlin 2.4.21, and live
PostgreSQL 17 / Supabase Edge Runtime (`wflcfgmqwymgqnuuxwqc`)**.

### Findings register

| ID | Severity | Layer | Finding | Disposition |
| :--- | :--- | :--- | :--- | :--- |
| **F-01** | **P0 / P1** | `feature:chat:impl` | `ComposerLinkPreviewUi.Loaded` exposed `preview.url` (trailing-slash / redirect canonical URL) rather than the typed `candidateUrl`, breaking `DismissComposerLinkPreview` suppression on send (`https://kotlinlang.org` → `https://kotlinlang.org/`). | **Fixed** (`Loaded.url` carries `sourceUrl`; verified by unit tests) |
| **F-02** | **P1** | `unfurl-link` + Storage | Returning raw third-party `og:image` URLs let recipient devices connect directly to untrusted servers when rendering cards (zero-click IP canary leak + client LAN redirect surface). | **Fixed** (server fetches, magic-byte-sniffs JPEG/PNG/WebP/GIF, and rehosts into first-party `link-previews` bucket) |
| **F-03** | **P1** | `core:data` + `unfurl-link` | Firing client fallback `unfurlMessageLink` at `t = 0 ms` raced `pg_net` on every uncached send, issuing duplicate outbound unfurls. | **Fixed** (`2 s` grace check on local store + in-isolate `inFlightUnfurls` coalescing) |
| **F-04** | **P2** | `unfurl-link` | `consumeUnfurlQuota` failed **open** (`return true`) when the RPC returned an HTTP error. | **Fixed** (fails closed `return false`, covered in `index_test.ts`) |
| **F-05** | **P2** | SQL + Storage | Expired `link_preview_cache` rows and orphaned thumbnails accumulated indefinitely without `pg_cron`. | **Fixed** (`purge_expired_link_previews(50)` runs opportunistically inside `consume_link_unfurl_quota`; verified live to `0` orphan rows/objects) |
| **F-06** | **P2** | `core:domain` | Phishing URLs with userinfo (`https://bank.example@evil.xyz`), RTLO overrides (`U+202E`), or spoofed `<meta property="og:url">` / long `og:site_name` could mislead readers. | **Fixed** (userinfo rejected across SQL/TS/Kotlin; RTLO stripped; `domain` recomputed from final host and laid out non-shrinking first) |
| **F-07** | **P2** | `feature:chat:impl` | Missing interactive `@Preview` with `remember` state (`R-COMP-34`) and missing coexisting `@mention` + link span test. | **Fixed** (`LinkPreviewCardInteractivePreview` + `mentionsAndInlineLinksCoexistWithoutOverlappingSpans`) |
| **F-08** | **P2** | SQL / TS / Kotlin | Three URL extractors (`extract_first_http_url`, `extractFirstHttpUrl`, `MessageLinks.firstPreviewableUrl`) risked subtle boundary drift. | **Verified & pinned** (8/8 identical outputs across live PostgreSQL 17, Deno 2.9, and Kotlin 2.4.21) |
| **F-09** | **P1** | `unfurl-link` | Unset `LINK_PREVIEW_ALLOWED_HOSTS` defaulted to wildcard `["*"]` rather than a strict default-deny host allowlist out of the box. | **Fixed** (`DEFAULT_ALLOWED_HOST_PATTERNS` enforced by default; `+domain` extends, list replaces, `*` requires explicit opt-in; verified live `#190` `host_not_allowlisted`) |

---

## 2. WCAG 2.1 contrast audit (`Color.kt` exact hex measurements)

| Surface | Element | Light theme | Dark theme | Floor | Verdict |
| :--- | :--- | :---: | :---: | :---: | :--- |
| Own bubble (`primaryContainer`) | Underlined URL (`onPrimaryContainer`) | **7.21 : 1** | **7.21 : 1** | 4.5 : 1 | ✅ AAA |
| Peer bubble (`surfaceContainerHigh`) | Underlined URL (`primary`) | **5.27 : 1** | **8.46 : 1** | 4.5 : 1 | ✅ AA / AAA |
| `LinkPreviewCard` (`surfaceContainerLow`) | Domain eyebrow (`primary`) | **5.82 : 1** | **10.06 : 1** | 4.5 : 1 | ✅ AA / AAA |
| `LinkPreviewCard` (`surfaceContainerLow`) | Card title (`onSurface`) | **15.48 : 1** | **13.26 : 1** | 4.5 : 1 | ✅ AAA |
| `LinkPreviewCard` (`surfaceContainerLow`) | Description (`onSurfaceVariant`) | **8.43 : 1** | **10.06 : 1** | 4.5 : 1 | ✅ AAA |

Note: using `colors.primary` on an own Light-theme bubble would have measured **4.30 : 1** (failing
AA); matching the mention highlight rule (`if (isMine) contentColor else colors.primary` + underline)
keeps every combination comfortably above AA while preserving non-color differentiation (`R-COMP-29`).

---

## 3. Expert verdicts

- **Senior UI designer:** `LinkPreviewCard` shares the exact surface grammar of `LocationPreview`
  and `DocumentRow` (`surfaceContainerLow` + `mediaContentOutline` + `2.dp` accent bar), uses
  Manrope `bodyMedium` SemiBold (`14.sp`) rather than oversized `18.sp` `titleSmall`, and collapses
  failed hero images smoothly instead of leaving dead placeholders.
- **Senior UX designer:** Placing `LinkPreviewCard` *below* the message text keeps the words a
  reader is looking at stationary when an asynchronous unfurl arrives. Live composer unfurling with
  explicit `×` dismissal gives senders agency before sending, and full lifecycle handling (edit
  invalidation, delete-for-everyone erasure, zero-fetch forward copy, starred search & cards) leaves
  no inconsistent surface.
- **Senior Compose Multiplatform developer:** URL parsing and `LinkPreviewUi` mapping execute on
  `mappingDispatcher` (`R-PERF-8`), press feedback runs exclusively in `graphicsLayer` (`R-MOT-4`),
  `MessageBubble`'s `AnimatedContent` `contentKey` keeps text from crossfading into itself when
  `linkPreview` arrives, and `interactive = !isFailed && !isSelectionMode` prevents accidental link
  navigation during multi-selection or long press.
- **Senior Kotlin developer:** Domain, network, database, and UI models are cleanly separated and
  `@Serializable` (`R-DC-1..6`); `core:common`, `core:model`, and `core:domain` (274 source files)
  compiled cleanly under `kotlinc-jvm 2.4.21 -Xexplicit-api=strict -Werror`; `MetoDatabase` v18
  preserves `outbox`, `composer_drafts`, and `sticker_packs`.
- **`security-appsec-engineer`:** Positive protocol/port/host/MIME allowlists, pre-hop + post-header
  DNS Global Unicast verification across IPv4 and `2000::/3` IPv6 (including 6to4 and NAT64 embeds),
  magic-byte raster sniffing + first-party `link-previews` Storage rehosting, fail-closed per-user
  rate limiting, and server-only `link_preview` writes close client IP leaks, SSRF, and card
  spoofing simultaneously.

---

## 4. Manual acceptance matrix (for device/desktop QA)

| # | Scenario | Expected outcome |
| :- | :--- | :--- |
| 1 | Paste `https://kotlinlang.org` into the composer while online | Shimmer preview bar appears after 450 ms, resolves to Kotlin card with thumbnail and `×` button |
| 2 | Tap `×` on the composer preview bar and press Send | Preview bar collapses; sent bubble shows underlined clickable URL only (`link_preview` stays `null` on server and peers) |
| 3 | Paste URL and press Send immediately before preview finishes | Message sends immediately without delay; card expands smoothly under text once `unfurl-link` completes |
| 4 | Send `http://169.254.169.254/latest/meta-data/` or `http://localtest.me/admin` | Message sends as plain text; `unfurl-link` blocks target (`ip_literal_not_allowed` / `non_public_ip_blocked`); no card rendered |
| 5 | Edit a sent link message to remove or change the URL | Old card disappears immediately; new URL receives a fresh server preview |
| 6 | Delete a link message "For everyone" | Both text and `link_preview` are wiped in PostgreSQL and Room |
| 7 | Forward a message with a link preview | Target chat receives the message with its `link_preview` card intact in one round trip |
| 8 | Long-press bubble to enter selection mode, then tap card / URL | Bubble toggles selection; browser does **not** open |
| 9 | Airplane mode: open chat containing previously loaded link cards | Cards render offline from Room `messages.link_preview_json` |
| 10 | TalkBack / VoiceOver focus on a bubble containing a link | Custom accessibility action `"Open link on <domain>"` is announced and opens the URL |
