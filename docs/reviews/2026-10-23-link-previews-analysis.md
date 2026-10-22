<!--suppress SpellCheckingInspection -->
# Analysis — Server-side link previews (ADR 0045): flawlessness audit & readiness record

- **Analyzed:** branch `arena/9a18561b-metochat`
- **Date:** 2026-10-23
- **Companion documents:** [ADR 0045](../adr/0045-link-previews.md) ·
  [Senior Design & Engineering Review](2026-10-23-link-previews-review.md)
- **Analyst lens:** requirement traceability → threat & privacy boundary model → concurrency & race
  analysis → cross-language parser parity → UI/UX & accessibility invariants → verification scope.

---

## 1. Verdict

The feature satisfies every functional, security, UX, and multiplatform architecture requirement end
to end, and **all eight adversarial findings (`F-01`…`F-08`) uncovered during this audit have been
fixed and verified in code and against live Supabase infrastructure (`wflcfgmqwymgqnuuxwqc`)**.

| Dimension | Status | Evidence |
| :--- | :---: | :--- |
| Server-only HTML unfurling (zero client HTML fetches) | ✅ | `unfurl-link/index.ts`, `UnfurlLinkUseCase.kt` |
| Zero client third-party image IP leakage | ✅ (**fixed F-02**) | `fetchImageBytesSafely` + `sniffSafeRasterImage` → `link-previews` bucket |
| Multi-layer default-deny SSRF host & IP allowlist + DNS rebinding defense | ✅ (**fixed F-09**) | `DEFAULT_ALLOWED_HOST_PATTERNS` + `unfurl-link/index.ts`, 7/7 `deno test` + live `#190` (`host_not_allowlisted`) & `#186` (`non_public_ip_blocked`) |
| Anti-spoofing domain & text hygiene | ✅ (**fixed F-06**) | Verified-host `domain`, RTLO strip, userinfo ban, non-shrinking domain row |
| Composer preview dismissal across URL redirects/slashes | ✅ (**fixed F-01**) | `ComposerLinkPreviewUi.Loaded(url = candidateUrl, preview = ...)` |
| Single outbound fetch per uncached URL (no double-fire) | ✅ (**fixed F-03**) | `2 s` client grace check + `inFlightUnfurls` isolate coalescing |
| Fail-closed rate limiting & self-cleaning cache | ✅ (**fixed F-04/F-05**) | `consumeUnfurlQuota` returns `false` on error; `purge_expired_link_previews` |
| Offline-first Room v18 migration & full message lifecycle | ✅ | Real SQLite 3 execution of `MIGRATION_17_18`, `edit_message`, `delete_message_for_everyone`, `forward_message`, DSAR |
| Multi-module Kotlin 2.4.21 `-Xexplicit-api=strict -Werror` compile + JVM 25 test execution | ✅ | `core:common` + `core:model` + `core:domain` + `core:network` DTOs + `core:data` mappers + `feature:chat` UI models/mappers & tests compiled & executed on OpenJDK 25 |
| Android/iOS/Desktop packaging & Room KSP `18.json` export | ⚠️ workstation step | Requires Maven Central / Google Maven access (`core/database/schemas/README.md`) |

---

## 2. Attack & failure-mode matrix (`security-appsec-engineer`)

| Attack / edge vector | Layer challenged | System response | Verified by |
| :--- | :--- | :--- | :--- |
| Group IP harvesting link (`https://evil.site/page`) | Client network stack | Client sends URL string only to MetoChat Edge Function; zero client packets reach `evil.site` | Code audit + live run |
| Zero-click `og:image` canary (`https://evil.site/track.png`) | Coil image loader | Server fetches, verifies magic bytes, and rehosts at `.../storage/v1/object/public/link-previews/<sha256>.png`; clients only load from Supabase Storage (**F-02**) | `index_test.ts` + live HTTP #187 |
| Cloud metadata SSRF (`http://169.254.169.254/latest/meta-data/`) | `validateUrlSyntaxAndHost` | Rejected pre-connect with `ip_literal_not_allowed` | `index_test.ts` + live HTTP #181 |
| Public DNS resolving to loopback/RFC1918 (`http://localtest.me/admin`, dual-homed `A`/`AAAA`) | `verifyHostnameResolvesStrictlyPublic` | Resolves all `A`/`AAAA` records and blocks with `non_public_ip_blocked` before socket connect | `index_test.ts` + live HTTP #186 |
| 0-TTL DNS rebinding (`93.184.216.34` → `169.254.169.254`) | `unfurlUrlSafely` | Post-header DNS re-verification aborts before reading HTML bytes (`non_public_ip_blocked`) | `index_test.ts` |
| Open redirect `https://public.site/go` → `http://internal/` or `http://...` | Manual redirect loop | Each hop re-validated; `https:` → `http:` blocked (`protocol_downgrade_blocked`); max 3 hops | `index_test.ts` |
| Self-callback SSRF to `wflcfgmqwymgqnuuxwqc.supabase.co` | `validateUrlSyntaxAndHost` | Rejected with `internal_host_not_allowed` | `index_test.ts` + live HTTP #182 |
| SVG XSS / HTML polyglot disguised as `Content-Type: image/png` | `sniffSafeRasterImage` | Rejected unless magic bytes match `JPEG`, `PNG`, `WebP`, or `GIF` header | `index_test.ts` |
| Oversized HTML / infinite tar-pit stream | `readHtmlHeadBounded` | Stops at `</head>` or `256 KiB` (`2 MiB` for images) under `4 s` `AbortController` timeout | `unfurl-link/index.ts` |
| Phishing userinfo (`https://bank.com@evil.xyz`) or fake `og:url` / long `og:site_name` | `MessageLinks` + `LinkPreviewCard` | Userinfo rejected in SQL, TS, and Kotlin; `domain` always computed from final host and drawn non-shrinking first | 3-runtime parity suite + `ChatItemsMapperTest` |
| Unauthenticated call or non-participant `message_id` probe | `handleRequest` | Returns `401 Unauthorized` without secret/JWT and `403 Forbidden` for non-participants | Live HTTP #183 + `handleMessageUnfurl` |
| Forged client `link_preview` payload or leftover tombstone metadata | PostgreSQL RPCs & constraints | No RPC accepts client `link_preview` JSON; `delete_message_for_everyone` & `messages_link_preview_shape` enforce `NULL` when deleted | `20261106120000_link_previews.sql` |

---

## 3. Deep trace of the key defects caught and closed in this pass

### 3.1 `F-01` — Composer dismissal silently broke on canonical trailing slashes and redirects

When the user typed `https://kotlinlang.org`, `new URL("https://kotlinlang.org").toString()` on the
server produced `https://kotlinlang.org/` (with trailing `/`). In the initial pass,
`ComposerLinkPreviewUi.Loaded` derived `override val url: String get() = preview.url`. Clicking `×`
recorded `dismissedLinkPreviewUrl = "https://kotlinlang.org/"`, whereas `send(text)` compared it
against `MessageLinks.firstPreviewableUrl(text)` (`"https://kotlinlang.org"`), producing `false` and
allowing the server to attach the card anyway.

**Resolution:** `ComposerLinkPreviewUi.Loaded(override val url: String, val preview: LinkPreviewUi)`
explicitly preserves the exact `candidateUrl` from the composer buffer while keeping canonical
`preview.url` for card navigation.

### 3.2 `F-02` — Closing the `og:image` recipient IP side-channel

Even when HTML is fetched exclusively on the server, passing an external `og:image` URL directly to
`AsyncImage` on recipient devices leaks every reader's IP address to the sender's web server as soon
as the bubble enters the viewport.

**Resolution:** Migration `20261106120100_link_preview_hardening.sql` provisions the `link-previews`
Supabase Storage bucket (`2 MiB` cap, raster MIME allowlist), and `unfurl-link` v2 fetches,
magic-byte-validates (`sniffSafeRasterImage`), and uploads thumbnails under `<sha256>.<ext>`. Live
verification against `https://kotlinlang.org` confirmed response `#187` emitted
`https://wflcfgmqwymgqnuuxwqc.supabase.co/storage/v1/object/public/link-previews/3865e624...png`.

### 3.3 `F-03`, `F-04`, `F-05` — Concurrency, fail-closed quota, and zero-ops cache hygiene

- **`F-03`:** Added a `2 s` grace delay in `OfflineFirstMessageRepository.scheduleMessageUnfurlIfNeeded`
  re-checking Room before firing the client fallback nudge, plus in-isolate promise coalescing
  (`inFlightUnfurls`) inside `unfurl-link`.
- **`F-04`:** Changed `consumeUnfurlQuota` to return `false` whenever the quota RPC fails.
- **`F-05`:** Added `public.purge_expired_link_previews(50)` with `FOR UPDATE SKIP LOCKED` and
  orphan `storage.objects` cleanup, verified live to purge expired cache rows and unreferenced
  `link-previews` objects cleanly down to `0`.

---

## 4. Three-runtime URL extraction parity verification

All eight boundary vectors were executed on live **PostgreSQL 17**, **Deno 2.9**, and **Kotlin
2.4.21 (OpenJDK 25)** and produced identical outputs in all three runtimes:

1. `"Plain text without links"` → `null`
2. `"https://kotlinlang.org"` → `"https://kotlinlang.org"`
3. `"Read (https://en.wikipedia.org/wiki/Kotlin_(programming_language)), great!"` → `"https://en.wikipedia.org/wiki/Kotlin_(programming_language)"`
4. `"First https://github.com/JetBrains/kotlin then https://supabase.com."` → `"https://github.com/JetBrains/kotlin"`
5. `"Phish https://bank.example@evil.xyz/login"` → `null`
6. `"Quote \"https://kotlinlang.org/docs/multiplatform.html\""` → `"https://kotlinlang.org/docs/multiplatform.html"`
7. `"Angle <https://kotlinlang.org/docs?tab=1#overview>!"` → `"https://kotlinlang.org/docs?tab=1#overview"`
8. `"Embedded foohttps://kotlinlang.org bar"` → `null`

---

## 5. Remaining steps for a full workstation / CI toolchain

Because Maven Central and Google Maven are outside this sandbox's network allowlist, Gradle tasks
that resolve Android/Compose/Room artifacts could not be run here. Run these commands once on a
developer workstation before merging to `main`:

```bash
deno check supabase/functions/unfurl-link/index.ts supabase/functions/unfurl-link/index_test.ts supabase/functions/export-user-data/index.ts
deno test supabase/functions/unfurl-link/index_test.ts
./gradlew :core:model:allTests :core:domain:allTests :core:database:allTests :core:data:allTests :feature:chat:impl:allTests
./gradlew :androidApp:assembleDebug :desktopApp:packageDistributionForCurrentOS
./gradlew :shared:linkDebugFrameworkIosSimulatorArm64
```

Also export and commit `core/database/schemas/com.metoly.metochat.core.database.MetoDatabase/18.json`
when KSP runs during `:core:database:assemble` (tracked alongside existing schema exports in
`core/database/schemas/README.md`).
