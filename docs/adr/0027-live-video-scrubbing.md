<!--suppress SpellCheckingInspection -->
# ADR 0027: Live video scrubbing — the seek bar is the app's, and the video follows the finger

- **Status:** Accepted
- **Date:** 2026-10-15

## Context

The video viewer's seek bar ([ADR 0026](0026-meto-slider.md)) was ComposeMediaPlayer's own slider
state (`sliderPos`, `seekStart`, `seekFinished`): every value the finger chose went to the
player's slider position and the one seek happened on release. Three complaints followed, and
together they describe one experience. Seeking felt coarse and unpredictable — "only ten seconds
at a time", "to the millisecond, please" — because nothing showed where the finger was taking the
video until it got there. Dragging to the end of an eleven-second video "landed at the ninth
second": the video kept playing under the finger and its clock stopped where playback happened to
be when the seek ended it, so the caption under a thumb at the end read `00:09`. And the thumb,
which had glided smoothly in the slider's first version, advanced in ticks on a playing video
(that part was the slider's: see ADR 0026, decision 5, as amended).

A first fix drove the same player state harder — live seeks while the finger held the bar, the
player's `userDragging` flag held after release until its clock "arrived" within a window of the
target. That produced the next two complaints: after a seek to the end the bar snapped back, and
after a seek the thumb froze while the video played. Both were the same mistake: the bar's
position was still the player's, guarded by heuristics. A play from the end restarts both players
from zero, which is never within a window of the end, so the guard held the bar frozen for its
timeout and then let the player snap it back.

ComposeMediaPlayer 0.11.4 keeps its slider position in ways that are not the bar's truth. On
Android `sliderPos` and the clock are written by a 16ms loop that runs only while playing and
stops at `STATE_ENDED`, so after a paused seek, and after the end, both are stale. On iOS, they
come from a periodic observer at 15fps; `sliderPos` is skipped while `userDragging` or
`isLoading`, and `isLoading` is set by every seek and cleared either by its completion or by a
time-control KVO, so it can clear early (a stale write) or late (a frozen bar). What both players
do keep honestly: the clock advances while the video plays and, on iOS, when a seek lands; it
never changes otherwise. `seekTo` is exact (ExoPlayer's default seek parameters, `AVPlayer` with
zero tolerance), and both report the end (`onPlaybackEnded`).

The desktop app has a third player. ComposeMediaPlayer's macOS backend (`MacVideoPlayerState`
over a Swift `AVPlayer`) seeks with `player.seek(to:)` and no tolerance arguments — AVFoundation's
fast seek, which lands on the nearest keyframe, seconds from the target on ordinary footage.
That is where "an eleven-second video lands at the ninth second" and "the bar goes back after a
seek to the end" are seen most: the video really is at the keyframe before the end. The same
backend writes its clock to the target at once (optimistically) and to the landed time when the
native seek returns. It polls the clock five times a second and from each captured frame while playing,
and, told to play at the end, stays there (the phones' players start over). None of it can be
changed from the app; precise seeking there needs the library's seek to pass zero tolerances.
macOS is the library's only inexact backend: its Windows player seeks the Media Foundation
reader to the preceding keyframe and drops every frame before the target, its Linux player seeks
with `GST_SEEK_FLAG_ACCURATE`.

The ways out were weighed (2026-10-15). *Upstream fix*: the seek with zero tolerances and, for a
paused seek, a bounded wait for it to land before the one frame the Kotlin side reads is
captured (`docs/upstream/composemediaplayer-macos-precise-seek.patch`, against v0.11.4 and
identical `master`). The maintainer merges outside fixes within days (PR #243) and releases every
month or two. *Override until then*: the library's `NativeLibraryLoader` tries
`System.loadLibrary("NativeVideoPlayer")` before extracting its own dylib. A dylib built from
the patched sources (`build.sh`: `swiftc` + `clang`, a few seconds on a Mac) on
`java.library.path` replaces the player's native half without a fork, though it is bound to the exact library
version and must be rebuilt or dropped at every upgrade. *Another desktop player* (vlcj,
JavaFX media, another multiplatform library) replaces a working pipeline, bundles tens of
megabytes and changes nothing on the phones. *Encoding our videos with short keyframe intervals*
is not ours to do: videos are sent as recorded. The upstream fix is the decision; the override is
documented, not adopted, until a release is too far off to wait for.

## Decisions

1. **The seek bar's position is the app's.** `VideoPlayback`, owned by the video page for the
   life of its player, holds the bar's position as a fraction and is what the chrome's controls
   show; the player's `sliderPos`, `userDragging`, `seekStart` and `seekFinished` are not used at
   all. The position is read from the player's clock every frame while the video plays, and never
   from a clock that is not running: a paused video's bar does not move because nothing moves it.
2. **The position has an owner, and a seek hands it over without a heuristic.** While a finger
   holds the bar the position is the finger's. When the finger lifts the player is seeked to the
   final value and the position is *pending*: it keeps the finger's value until the player's clock
   differs from what it read before the seek. The clock changes only by playing or by a seek
   landing, so the first change is the seek's own or playback resumed from it — and a play from
   the end, which restarts the video, is a change too, so the bar follows the restart instead of
   freezing. Nothing the player still reports from before the seek can reach the bar, and there is no
   window to fall outside of or timeout to expire: a paused player whose clock never moves
   leaves the position pending, which is where the thumb is. The end is the one value not
   read from the clock: `onPlaybackEnded` puts the bar at the end, so a video that ends — by
   playing out or by a seek — reads its full length and not the last tick before it.
3. **The video follows the finger.** Once the finger has stayed on the bar for 120ms the video is
   seeked to the bar at most every 100ms — `snapshotFlow` on the position, conflated, so one seek
   is in flight for the latest value and never a backlog — until the finger lifts. A tap is over
   sooner and seeks once, on release. The frame under the finger is the one being chosen, as finely
   as the finger can place it; the thumb and the beam are already there.
4. **Playback pauses for the scrub and resumes on release.** Before the first live seek the player
   is paused if it was playing, and the release plays it again — unless the finger left it within
   the last tenth of a second, where it has ended or is a frame from it and playing would start it
   over (both phones' players restart from zero when told to play at the end; iOS decides that
   from a current time quantized to the item's timescale). Where seeks land before their target
   (`videoSeeksAreExact` is false: the desktop) the release plays on even from the end, since the
   video lands with room to play on from and would otherwise sit paused at a keyframe the user
   never chose. The first live seek waits (at most 300ms) until the player reports itself paused:
   the players learn of a pause a dispatch after `pause()` — on iOS a KVO, on the desktop a
   mutex-ordered coroutine — and a seek made before that resumes playback when it completes. The
   play / pause button reads a video paused for a scrub as playing, and a tap on it during the
   scrub keeps the video paused afterward instead of fighting playback resumption.
5. **The caption is the bar's.** The position under the bar is the bar's fraction of the length,
   so it always agrees with the thumb — scrubbing, pending, playing, paused or ended — and a drag to
   the end reads the length. Both captions use the app's `MediaFormatter` (`0:07`, as the audio
   page), not the player's `00:07`.
6. **Loading never flashes over a seek.** The video page shows its poster only until the video
   has first played, never again over a later load, and shows the spinner only once loading has
   lasted 400ms — a seek's buffering, a hundred times a scrub on iOS, is not a stall.

7. **An ended video plays from its start, the same everywhere.** `VideoPlayback.play` — the
   button's and the page's (a page current again) — seeks an ended video to zero before playing
   it and puts the bar at the start at once. The phones' players would start over by themselves;
   the desktop player, told to play at the end, stays there and would leave the button dead.

## Consequences

- One frame-rate sampler per shown video page while it plays or a seek is pending (three reads
  and a compare); a paused video costs nothing. A scrub costs a seek per 100ms while the finger
  moves; ExoPlayer and `AVPlayer` both supersede a seek still in flight, so a fast drag renders the
  frames it can and the frame at the finger as soon as it slows.
- Audio stops while a finger holds the bar, as it does in the platform players. A video that was
  paused stays paused; a video that was playing continues from where the finger left it.
- The bar's smoothness is the slider's: Android's clock ticks every 16ms and iOS's 15 times a
  second, and the thumb's spring turns either into one glide (ADR 0026, decision 5).
- On the desktop the bar shows where the video really is after a seek: the keyframe its player
  landed on, which can be seconds before the thumb was released. The alternative — holding the
  bar at the finger's value over a frame from elsewhere — would lie, and the clock would correct
  it the moment playback resumed. The fix belongs in the player's seek.
- `VideoPlayback` is a small, player-agnostic state object; should the player one day preview
  frames of its own or scrub while playing, only it changes.
