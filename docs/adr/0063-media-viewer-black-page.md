<!--suppress SpellCheckingInspection -->
# ADR 0063: A photo that is opening is never a black page

- **Status:** Accepted; device validation pending
- **Date:** 2026-11-06
- **Scope:** Presentation — the viewer's photo page: what Telephoto is told the media occupies, and
  what the page shows while the media is arriving. No data, network or navigation change.

## Context

The report is about opening media from the conversation: *"opening some images gives a black
screen."*

The viewer's page is the black canvas the chrome floats over, so "nothing is drawn" and "the page
is black" are the same picture. Two things in the page could leave it that way, and both were the
page's own doing.

**Telephoto hides the content behind a zero scale.** `Modifier.zoomable` transforms its content
with `ZoomableState.contentTransformation`, and `RealZoomableContentTransformation.Unspecified`
carries `scale = ScaleFactor.Zero` — its own comment says *"Effectively hide the content until an
initial zoom value is calculated."* That transformation is what a gesture state calculator returns
whenever the content location is `ZoomableContentLocation.Unspecified`, or when the rectangle it
computes for the page is empty. `rememberMediaZoom` handed Telephoto
`scaledInsideAndCenterAligned(contentSize)`, and that factory answers **`Unspecified` for a `null`
size** — which is exactly the media whose dimensions the app does not know: an attachment written
by a client that did not read them, a photo whose header could not be parsed, older rows. The
photo then stayed hidden for as long as it took to decode — a second on a cached file, seconds
over the network, and for good if the load failed — and the page was black the whole time. A size
that arrives as zero or negative (`fittedPhotoSize` guards against it, `scaledInsideAndCenterAligned`
does not) produced an empty rectangle and the same result even when the image itself loaded fine.

**And the viewer was not even asking for the copy the bubble was showing.** A file of a message
that is downloaded to this device is drawn from that copy: an `AlbumTile` asks `MediaDownloads`,
and a `Downloaded` file becomes `MediaSource.Local(localPath)`. The viewer mapped every page to
`file.image.source` instead — the message's own, **remote**, source — so opening a photo the app had
already downloaded went back to Storage for bytes it was holding. With no connection, an expired
URL, or a sealed object it could not open a second time, that request fails and the page is black
for a file the bubble is showing — which is exactly how the report reads: *"the bubble shows it,
full screen is black"*. Nothing is wrong with the file.

**And the page had nothing to say.** A video page already tells the user when its player is
fetching (a spinner after 400ms) or has failed (`This video can't be played.`); a sound page says
the same of its file. The photo page drew the photo and nothing else, so a photo being downloaded
and a photo that could never be shown looked identical: black.

## Decisions

### 1. Telephoto is always given the rectangle the page draws

`mediaContentLocation(contentSize, sideways)` is the viewer's own `ZoomableContentLocation`. For a
known size it is the fit box of the media at its rotation — the same rectangle
`scaledInsideAndCenterAligned` produced, computed through `fittedPhotoSize`; for an unknown or
unusable size it is the square `ZoomablePhoto` draws until the real size arrives. It is never
`Unspecified` and never empty for a usable page, so the content is never scaled away.

The zoom bounds, therefore, are the rectangle the page paints: one function (`fittedPhotoSize`)
produces the drawn box, the shared element's resting bounds and Telephoto's content location, and
they cannot drift apart (R-VIEW-10). Photos and videos share it through `rememberMediaZoom`; a
video whose frame size is not known yet likewise falls back to the square rather than a hidden
surface.

### 2. Silence is replaced by a spinner, and failure by a sentence

The photo page shows a spinner once a load has lasted 400ms — the same delay the video page uses,
so a photo that comes back from the cache never flashes one — and, when Coil reports an error, the
sentence `This photo can't be shown.` over a translucent pill, the shape the video page's error
already uses. A photo that arrives the instant it is asked for shows neither.

### 3. The failure is not the viewer's to fix

A photo that cannot be decoded (a deleted local original, an unsupported codec, a sealed object
whose key the message never carried) is not made visible by retrying in the page. The page says
what happened and leaves the chrome — Save, Share, Delete, Reply — where it was, so the user can
still act on the message.

### 4. The viewer opens the copy on the device

`MediaPager` resolves every page it draws through the app-scoped `MediaDownloads`, the same state
the bubbles use: `displayed(source)` is the local copy when the device holds one and the message's
source otherwise, for photos and for video posters alike. Opening media the app already has is
then a file read, not a download — and the page a user opens from a bubble is the page the bubble
was painting.

The choice is made where the media is drawn, not in the view model's mapping, so nothing about the
message changes and a download that lands while the viewer is open is picked up by recomposition.
The viewer still does not *start* downloads of its own: a file that is not on the device is fetched
by Coil, which keeps its own cache, exactly as before.

### 5. Storage is not asked for a file the device already has

The copy a user downloaded on purpose lives in the app's media directory, which the OS does not
clear; the copies the image loader reads live under the cache directory, which the OS may clear at
any moment. So the same photo can be *there* — the bubble paints it from the device — while the
loader's own copy is gone, and the loader then asks Storage for it again. When the object is no
longer in the bucket, that request cannot succeed: `SupabaseMediaRemoteDataSource.download` refuses
it up front with `StorageRejectedException(Reason.NotFound)`, and the page falls back to a
"can't be shown" pill even though the photo is on the device.

Three things follow, and all three are in the code:

1. `SupabaseMediaRepository.downloadToCache` asks `MediaFileRepository.localFileFor(path)` before it
   downloads anything, and hands back the copy the device keeps. Every consumer of a plain copy —
   the image loader, sticker rendering, playback — reads it, and a file this device holds is never
   requested again.
2. `MediaPager` never asks for a downloaded file in the first place (§4): the page is handed the
   local path, so no loader, no key and no bucket are involved.
3. When a sealed object cannot be turned into a plain copy, `StoredMediaInterceptor` **throws**
   `SealedMediaUnavailableException` instead of falling back to the object's plain URL. The plain URL
   leads to ciphertext the loader could never draw, so the fallback only produced a second, doomed
   request — and the loader's error handler, not a black page, now reports it.

'Not found' is therefore a real, named outcome: the object is not in the bucket (a deleted file, an
upload that rolled back, or one the reader is no longer allowed to see), and only a copy on a device
that already holds it can show it.

## Alternatives considered

- **Keeping `scaledInsideAndCenterAligned` and adding only the spinner.** The most likely report
  would become a spinner on a black page that never resolves into the photo, because the content
  is still scaled to zero until the size is known. The hidden content is the defect; the missing
  status is what made it look like a crash.
- **Falling back to `SameAsLayoutBounds` while the size is unknown.** It is visible, but it claims
  the media fills the whole page: the pan bounds would let a letterboxed photo be dragged past its
  own edges, and the shared element would start the flight from a rectangle the bubble never had.
- **Reading the dimensions by decoding before the page opens.** That is a second decode of every
  photo the viewer shows, on the thread that is about to draw it, to learn something the page can
  simply wait for.
- **Downloading in the viewer before showing the page.** The bubble already answers that need
  (`MediaDownloadControl`), and a full-screen page that first has to fetch a file is a worse
  experience than one that shows the file the device is holding.
- **Filling the page with a blurred thumbnail underneath.** The bubble's tile is a `Crop` of the
  same photo and the app has no stored blur hash: the placeholder would be a lie about the
  picture's shape, and the square is the box the page draws anyway.

## Verification and release limits

- `MediaContentLocationTest` covers the rectangle: a known size (upright and turned a quarter), an
  unknown size, zero/negative/NaN sizes, a portrait photo in a wide page, and the invariant that
  the bounds equal the drawn box and are never empty — the regression this ADR exists for.
  `ZoomablePhotoSizeTest` still covers `fittedPhotoSize`, which both now share.
- `MediaDownloadsTest` covers `displayed`: a downloaded file, one that is not on the device, a
  local file, a download in flight and a refused one.
- `SupabaseMediaRepositoryTest` covers the copy that wins: a sealed photo the device kept is handed
  over without a request to Storage (with the bucket emptied first), one the bucket lost fails with
  `MediaError.NotFound` and leaves no partial copy, and one the device does not hold is downloaded
  and opened into the cache once.
- On a device: open a photo the app has downloaded (the bubble shows it), turn the network off and
  open it full screen — it opens; then delete the copy from the device's store and open it again
  with the network off — the page says it can't be shown instead of staying black.
- On a device: open a photo whose message carries no dimensions (an older message, or a photo
  received from a client that did not send them) and confirm it appears — as the square while it
  decodes, then in its own shape — instead of a black page; open an uncached photo over a slow
  connection and confirm the spinner appears and the photo replaces it; delete a sent photo's local
  original and confirm the page says it can't be shown rather than staying black; do the same for a
  video with an unknown frame size.
- Not verified in this environment: no JDK, no Android SDK and no Xcode here, so the change was
  reviewed rather than compiled, and it needs the device pass above before release.
