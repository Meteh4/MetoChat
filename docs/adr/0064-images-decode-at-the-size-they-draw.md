<!--suppress SpellCheckingInspection -->
# ADR 0064: A photo that comes back is a cache hit, not a load

- **Status:** Accepted; device validation pending
- **Date:** 2026-11-06
- **Scope:** Presentation and the image pipeline — what size a thumbnail asks the loader for, when a
  tile fades its photo in, and what a bubble does before the device's store has answered. No data,
  network, schema or navigation change.

## Context

The report is about scrolling a conversation: *"since we don't cache the images, they are drawn
again every time they appear — scrolling in a chat, every time I scroll something out and back I see
at least one loading state."*

Nothing was *not* cached: one Coil `ImageLoader` serves the app (R-IMG-2) with a memory cache of
~25% of the app's memory and a 100 MB disk cache, and the bubbles draw the durable copy under the
app's media directory whenever `MediaDownloads` knows about it. What was wrong is what each request
asked for, and what the tile did with the answer. Four things, each enough on its own to make a
scrolled-past photo look like it is loading again:

**1. Every thumbnail was decoded at the file's own size, not at its own.** R-IMG-4 said a list image
`MUST have a fixed size (Modifier.size(...)) so Coil resolves the target size accordingly` — and
that is not how Coil works. A `Modifier` is a layout instruction; the decoder only knows the size the
**request** carries (`ImageRequest.Builder.size(...)` or a `SizeResolver`). No thumbnail in the app
carried one, so a message photo — up to `MessageLimits.MAX_IMAGE_DIMENSION` (2048) px on its long
edge — was decoded at 2048 px for a tile of 128–260 dp. One such bitmap is ~16.8 MB; the tile draws
~0.7 MB at 3× density. The memory cache therefore held a handful of photos instead of dozens, and a
scroll of a photo-dense chat evicted its own pictures: coming back to a tile meant decoding (and, for
a file that is not on the device, fetching) it from the beginning. `MetoAvatar` even carried the
comment *"Fixed size (R-IMG-4)"* next to the violation.

**2. Sealed message media has no effective disk cache.** Every chat file is sealed (ADR 0048 §2.6),
so `StoredMediaInterceptor` hands the loader a *local, decrypted file* instead of a URL. Coil's disk
cache serves network fetchers only; a file is read, not cached. So for message media the persistent
layers are (a) the copy under the cache directory the decryption writes, which the OS may clear, and
(b) the copy the user downloaded, under the media directory. A memory-cache miss is therefore a
re-decode at best, and a re-download when (a) is gone.

**3. The tile replayed its reveal on every entry.** `ResolvingPhoto` started from
`AsyncImagePainter.State.Empty`, animated alpha from 0, and only reached 1 once the painter reported
`Success`. A tile that came back into view — even one whose bitmap was in memory — was blank for the
first frames and then faded in over `defaultEffectsSpec()` (hundreds of ms). That *is* the "loading
state" the user sees, and it replayed forever because nothing remembered that the photo had already
been shown.

**4. A bubble offered a download for a file the device already held.** `MediaDownloads` is filled
from the device's store (`publish`) by the chat's view model, a few frames after the screen composes.
Until then every file answered `NotDownloaded`, so `AlbumTile` hid the photo behind a download
control — and started an automatic fetch — for photos that were on the device all along.

## Decisions

### 1. A thumbnail asks for the size it draws

`rememberThumbnail(model, widthPx, heightPx)` (chat) and `rememberAvatarRequest(model, size)` build
the request with `.size(pixels)` — and `Scale.FILL`, because these tiles crop (`ContentScale.Crop`):
the decoded bitmap must cover the box, or a wide tile would upscale a narrow bitmap and look soft.
`Modifier` alone never sizes a decode; the rule that said otherwise is corrected (R-IMG-4).

Applied to the album tiles, the video poster, the gallery grid, a quote's thumbnail, the chat search
results, the starred messages and `MetoAvatar`. The photo page of the viewer keeps its own, larger
size (`MAX_IMAGE_DIMENSION`), because a zoomed photo is inspected, not glanced at.

### 2. A photo that arrives at once does not fade in

`ResolvingPhoto` animates alpha only when the photo took longer than 120 ms to arrive: a photo that
is in memory, or decodes within a couple of frames, is drawn at once. The fade is for what a fade can
hide — a slow first decode — and never for a return. Reduce motion still shortens it (R-MOT-8).

### 3. A bubble draws what it has before the store answers

`MediaDownloads.hasAnswered` is `false` until the store has been read once. Until then a tile treats
"not downloaded" as "nobody said": it draws the photo it was given and offers no download control, so
a file this device holds is never dressed up as a download. Once the store answers, a tile that
really is not on the device shows the control (and its automatic fetch) as before.

## Alternatives considered

- **Storing a small preview with every photo.** The real answer for the *first* sight of a photo (a
  tile that has never been drawn has no pixels anywhere), but it is a message-model and upload
  change — a second object per attachment, a size and format decision, a migration — and it does not
  help the returns the user is complaining about. Recorded as the next product decision, not this
  change.
- **Filling the cache more aggressively** (a larger memory cache, a bigger disk cache). It buys a few
  more photos at 16.8 MB each and still loses them; the decode size is the problem, not the budget.
- **Keeping the fade and making it faster.** A short fade still starts from transparent, so the tile
  still blinks to the container colour on every return.
- **Remembering "this photo was shown" across the list.** A process-wide set of revealed keys would
  work, but it is state derived from the cache itself; asking for the right size makes the fast path
  the common one instead of guessing at it.
- **Drawing the remote photo under the download ring.** It removes the blank for a photo that is not
  on the device, at the price of fetching the same object twice (the loader's copy and the durable
  copy). The right fix for that is one fetch feeding both, which is its own change.

## Verification and release limits

- `MediaDownloadsTest`: `theStoreHasNotAnsweredUntilItIsRead` (false before `publish`, true after) and
  `aFailedDownloadIsNotTheStoreAnswering` (a refusal is not the store's answer).
- The decode size is a request property, not a layout one, so it cannot be unit-tested here; the
  check is on a device, with the numbers above:
  - scroll a photo-dense chat up and down ten times: no tile may blink to its container colour, and
    `adb logcat` must not repeat a fetch for the same path (`MediaRepository`, `MediaViewer` tags);
  - open a photo, go back, scroll it out and in: it must appear without a fade;
  - watch memory in Android Studio's profiler while scrolling: the bitmaps of album tiles are now
    ~0.5–1 MB, not ~16 MB, so the memory cache holds the chat instead of a handful of photos;
  - cold start a chat whose photos are downloaded: no download ring may appear over a photo the
    device holds (the pre-answer window of decision 3).
- **Not verified here:** no JDK, no Android SDK, no Xcode in this environment — nothing was compiled
  and nothing ran on a device.
