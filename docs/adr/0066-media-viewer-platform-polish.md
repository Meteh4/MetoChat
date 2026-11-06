<!--suppress SpellCheckingInspection -->
# ADR 0066: The media viewer, platform by platform

- **Status:** Accepted; device validation pending (iOS checklist at the end)
- **Date:** 2026-11-06
- **Scope:** The full-screen media viewer (`ui/media`) and the two platform seams it grew: the
  system chrome (`SystemBarsEffect`), the audio session of a playing video, the screen waking, and
  the image loader's memory budget. No data, network or storage model changes.

## Context

The viewer was reviewed end to end, iOS first, and the review found one class of problem over and
over: **the viewer is a Compose surface that behaves as if every platform's chrome were Android's**.
The photo and video surfaces themselves (Telephoto zoom bounds, the iOS frame pump that draws
`AVPlayer` frames into the composition so glass can blur them, the safe-area fit of ADR 0062, the
device-copy resolution of ADR 0063) held up. What did not was everything the *system* owns:

1. the status bar and the home indicator had no idea the screen is black,
2. no gesture leaves the viewer the way iOS users expect,
3. a video's sound obeyed the Ring/Silent switch, and a call talked over it instead of pausing it,
4. the iOS frame pump copied a full frame on every display tick of a 120 Hz ProMotion display,
5. the screen locked halfway through a video,
6. a page whose URL fetch failed **never asked again** — one offline moment made a video
   permanently unplayable for as long as the viewer was open,
7. a photo page had nothing to show until its 2048 px decode finished, although the chat bubble had
   already decoded the same file,
8. a video whose track carries a rotation — every portrait video recorded on a phone — opened
   **on its side**: the pump drew the stored frame and nobody applied the track's
   `preferredTransform`,
9. every photo page decoded 2048 px (~12.6 MB) whatever the screen could show,
10. the audio page told a screen reader nothing about its place in the gallery.

## Decision

### 1. The system chrome is told which surface is on screen — on iOS too

`SystemBarsEffect` was `Unit` on iOS while Android implemented it with a per-window
`WindowBarStack`. The viewer is **always dark** (`MetoChatTheme(darkTheme = true)`), so on an iPhone
in light mode it showed **black status bar glyphs and a black home indicator on a black canvas**.

iOS now keeps the same stack (one app-wide, because a scene has one window that the app styles):
`SideEffect` registers the composed surface's resolved `darkTheme`, `DisposableEffect` removes it,
and the top of the stack — else the user's theme preference, as `PlatformThemeOverrideEffect`
shows it during a theme transition — decides `overrideUserInterfaceStyle` on every window and root
view controller. The nesting rule is the Android one: a dark viewer over a light chat lifts the
chrome, and closing it puts the chrome back.

*Why not `preferredStatusBarStyle`*: it needs a custom root `UIViewController` wrapper under
`MainViewController`, and it cannot style the home indicator. *Why not only the theme preference*:
the preference says what the app looks like, not what the **surface on top** looks like.

### 2. A drag down closes the viewer

The viewer had no way out but its back button, and iOS has no edge-swipe back for a pager screen
(horizontal drags belong to the pager, and a left-edge gesture would fight the zoom). A vertical
drag moves the page with the finger — translated, shrunk to 88 % and faded to 60 % at 96 dp —
and releasing past 96 dp, or with a 1200 dp/s flick, closes it. Nothing else changes: a drag the
zoom (a zoomed photo panning) or the pager consumed never reaches it, because the gesture is the
parent's and Compose delivers a drag to the innermost consumer first; a drag that **starts** inside
the reply field is ignored outright.

### 3. A playing video owns the session and the screen

`startVideoSound` / `stopVideoSound` (expect/actual) put iOS's audio session into its playback
category while a video plays: the sound is heard with the Ring/Silent switch on (a video player's
behaviour, unlike a voice message's), and an `AVAudioSessionInterruptionNotification` pauses the
video instead of the system mixing with it. The session is deactivated when the video pauses, so
music the video interrupted resumes. Android and the desktop do nothing: ExoPlayer takes audio
focus itself.

`KeepScreenOnEffect` (a new `core:ui` seam) holds `keepScreenOn` on Android and
`idleTimerDisabled` on iOS while the video plays — a photo or a paused video does not keep the
screen awake.

### 4. A page that could not fetch its URL asks again

`ResolvePlayback` used to return early for any key already in `playbacks`, and a failure was
stored as `ResolvedPlayback(uri = null)`, so a page that failed once stayed "This video can't be
played" until the viewer was closed. Now:

- a **failure is not terminal**: the page carries `MediaPlaybackFailure` (network, missing object,
  anything else), says which, and is **tappable** — "Tap to try again" — which asks again;
- the network **coming back** drops every failed entry, so the pages retry by themselves;
- a URL that **resolved** is still fetched once per key, and only one request per key is ever in
  flight (`resolving`), because dropping the entry re-triggers the page's own request effect.

### 5. A photo page starts from what the chat already decoded

Bubble tiles decode at the size they draw (ADR 0064); the viewer decodes at 2048. Two different
memory-cache keys, so the page opened on a photo the user was *looking at* still waited for a full
decode. A page now draws a **stand-in decode at half the size it is drawn** (`Scale.FIT`) under the
sharp copy and lets the sharp one crossfade in over it (the reveal of ADR 0063 unchanged). With no
size yet there is no stand-in: an unsized request would decode the file whole, the very cost this
avoids.

### 6. Two smaller platform truths

- **The frame pump keeps to 60 pulls a second.** `CADisableMinimumFrameDurationOnPhone` is on in
  `Info.plist`, so the pump ran up to 120 times a second, each pull copying a whole BGRA frame
  (about 8 MB at 1080p) on the main thread. Frames are now pulled at most once per 1/60 s; a seek
  while paused still pulls, because the item time moved.
- **The image loader's memory budget is per platform.** Coil's `maxSizePercent` measures the
  process heap on Android but the **device's** physical memory on iOS, where a quarter of 6 GB is
  1.5 GB of bitmaps — a budget the system kills an app for crossing. iOS uses 2 % (about 120 MB on
  a 6 GB phone, 60 MB on a 3 GB one); Android and the desktop keep 25 % of the heap.

### 7. The video canvas turns the frames the way the track asks

`AVPlayerItemVideoOutput` vends **stored** frames; a player applies the track's
`preferredTransform` on top of them. Every iPhone portrait video is a *landscape* frame plus a
quarter turn, so the viewer drew it on its side — while the bubble's poster, made by
`AVAssetImageGenerator` with `appliesPreferredTrackTransform`, and the poster the page draws behind
the canvas both stood upright. The pager's box (from `metadata`) is portrait, the frame inside it
landscape, so the picture arrived rotated with black bars.

The canvas now reads the track — `videoDisplaySize` (the stored size turned by the transform, an
`expect` that is `null` on Android and the desktop, whose players draw upright themselves) and the
quarter turns from `atan2(transform.b, transform.a)` — and draws the fitted frame turned about its
centre, with the box and the zoom bounds taken from the **same** display size. Both are read once
per item: the track is not observable, so the library's metadata landing and the first frame are
the two moments that re-read it. The stored frame and the shown frame are now one source of truth,
so the zoom cap (3× the pixels) is right for a portrait video too.

### 8. A photo page decodes for the size it draws

Every photo page asked the loader for 2048 px — the message's own cap — whatever the screen showed:
~12.6 MB of bitmaps per page on a 900-px-tall desktop window, and the same 12.6 MB on a phone that
was already past the cap. A page now asks for `viewerDecodeEdge(viewportLongEdge)`: twice the edge
it can show (headroom for zoom), never past `MessageLimits.MAX_IMAGE_DIMENSION`, never under 640 px,
and snapped up to a 64 px step so a resized window reuses one cache entry per step instead of
decoding again for every pixel.

The value comes from the **viewport**, never from the photo's own size, so the photo's dimensions
landing (the `onSuccess` intrinsic size) changes nothing and the page still decodes once. On a phone
the doubled viewport already passes the cap, so the cap stays — which is what the 3× zoom needs.

### 9. Every page says its place

A photo and a video page already announced "Photo, 3 of 12"; the audio page announced nothing, so a
VoiceOver user swiping through a mixed gallery lost the thread at every voice message. It now
states its place on the page itself — `chat_media_voice_with_position` or
`chat_media_audio_with_position`, falling back to `media_viewer_voice` / `media_viewer_audio`
outside a pager — and the viewer passes the position to it the way it already did for photos and
videos.

### 10. What the viewer saves for its rotations is a list

The rotate action gives a page a view-only quarter turn, kept per page in a `rememberSaveable` state
map so a viewer the system recreated — or a device the user turned — still shows it. Its `Saver`
first returned `SnapshotStateMap.toMap()`, and that is a **member** function, not the stdlib one: it
hands back the immutable map Compose keeps *inside* the state. That map is neither `Serializable`
nor `Parcelable`, and it is empty — printing as `{}` — the moment the viewer opens, so Android's
saved-state registry refused it and **opening any photo or video crashed**:
`java.lang.IllegalArgumentException: {} cannot be saved using the current SaveableStateRegistry`.
iOS has no such check, which is why only Android showed it.

The saver now writes a flat list of `key, turns` pairs and rebuilds the map from it
(`flattenRotations` / `rotationsFromSaved`), and `MediaViewerRotationsTest` covers the empty case,
the round trip and a list that no longer looks like pairs. The lesson outlives the viewer: a
`Saver`'s **output** is the saved value, so it is the saver's job to return something the platform's
saved state takes (PROJECT_RULES §11.3).

### 11. A video that failed to open is opened again, not just refetched

§4 gave a page whose URL fetch failed a way to ask again. A page whose **player** failed had none.
`PlayWhileCurrent` opened the video once — an `opened` flag set inside a
`LaunchedEffect(playback, streamUri)` — and after that the flag was never cleared: the player was
never handed a URL again, so a decoder error, a file the platform player would not take, or a URL
that expired between the fetch and the open left the page showing *This video can't be played.* for
as long as the viewer stayed open. A refetched URL did not help either: the effect restarted, saw
`opened == true`, and only called `play()` on a player with nothing to play.

The open is now asked for, not latched. `PlayWhileCurrent` takes the URL, an `openRequests`
counter, and clears its marker whenever either changes — a first URL, a refetched one, or a tap on
the failure pill all open the video again. A player error on its own does **not** reopen (that
would be a loop against a file that will never play); the pill's tap is the request, and it is the
only one. The pill text is unchanged: it still says the video can't be played, and now says it can
be tried again.

## Alternatives considered

- **A custom root view controller for the status bar** — rejected in §1: more UIKit to own, and no
  home indicator.
- **Edge-swipe back on iOS** — rejected: the pager owns horizontal drags at 1× zoom and Telephoto
  owns them when zoomed; a left-edge gesture would be a third claimant to the same finger.
- **Keeping the ambient category for video sound** — rejected: a video plays its sound the way
  YouTube or Telegram do; a *voice message* keeps respecting the switch.
- **Closing replaced frame bitmaps immediately on a size change** — rejected: the frame Compose
  drew last may still read the old bitmap, so they are freed one copy later.
- **Asking for BGRA frames through an `NSDictionary`** (the documented reason the pump converts
  every frame through `VTPixelTransferSession`) — deferred, not rejected: it removes a per-frame
  pass, but it needs a measurement on a device before it is called a win.
- **Decoding photos at a fixed 2048 px** — rejected in §8: the cap is what a zoomed-in page needs
  on a phone, not what a desktop window can show, and it never adapts downwards.
- **Reading the decode edge from the photo's own size** — rejected: the size lands *after* the first
  decode, so the page would decode twice, which is the cost the rule exists to remove.
- **Drawing the frames as they arrive and letting the view rotate** — rejected: the library's
  iOS surface sizes itself from `aspectRatio`, a `val` fixed at 16:9 (ADR 0031), and the rotation
  must follow the *track's* angle, not the page's.
- **Not retrying failed playback URLs automatically** — rejected: the fetch is cheap and a page
  must not stay dead because one attempt met no network.

## Tests

`feature/chat/impl/src/commonTest/.../ui/media/MediaViewerViewModelTest.kt`:

- `aFailedPlaybackIsAskedAgainAndPlaysOnceItsUrlArrives` — a network failure is carried into the
  page as `MediaPlaybackFailure.Network`, and the second request's URL reaches the page.
- `pagesThatFailedOfflineAskAgainWhenTheNetworkReturns` — the connectivity coming back drops the
  failed entry, and the page resolves again.
- `aVideoWithoutUrlIsUnavailable` — now also asserts the failure kind.

`feature/chat/impl/src/commonTest/.../ui/media/ZoomablePhotoSizeTest.kt`:

- `theSharpDecodeIsSizedForTheScreenAndSnappedToACacheStep` — 2× the drawn edge, rounded up to the
  step; a tiny window never decodes under the floor.
- `theSharpDecodeNeverPassesTheMessageMaximum` — a tall window or a huge one stops at 2048.
- `anUnknownViewportFallsBackToTheFloor` — 0, NaN and ∞ all give the floor.

`feature/chat/impl/src/commonTest/.../ui/media/MediaViewerRotationsTest.kt`:

- `an opened viewer saves a list, never a map` — the saved value is a `List`, and an empty one at
  that, so no platform can be asked to hold the state map's own view.
- `the quarter turns come back as they were` — a save/restore round trip keeps every page's turns.
- `anything that is not a pair list is ignored instead of crashing` — null, a string and a
  half-written list restore to nothing instead of throwing.

`feature/chat/impl/src/commonTest/.../platform/VideoCanvasTest.kt`:

- `the size the track shows beats the metadata's stored shape` — a stored landscape size with a
  portrait display size gives a portrait box and portrait zoom bounds.
- `an unusable display size falls back to the metadata` — `Size.Zero` and a NaN size are ignored.

## Device checklist (iOS)

1. Light mode, open a photo: the clock and battery are **white**, the home indicator is visible.
   Close the viewer: the chat's chrome is light again.
2. Drag a photo down and release: it follows the finger and closes past ~96 dp; a flick closes it
   from further; a drag starting in the reply field does not.
3. Ring/Silent **on**: a video has sound. A call arrives: the video pauses, and does **not** resume
   by itself.
4. A 1080p 60 fps video for five minutes: the screen stays awake; check Energy/Time Profiler for
   the pump (before/after the 1/60 s budget).
5. Airplane mode, open a video, wait for "Tap to try again", turn the network on, tap: it plays.
6. Open the same photo twice: the second open shows the stand-in immediately.
7. iPad: the share sheet opens (popover anchor), the viewer rotates with the device.
8. A **portrait** video recorded on the phone opens upright, fills the portrait box without black
   bars on the sides, and its zoom stops at 3× the pixels; a **landscape** one still fills the
   screen upright. (A video with no turn on its track must not move — the rotation is 0.)

## Still open (measured, not guessed)

- The BGRA bridge of the frame pump (see alternatives) and a cap from the track's nominal frame
  rate rather than a flat 60 Hz.
- Instrumented measurement of §8: XCTest/Android benchmark of the decode edge against a real
  photo set (the rule is asserted structurally; the win is a memory figure nobody has taken yet).
- A retry affordance in the *audio* page comes from the same `onRetry` seam the video page uses,
  but only the video's failure is asserted here.
- §11 is a behaviour that needs a viewer in front of a user: reopen a video that failed (an
  airplane-mode open followed by a tap on the pill, and an expired URL that is refetched while the
  page is current), on both platforms.
