<!--suppress SpellCheckingInspection -->
# ADR 0062: iOS video frame presentation

- **Status:** Proposed — implementation requires an iOS build and device verification
- **Date:** 2026-11-06

## Problem

The viewer draws an orientation-correct poster both over and permanently behind its video. The
custom iOS canvas copies pixel buffers without applying a track's preferred transform. A portrait
video stored as landscape pixels plus a 90-degree transform can consequently play sideways, with
parts of the portrait poster still visible around it. `isPlaying` is also not a first-frame signal.

## Decision

Keep the Compose frame path for now so the existing zoom, Compose chrome and live Haze backdrop
remain possible; replacing it with `AVPlayerLayer` trades those properties for native playback and
needs a separate interop prototype. On iOS asynchronously load the current item's video track
transform, apply its complete linear affine transform exactly once to the pixel-buffer image, fit
the transformed bounds to the viewport, and use those same bounds for zoom and user rotation.
Normalize the track translation when centering the transformed bounds. If the item has a video
composition, it owns the output transform. Failed, invalid or unavailable metadata falls back to
identity; this is a compatibility fallback, not evidence that orientation is correct for that file.

Show one poster above the canvas until the first renderable iOS frame arrives; remove it completely
afterwards. Item replacement resets the frame and transform; a paused seek retries until a new
frame is obtained and keeps the previous frame until then. Android and desktop retain the library's
existing `isPlaying` handoff because that API does not expose a first-frame callback here. They
need regression checks: this change does not claim their handoff is frame-accurate.

While paused, the pump polls item/clock changes every 100 ms instead of requesting every display
frame, waking earlier when playback resumes. It must still poll because native item and paused-seek
clocks are not reliably observable Compose state. While playing, it skips copying when
`AVPlayerItemVideoOutput` reports no new pixel buffer. This is a reduction in requested work, not a
measured FPS, power or thermal improvement; first frames, slow seeks and rapid resume require device
validation.

The pixel pump still copies video frames to CPU bitmaps. This change does not solve HDR/color,
performance, dropped frames, DRM, PiP, subtitles, or prove that double buffering is safe across
all renderer schedules. Reconsider a native layer or a Metal texture pipeline after measuring real
devices; native interop requires an explicit decision on glass, gestures, overlay ordering and
accessibility. For video compositions, streams with changing tracks, and unusual clean apertures,
the assumption that output frames are presentation-oriented must be tested on the target OS.

## Validation required

- Run common/JVM tests including `VideoFrameTransformTest`, and compile the iOS framework on macOS.
- On a real iPhone, compare playback with Photos/AVPlayer for portrait and landscape videos with
  identity, 90, 180 and 270 degree track transforms, and mirrored front-camera content. Include
  already-rotated pixel data, square video, iPhone and Android sources, local and downloaded E2EE
  files, and trim-editor preview. Check the first and final frames against the poster.
- Verify the single poster disappears when the first frame actually appears, including slow
  startup, offline/error, rapid swipes between items, pause, background/foreground, replay and
  paused/live seek. No previous item's frame may appear on the next item.
- Verify fit/letterboxing, zoom/pan, viewer rotation, chrome gestures and live blur; check Android
  and desktop for poster, playback and zoom regressions.
- Profile 1080p and 4K, 30/60 fps, long playback, memory, thermal load, dropped frames and colors
  on representative iPhones. Avoid logging media paths, keys or decrypted frame data.

### Fit and zoom bounds

The video canvas already fits each frame to the viewport, including upscaling small videos.
Telephoto must be told the already-fitted visual bounds, not `ContentScale.Inside` bounds based on
raw pixels: the latter are smaller than the painted image for low-resolution video and cause its
base Fit transform to scale the canvas again. The video uses Telephoto's fit-aligned location;
photo zoom keeps its existing behavior. Device validation must include small and large portrait,
landscape and square videos, plus rotation, pinch and double-tap zoom.
