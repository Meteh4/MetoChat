# ADR 0027: Live video scrubbing — the video follows the finger along the seek bar

- **Status:** Accepted
- **Date:** 2026-10-15

## Context

The video viewer's seek bar ([ADR 0026](0026-meto-slider.md)) drove the player the way
ComposeMediaPlayer's own controls do: every value the finger chose went to `seekStart` (the bar's
position, nothing else) and the one seek happened on release, through `seekFinished`. Three
complaints followed, and together they describe one experience. Seeking felt coarse and
unpredictable — "only ten seconds at a time", "to the millisecond, please" — because nothing on
the screen showed where the finger was taking the video until it got there. Dragging to the end of
an eleven-second video "landed at the ninth second": the video kept playing under the finger and
its clock stopped where playback happened to be when the seek ended it, so the caption under a
thumb at the end read `00:09`. And the thumb, which had glided smoothly in the slider's first
version, now advanced in ticks on a playing video (that part was the slider's: see ADR 0026,
decision 5, as amended).

ComposeMediaPlayer 0.11.4 is what it is on both platforms: Android updates its clock and
`sliderPos` only while playing (every 16ms) and stops both at `STATE_ENDED`; iOS updates them from
a periodic observer at 15fps and marks every seek as loading until it completes, learning it is
paused a dispatch after `pause()`; `seekTo` is exact on both (ExoPlayer's default seek parameters;
`AVPlayer` with zero tolerance). Neither pauses for a scrub, previews frames, or keeps a caption
honest while a finger holds the bar.

## Decisions

1. **The video follows the finger.** `VideoScrub` (the viewer's) sits between `MetoSlider` and the
   player. Every value from the bar still goes to `seekStart`, so the bar and its caption are the
   finger's at once; and once the finger has stayed on the bar for 120ms the video is seeked to
   the bar's value at most every 100ms — `snapshotFlow` on `sliderPos`, conflated, so one seek is
   in flight for the latest value and never a backlog — until the finger lifts, when
   `seekFinished` seeks to the final value exactly. The frame under the finger is the one being
   chosen, as finely as the finger can place it; the thumb and the beam are already there.
2. **Playback pauses for the scrub and resumes on release.** Before the first live seek the player
   is paused if it was playing, and `finish` plays it again — unless the finger left it at the very
   end, where the video has ended and playing would start it over (both players restart from zero
   when told to play at the end). The play / pause button reads a video paused for a scrub as
   playing, and a tap on it during the scrub keeps the video paused afterwards instead of fighting
   the resume. Deferring the pause to the live loop is what lets a tap seek once, on release,
   without a pause–play round trip. The first live seek waits (at most 300ms) until the player
   reports itself paused: both players learn of a pause a dispatch after `pause()` — on iOS a KVO —
   and a seek made before that resumes playback when it completes.
3. **The bar keeps the finger's value until the player has arrived there.** After the final seek a
   player can still report, for a tick, the position it had before it — on iOS the periodic
   observer writes it over `sliderPos` as soon as playback resumes, before the seek completes, and
   the bar and its caption would snap back to where the scrub began and then jump forward. So the
   player's `userDragging` flag, which is what stops both players writing their position over the
   bar, stays set after release until the player's clock has moved on from its pre-seek value and
   arrived at the target (at it, or up to half a second past it once playback has resumed); a
   paused player whose clock never moves lets go after five seconds, and writes nothing meanwhile.
   A new touch during that hold simply takes the bar back.
4. **The caption is the bar's, not the player's.** The position under the bar is the player's clock
   only while it plays, no finger holds the bar and the clock agrees with the bar (it lags a seek
   by a tick); otherwise it is `sliderPos` over the duration — so a paused seek, a scrub, an ended
   video and the moment after a release all read what the thumb shows, and a drag to the end reads
   the length. Both captions use the app's `MediaFormatter` (`0:07`, as the audio page), not the
   player's `00:07`.
5. **Loading never flashes over a seek.** The video page shows its poster only until the video
   has first played, never again over a later load, and shows the spinner only once loading has
   lasted 400ms — a seek's buffering, a hundred times a scrub on iOS, is not a stall.

## Consequences

- A scrub costs a seek per 100ms while the finger moves; ExoPlayer and `AVPlayer` both supersede a
  seek still in flight, so a fast drag renders the frames it can and the frame at the finger as
  soon as it slows.
- Audio stops while a finger holds the bar, as it does in the platform players. A video that was
  paused stays paused; a video that was playing plays on from where the finger left it.
- `VideoScrub` is a small, player-agnostic state object; should the player one day preview frames
  of its own or scrub while playing, only it changes.
