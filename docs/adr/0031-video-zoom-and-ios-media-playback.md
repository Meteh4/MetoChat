<!--suppress SpellCheckingInspection -->
# ADR 0031: Video zoom, and the iOS media-player workarounds

- **Status:** Accepted
- **Date:** 2026-10-19

## Context

Three problems, all in the media viewer and the chat's sound bubbles:

1. Videos could not be zoomed. Photos zoom with Telephoto ([ADR 0008](0008-media-viewer.md)),
   but a video page had only a tap (chrome) — no pinch, no double tap, no way to look closer.
2. On iOS the video opened from a bubble did not fill the screen: anything that is not 16:9 —
   a portrait phone video above all — was drawn tiny and letterboxed inside a 16:9 canvas in the
   middle of a mostly black page. Android showed the same file at full size.
3. On iOS the progress of voice messages and audio files advanced in ticks — a visible jump about
   once a second — where Android glided smoothly.

All three come from ComposeMediaPlayer (0.11.4), whose bugs we cannot fix in a release build
without forking the library (see `docs/upstream/` for the one patch we do carry, for the macOS
seek):

- `DefaultVideoPlayerState.aspectRatio` on iOS is a `val` initialized once from the 16:9 default
  (`override val aspectRatio: Float = _videoAspectRatio.toFloat()`). The video's real size lands
  in `_videoAspectRatio` and in `metadata`, but `aspectRatio` — the value `VideoPlayerSurface`
  sizes its canvas from — never changes. The library's iOS `AudioPlayer.currentPosition()`
  computes `CMTime.value / CMTime.timescale` with **integer division**: the clock it reports is
  whole seconds, whatever the media time is.
- The app's own `AudioPlayback` then sampled that clock at 60fps and extrapolated at most 250ms
  past a frozen sample: on iOS the bar moved for a quarter second, froze for three quarters, and
  jumped at the next whole second — the reported "tick tick".

## Decisions

### 1. Videos zoom like photos

`VideoPage` now zooms through the same Telephoto wiring as photos, extracted as
`rememberMediaZoom` (`ui/media/MediaZoom.kt`) and shared by `ZoomablePhoto` and `VideoPage`:
pinch, double tap (fit / zoomed), one-finger zoom, flings with rubber banding, mouse wheel on
desktop, and the same cooperation with the pager. The zoom bounds are the video's fit box —
`videoZoomContentSize` gives Telephoto the video's pixel size (or a 1080-line stand-in of the
same shape), swapped for a sideways rotation — and rotating resets the zoom, exactly as for
photos (R-VIEW-3 now covers both). The tap that toggles the chrome is `zoomable`'s `onClick`.
The media editor's preview zooms with it, like photo previews. This is multiplatform by
construction: Telephoto is KMP, and the desktop players render into Compose `Canvas`es that
transform with everything else.

### 2. `VideoCanvas`: the app draws the video's box on iOS

A small expect/actual, `platform/VideoCanvas.kt`:

- Android and desktop delegate to the library's `VideoPlayerSurface`, which sizes its canvas from
  `VideoPlayerState.aspectRatio` — live and correct there.
- iOS draws its own `UIKitView` host around `AVPlayerLayer` (the library's own surface is that
  view plus the broken sizing), sized `Modifier.aspectRatio(liveVideoAspectRatio(player))` —
  the video's metadata size first, the interface's `aspectRatio` only before it lands — and fits
  the frames inside with `AVLayerVideoGravityResizeAspect`. The video is therefore its own box,
  as large as the screen allows, on every platform.
- The iOS view has `UIKitInteropProperties(isInteractive = false)`: it only draws, and every
  touch goes to Compose — the chrome tap and Telephoto's gestures work over the video, where the
  library's cooperative interop view kept still touches for itself.

`liveVideoAspectRatio` reads `VideoMetadata.width/height` (snapshot state on every platform)
before falling back to `aspectRatio`, so the canvas, the rotation fit (`sidewaysScale`) and the
zoom bounds all follow the video's true size — including on iOS, where the interface value is
the stale 16:9 default.

### 3. `AudioProgressClock`: a smooth position bounded by the player's samples

`AudioPlayback` no longer shows the player's raw reads. `ui/audio/AudioProgressClock.kt` runs
the position at the monotonic clock's 1x pace and takes the player's samples only as bounds:

- The position is `sample + lead + min(elapsed, cap)` — the last accepted sample's step onto the
  position, the lead the position had over it, and the time since — never more than one sample
  step (`cap` = 1s, where a truly stuck player's clock would leave the sound). A whole-second
  clock (iOS) therefore *glides* between its steps and re-anchors exactly where the glide
  already is; a millisecond clock (Android) re-anchors every tick. The 250ms extrapolation cap
  that caused the ticks is gone.
- A sample change is either a step (the sample is the position's floor, lead ~0) or a landed
  seek. `seekTo` remembers the sample read before the seek and ignores reads of it until the
  clock moves (the player reports the old position until the seek lands — the same ownership
  idea as `VideoPlayback`, ADR 0027), while the position runs on from the target and lands with
  the target's remainder over the sample. A paused or buffering span is held out (`hold`), and a
  player that reports no samples yet is run off the tick clock.

`AudioProgressClockTest` covers the iOS whole-second clock (the regression), seeks, pauses, a
stall the player does not report, and drift over ten minutes.

## Glass over a platform player

The chrome's glass blurs what the pager's `hazeSource` captures, and a capture holds only what
the composition draws. A UIKit interop view (`UIKitView` + `AVPlayerLayer`) is composited
**outside** that layer — Compose punches a transparent cut-out where the view sits (Haze's own
UIKit interop guide) — so an iOS `UIKitView` player can never be a glass source: behind a playing
video the capture is empty and the glass loses its frosted look exactly when the user notices it.
(An earlier attempt — a still-frame stand-in behind the player — could not work: the interop
cut-out erases everything Compose draws under the view. A stand-in above it would cover the
video.) The fix is the rendering path Haze prescribes: `VideoCanvas`'s iOS actual draws the video
**into** the composition (`AVPlayerItemVideoOutput` → Skia bitmap → `Canvas`), so the glass
blurs the live picture like any other content. Android's player surface is a `TextureView`
(drawn into the same layer; a `SurfaceView` would not be capturable) and the desktop surfaces are
Compose `Canvas`es; the video's still frame sits behind the canvas only as the pre-first-frame
fill. Without a thumbnail and before the first frame there is nothing to blur, and the glass
shows the page's black as it did.

## Consequences

- Videos zoom everywhere they play: the viewer and the media editor's preview. The zoom is
  capped at 3x the video's pixel size, like photos.
- iOS video playback no longer depends on the library's `aspectRatio`; the library surface is
  bypassed there (its subtitles and PiP are unused by the app). The custom canvas renders frames
  through `AVPlayerItemVideoOutput`; if the library later draws its iOS frames into the
  composition itself, `VideoCanvas`'s iOS actual can go back to the library surface.
- Voice and audio progress is smooth on every platform and seeks hold their target. Position
  accuracy is bounded by the platform's own clock (whole seconds on iOS).
- The glass chrome frosts the video again on every platform: the blur samples the video's still
  frame, the only part of a playing video the composition can capture.
- When a ComposeMediaPlayer release fixes `aspectRatio` (iOS) and `currentPosition()` (iOS),
  `VideoCanvas`'s iOS actual can go back to the library surface and `AudioProgressClock` can be
  re-evaluated; until then the workarounds are covered by `VideoCanvasTest` and
  `AudioProgressClockTest`.
