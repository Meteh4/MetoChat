<!--suppress SpellCheckingInspection -->
# Analysis — Avoiding re-entrant "loading" animations for already-cached chat media

> **Historical review (ADR 0087, 2026-12-27).** End-to-end encryption was removed (plaintext messaging); statements below about encrypted/sealed chats describe the removed design and the dated review's context, not current behaviour.


- **Analyzed:** branch `arena/9ab7f72c-metochat`, HEAD `e03f387` (base) after reverting the
  earlier same-session fix attempt (commit `4f047a7`, reverted in `5ccdf88`).
- **Date:** 2026-11-06
- **Trigger:** "I sometimes see images, video thumbnails and stickers that have already arrived
  re-enter the loading animation" — a caching/perceived-reload complaint, not a crash or data-loss
  bug.
- **Scope of this document:** research only. No production code is changed here; the earlier
  implementation attempt was reverted at the user's request so the problem could be evaluated the
  way a professional team would — research first, implementation decision second.
- **Honest limit:** this sandbox has no JDK, emulator or device. Every industry claim below is
  sourced from vendor docs, library source/issue trackers, or public engineering write-ups (marked
  with links); nothing was verified by running MetoChat itself.

---

## 1. Is this a known, named problem?

Yes — it is a long-standing, well-documented category of bug in essentially every mature image
pipeline, not something specific to this codebase or to Coil.

- **Glide** (Google/Bumptech) documents the exact mechanism and its own fix as *the* default
  behaviour: *"Glide's built-in transitions do not run if data is loaded from Glide's in-memory
  cache... To maximize performance, consider avoiding animations when using Glide to load images
  into ListViews, GridViews, or RecyclerViews, especially when you expect images to be cached or
  fast to load most of the time."* [2](https://bumptech.github.io/glide/doc/transitions.html)
- **Coil** shipped a fix for the same failure mode in the other direction: a crossfade-between-two-
  images feature was *skipping* the crossfade whenever the next image was already in the memory
  cache (correct), but a companion bug meant the opt-in version didn't crossfade when it should
  have. The accepted fix explicitly preserves the rule this report is about: *"Cache hits without
  the opt-in still swap instantly, so list scrolling does not re-animate."*
  [1](https://github.com/coil-kt/coil/pull/3474)
- **RecyclerView/Glide Stack Overflow reports** of "image reloads every time I scroll" are a
  perennial, high-traffic question category — the standard answers are "key the request by a
  stable identity" and "don't treat a recycle as a fresh arrival."
  [4](https://stackoverflow.com/questions/49714712/how-to-stop-glide-loading-image-over-and-over-again-when-scrolling-in-recyclervi)
  [5](https://stackoverflow.com/questions/56524692/glide-holds-old-image-cache-reference-when-recycler-view-scrolls)

**Conclusion:** the behaviour the user observed is the industry's most common image-loading
regression, and every major library treats "don't replay the arrival effect for something already
in cache" as correct, expected, documented behaviour — not an edge case.

---

## 2. What MetoChat already does right

Before concluding anything was "missing", it's worth stating what the audit confirmed is already
solid, so the eventual fix doesn't duplicate or regress it:

| Area | Current state | Matches industry practice? |
| --- | --- | --- |
| Image loader | Single Coil 3 `ImageLoader`, ~25% memory cache, ~100 MB disk cache (R-IMG-2) | Yes — same shape as Fresco's bitmap+encoded+disk tiers [3](https://frescolib.org/) |
| Remote media URLs | `StoredMediaInterceptor` keeps the Storage URL **stable** across auth-token refreshes specifically so the cache survives them | Yes — this is the hard part most teams get wrong first |
| Animated stickers | `AnimatedStickerImage` already has its own bounded LRU cache (`BoundedLruCache`) of **decoded frames**, keyed by `MediaSource`, reused when a row recycles | Matches the sticker-system design pattern of an LRU "recent/decoded" cache [1](https://medium.com/@chaudhariujwal/how-i-would-design-whatsapp-like-stickers-data-structures-search-caching-and-ranking-7915949928c7) |
| Video thumbnails | The poster frame travels **inside the message** (`video.thumbnail`, a `MediaSource`), not fetched separately | Matches WhatsApp's documented approach of embedding a thumbnail in the message payload so it's available with zero extra round-trip [2](https://medium.com/@yadavsatale/whatsapp-system-design-a-complete-architecture-deep-dive-8949f8d4eb2b) |
| Downloading a peer's photo/video | Only triggered once the tile is actually visible and scrolling has settled, then persisted to disk and read from the local copy afterwards | Matches the "lazy, on-visible, serialized, cached-after" media-fetch pattern used in other chat clients [3](https://github.com/Bu3nd14/signal-tui-client/issues/310) |
| Video/sticker tiles | Plain `AsyncImage`, no custom decode-state animation | No re-entrant-animation bug exists here today (see §4) |

So the three categories the user named — images, video thumbnails, stickers — are **not** equally
affected. Stickers and video thumbnails already follow the pattern industry guidance recommends.

---

## 3. Where the actual gap is

The one component that does *not* follow the "don't replay on cache hit" rule is the chat's photo
album tile (`ImageAlbum.kt` → `ResolvingPhoto`): it drives a hand-rolled fade-in directly from
`rememberAsyncImagePainter(...).state`, with no check for whether the bitmap is already sitting in
Coil's cache. Every fresh composition — a `LazyColumn` row recycled by scroll-virtualization, or
the conversation screen being reopened — starts that `state` at "not decoded" again and replays the
same fade, even when the underlying fetch resolves in a single frame because it's a cache hit.

This is a direct instance of the project's own documented rule:

> **R-MOT-3** — *"Lazy rows never replay animations when they scroll into view or are reused... Entrance state for a lazy item's children is hoisted out of the lazy list."* (`PROJECT_RULES.md`)

i.e. the app already has the right rule written down; this one spot doesn't yet follow it.

---

## 4. How professional image pipelines solve exactly this

Two complementary techniques show up everywhere credible:

### 4.1 Ask the cache, don't guess from component lifecycle

- **Fresco** (Meta/Facebook's library, built specifically for a chat-style feed) exposes
  `ImagePipeline.isInBitmapMemoryCache(uri)` / `isInDiskCache(uri)` as first-class, synchronous
  checks precisely so a UI can decide *before* rendering whether an arrival effect is warranted.
  [1](https://medium.com/@androidcookies1/fresco-image-pipeline-44180b46a81d)
  [3](https://medium.com/myntra-engineering/my-experience-using-fresco-b45cc36ac878)
- **Coil 3** exposes the same capability: `imageLoader.memoryCache?.get(MemoryCache.Key(key))` for
  a synchronous memory-cache probe, and `diskCache?.openSnapshot(key)` for disk.
  [5](https://github.com/coil-kt/coil/discussions/1919)
  This is the officially documented building block for "treat a cached image differently from a
  freshly fetched one" — Coil's own recipe for shared-element / detail-screen transitions is to
  carry the previous request's `MemoryCache.Key` forward as `placeholderMemoryCacheKey` for
  exactly this reason.
  [1](https://coil-kt.github.io/coil/recipes/)
  [5](https://developer.android.com/develop/ui/compose/animation/shared-elements/common-use-cases)
- **Takeaway:** the *correct* source of truth for "has this already arrived" is the image loader's
  own cache, not a parallel bookkeeping structure the app maintains by hand. A hand-rolled "seen
  this session" set (what the earlier, now-reverted attempt in this branch did) can drift from
  reality — e.g. if the OS evicts the disk cache under storage pressure, or Coil's memory cache
  evicts an entry, the app would still believe it's "seen" and skip the fade for something that
  now genuinely has to re-fetch. Querying the real cache avoids that class of bug entirely.

### 4.2 Stable, content-addressed cache keys decoupled from auth/signing

WhatsApp's documented media pipeline sends a stable `mediaId`/CDN URL separately from the
per-request encryption key and caches by that stable identity, with a three-layer cache
(local SQLite → edge CDN → origin) exactly so re-opening a conversation never re-fetches bytes it
already has. [2](https://medium.com/@yadavsatale/whatsapp-system-design-a-complete-architecture-deep-dive-8949f8d4eb2b)
MetoChat's `StoredMediaInterceptor` already does the equivalent (a stable Storage URL that survives
token refresh); the gap is only that nothing downstream in `ResolvingPhoto` *asks* whether that
stable identity is already resolved before deciding to animate.

### 4.3 Progressive/blur placeholders (a different, complementary technique)

**Signal** uses BlurHash — a ~20–30 character string stored alongside the message — to paint an
instant, recognizable placeholder before a photo/video is even downloaded, removing most of the
visual "pop" a fade is trying to soften in the first place.
[1](https://github.com/woltapp/blurhash)
This is **not** a fix for the re-entrant-animation bug itself (BlurHash still needs to be shown only
once per genuine arrival, same rule applies), but it is the recognized complementary technique for
making genuine first-arrivals feel better. MetoChat's own prior motion-research review already
identified and deliberately deferred this ("there is no thumbnail to blur up from in the message
model, and inventing one would make the fade a promise the data cannot keep") — consistent with
what Signal had to add server+client support for before it could ship it. This is a larger, separate
proposal (message-model change), not part of this bug's fix.

### 4.4 Compose-specific guidance

Community and Google guidance for `LazyColumn` converges on the same point the project's own
R-MOT-3 already states: give rows a stable `key`, hoist any "did this already happen" state outside
the recomposed child, and don't let recycle-driven recomposition be mistaken for a genuine arrival.
[3](https://xdaforums.com/t/advanced-state-and-performance-handling-in-jetpack-compose-with-lazycolumn-paging-3.4760994/)
[4](https://pavanrangani.com/blog/jetpack-compose-performance-optimization-guide)

---

## 5. Recommendation (decision, not yet implemented)

Given the above, the professionally-aligned fix is narrower and more robust than the reverted
attempt:

1. Give the photo request in `ResolvingPhoto` an **explicit, stable `memoryCacheKey` /
   `diskCacheKey` derived from the domain `MediaSource`** (its `Remote.path` or `Local.uri`), so the
   cache key is independent of incidental churn in the resolved/authorized URL and can be computed
   up front, before the interceptor runs.
2. At first composition, **ask Coil's own memory cache** (`imageLoader.memoryCache?.get(...)`)
   whether that key already resolves to a bitmap, and skip the fade only in that case — rather than
   maintaining a separate, potentially-stale "seen" set. This keeps the decision tied to ground
   truth (what Coil can actually serve instantly) instead of an assumption based on session history.
3. Leave stickers and video thumbnails as they are — the audit in §2 found no equivalent bug there;
   adding the same machinery to them would be unneeded complexity.
4. BlurHash-style placeholders (§4.3) are a separate, larger proposal (needs a message-model field)
   and should be scoped on its own if the team wants to pursue it — it is not required to fix the
   reported complaint.

No code changes accompany this document; it is the research artifact the next implementation pass
should start from.

---

## 6. Implementation (follow-up, same branch)

Recommendation items 1–2 from §5 were implemented after this research:

- `MediaSource.stableCacheKey` (`core:model`) — a pure, I/O-free string derived from `Remote.path` /
  `Local.uri` only (not the encryption key or declared size), so it can be computed synchronously
  from the domain value the UI already holds, before any interceptor work runs.
- `ResolvingPhoto` now builds its `ImageRequest` with that key set explicitly as both
  `memoryCacheKey` and `diskCacheKey`, and asks `SingletonImageLoader.get(context).memoryCache` for
  it directly at first composition — Coil's own ground truth — instead of a hand-rolled "seen this
  session" set. A hit snaps the photo in with no fade; a miss keeps the existing arrival fade
  unchanged.
- Items 3 (stickers/video thumbnails unchanged) and 4 (BlurHash — out of scope) stand as written.

**Deliberately no CI/CD was added for this change** (explicit instruction for this task); the
author is compiling and running the test suite locally and will report results back.

