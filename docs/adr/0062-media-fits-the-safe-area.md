<!--suppress SpellCheckingInspection -->
# ADR 0062: A photo or a video opens whole — the viewer fits it inside the safe area

- **Status:** Accepted; device validation pending
- **Date:** 2026-11-06
- **Scope:** Presentation — the geometry of the full-screen viewer's pages. No data, network,
  navigation or zoom-model change; the pages keep `ContentScale.Fit` and their Telephoto bounds.

## Context

The report is about opening media from its bubble: *"the photos and videos I go to from a chat
bubble open a bit too zoomed in when they go full screen — we can't see the whole picture or
video."*

Read at rest, the viewer's pages cannot crop anything. A photo is drawn with `ContentScale.Fit`
inside `fittedPhotoSize(viewport, photoSize)` — a box no larger than the viewport, with the
photo's own aspect ratio — and a video is fitted the same way (`videoZoomContentSize`, and on iOS
the hand-drawn canvas computes `ContentScale.Fit` from the frame it is showing). The zoom starts
at fit, and the shared element's bounds are that same box, so the hero lands on the picture the
bubble carried. Letterboxing, in other words, was already correct: media that does not fill the
screen keeps black around it, and all of it is on screen.

The exception is exactly the media that fills the screen. The pages are `fillMaxSize` of the
**window**, and the viewer is deliberately full-bleed: the app draws edge to edge on Android
(`enableEdgeToEdge`) and iOS mounts the composition with `ignoresSafeArea`, so the pages' viewport
includes the strip the status bar (and the notch) sits in and the strip the navigation bar (and the
home indicator) sits in. Media whose shape is close to the screen's — a screenshot, a screen
recording, a portrait video, anything sent from the phone that made it — is therefore fitted by
its **width**, and its top edge lands under the status bar while its bottom edge lands under the
home indicator. Nothing is cut off in the layout; the picture is simply *covered*, top and bottom,
by the system's own furniture. Compared with the bubble, where the whole width is visible, this
reads exactly as the report words it: a little too zoomed in, and never quite whole.

The chrome was the other candidate and it is not the cause: the floating top bar and reply bar pad
their own horizontal insets only and never shrink the pager, and they are temporary. The system
bars are neither — they are always there, and no tap takes them away for good.

## Decisions

### 1. The media fits the area the system bars leave

`MediaPager` now hands each photo and video page `Modifier.windowInsetsPadding(systemBars only
vertical)`; the paint/zoom surface *is* that inset area, so the page's viewport, the photo's fit
box, the video's fit box and Telephoto's content location all agree on one rectangle: the window
minus the status bar (and notch) and minus the navigation bar (and home indicator). A
screen-shaped photo now shows its whole shape, with a sliver of black above and below, instead of
hiding its first and last rows behind the bars.

Photos and videos both get it, in one place, because the report is about both — the reason is
geometric, not per-type (`ZoomablePhoto(modifier = …)`, `VideoPage(modifier = …)`).

### 2. The chrome floats; it does not resize the media

The chrome's insets (`contentTopInset`, `contentBottomInset`, used by sound pages, which are text)
are deliberately **not** subtracted from the media: tapping the chrome away would then grow the
photo under the finger, and every tap would be a resize. The bars and the reply field stay glass
over a picture that keeps its size — the same choice every gallery app makes, and the reason the
pages are the viewer's backdrop source (R-VIEW-4).

The **keyboard** is not subtracted either (only `systemBars`, not `safeDrawing`): opening the
reply field keeps the media where it was, as it was, instead of re-fitting it into a shorter
window mid-sentence.

### 3. Nothing else about the geometry moves

The zoom bounds, the rotation, the fit box function (`fittedPhotoSize`) and the hero key stay as
they are (R-VIEW-1, R-VIEW-3, ADR 0008, ADR 0031). The shared element's bounds shrink with the
page, so the picture still travels from the bubble's tile to the exact rectangle it ends in, and
back.

## Alternatives considered

- **Shrinking the media to the chrome's band** (fit between the top bar and the reply bar, as a
  gallery with permanent bars would). It throws away the picture's size for furniture that
  disappears on the first tap, and it makes every tap a re-layout.
- **Keeping the pages full-bleed and padding only the picture inside them**, leaving
  `Modifier.zoomable` over the whole window. It keeps a tap or a swipe alive in the two strips the
  system bars own — where users do not aim, and where on iOS the system's own gesture areas
  already compete — at the cost of a second rectangle (the content box) that the zoom bounds would
  have to be told about, and inside which the content location would no longer be centred.
- **Fitting to `safeDrawing`** (which adds the keyboard and the display cutout). The keyboard case
  is the one that changes behaviour, and it changes it under the user's finger; the cutout is on
  the vertical axis only in portrait, where `systemBars` covers the same strip.
- **Doing nothing, on the grounds that the report may be about letterboxed media**, which the
  layout already shows whole. That is the one thing this change cannot explain: if a report comes
  back about an ordinary 3:4 photo that is fully letterboxed and still looks cropped, the cause is
  a zoom state that is not at fit, not the fit box, and it needs its own investigation — the
  geometry now has a single documented rectangle to check it against.

## Verification and release limits

- `ZoomablePhotoSizeTest` still holds: the fit box function is unchanged, and the page simply
  hands it a smaller viewport — the invariant it tests (aspect kept, whole picture inside the box)
  is the one that matters here.
- On a device: open a screenshot (a 9:19.5 image) from a chat both ways — its first and last rows
  must be visible, with black above and below; open a portrait video and confirm the same and that
  the seek bar no longer sits under the home indicator; open an ordinary 3:4 photo and confirm it
  is unchanged apart from a slightly narrower fit; tap once to hide the chrome and confirm the
  photo does **not** change size; reply to a photo and confirm the keyboard does not resize it;
  rotate a photo and confirm the rotation still fits; leave and re-enter the viewer to confirm the
  hero still starts and lands on the bubble's tile.
- On iOS the same pass matters most: the composition is mounted with `ignoresSafeArea`, so the
  bars are the only thing that used to cover the media.
- Not verified in this environment: no JDK, no Android SDK and no Xcode here, so the change was
  reviewed rather than compiled, and it needs the device pass above before release.
