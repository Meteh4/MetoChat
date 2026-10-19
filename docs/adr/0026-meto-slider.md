<!--suppress SpellCheckingInspection -->
# ADR 0026: The slider — a lit glass track with a thumb that turns into the lens

- **Status:** Accepted
- **Date:** 2026-10-15

## Context

Three screens choose a value along a range: the media editor's brush width, the sticker editor's
brush size and the video viewer's seek bar. All three used Material 3's `Slider` as it ships — a
flat bar of `primary`, a tall thin handle with gaps, and a Material ripple. It was the last Material control
left in an interface in which every other control had been rebuilt in the app's own language: the
glass toggle with its light behind the glass ([ADR 0015](0015-light-under-glass.md)), the selection
controls with the tab bar's lens as press feedback ([ADR 0016](0016-press-lens.md)), and the tiles and
discs of the settings. The request was for a slider that belongs with them: Material's size kept,
the progress color changed a little, and a thumb that looks like the toggle's unlit disc. That small
pill sits inside the bar, glides to a tapped place with a proper animation, and grows into
glass while a finger holds it.

## Decisions

1. **The track is the toggle's pill at a slider's length (and `MetoRangeSlider` is its two-bound and media-strip counterpart).** `MetoSlider`'s track is the glass of
   `MetoGlassToggle` — `glassFill` over an untinted theme surface, `litContent`, no rim, ringed
   **outside** its bounds by `MetoBorder` (`drawSliderBorder` / `drawRangeSliderBorder`, expanded by
   half the 2dp stroke width on every side with concentric outer corner radius so the ring never
   narrows the 16dp interior or clips the thumb). It stays at Material's track height
   (`MetoSpacing.sliderTrackHeight`, 16dp, or `MetoSpacing.trimStripHeight`, 56dp, when
   `MetoRangeSlider` frames media `trackContent`) and touch target (48dp), filling the width it is
   given, so no screen is laid out again.
2. **Progress is a light, not a bar.** The covered part of the track is drawn by the slider and
   captured as its own backdrop, with the glass over it as a sibling (R-COMP-42, R-COMP-44). It draws a beam
   from the track's start to the **middle** of the thumb: its round nose ends at the thumb's
   center, so the lit track stops where the value is and nothing is lit past it (amended
   2026-10-15: the first version ran the beam round the thumb, which with a pill thumb read as
   progress reaching the thumb's far end). The beam is a gradient from a tail color to the core at the
   thumb, with a small hot spot at the thumb's center painted within the beam's own shape, which
   the glass softens into a glow at the beam's end. The core is the theme's
   `primary`, the tail the core faded 55 % into `primaryContainer` — a slightly different progress
   color, as asked, that is still the app's "on" — and the whole light comes on over
   the first 4 % of travel, so an empty slider shows none. `MetoSliderDefaults.colors` keeps the set
   in one place; a slider that belongs to a colored subject may pass its own core and glow.
3. **The thumb is the toggle's unlit disc, a pill filling the track's height, under its ring.** At
   rest, it is a solid pill in the theme's `outline` — as tall as the track (16dp) and, like the
   toggle's disc, 1.45 times as wide as it is tall, its end cap concentric with the track's at
   either end of the range so its end lies on the track's end. It is drawn over the glass as its
   content, crisp, with the shared ring drawn over it: the ring is faint (`MetoBorder.ALPHA`), so
   the thumb shows through it to the track's edge and the ring is never broken where the thumb
   is. There is no Material handle and no gap in the track. (Amended 2026-10-15, three times: the
   first version drew a 10dp round disc; the user asked for a pill, then for one that fills the
   track inside the ring (12dp), then for a bigger one still — the whole height, under the ring.)
4. **Under a finger the thumb becomes the lens.** On touch the press lens of the selection controls
   grows out of the pill, keeping its proportions, to 1.75 track heights (28dp by 40dp on the
   standard track; 1.5 at first, enlarged on request) while the pill dissolves into it (its alpha
   is one minus the swell). It stays while the finger does and shrinks back into the pill when it
   lifts; a quick tap sees the whole motion. It is the same choreography and the same glass as ADR 0016's —
   `MetoPressLens` was split into `rememberPressLensSwell` (the swell) and `pressLensGlass` (the
   glass) so the slider shares them instead of re-implementing them (R-COMP-45) — only laid out at
   the thumb's place rather than at a control's center, at its size, not scaled. The lens refracts
   the track alone: the track (light, glass, border and thumb) is captured as a second backdrop the
   slider owns, so the lens shows the pill's edge and the beam's hot end bent at its rim wherever
   the slider is placed, and never samples the page. Where liquid glass cannot be drawn the lens is
   the faint tinted pill of ADR 0016's fallback and the thumb does not dissolve.
5. **The thumb never jumps.** `MetoSliderMotion` holds one place fraction. A value set by the
   caller — a tap, a key, a player's position ticks, a reset — springs the thumb there on the
   motion scheme's spatial spring, from wherever it is and with the velocity it has, so rapid
   changes retarget one animation. A finger that takes the track makes the thumb glide from where
   it is to the finger on the same spring and then carries it 1:1. The value follows the finger at
   once, the thumb catches up on a second `Animatable` that springs the remaining distance to zero,
   and on release the spring takes over where the finger left the thumb, finishing on the
   caller's value should that differ (a caller that rounds, clamps or kept its value). The fraction
   is read in draw and layout only; moving the thumb recomposes nothing.
   *Amended 2026-10-15.* The first version handed the thumb over inside coroutines launched
   `UNDISPATCHED` that first called `Animatable.stop()`/`snapTo()`. Those **suspend** whenever another
   coroutine is animating the same `Animatable` (the mutator mutex cancels it and waits). On a
   playing video — whose position ticks kept the settle spring running — a tap's hold flipped its
   "held" flag only after the release had already run and found nothing to let go: the thumb stayed
   in a finger's hold for good and ignored the value from then on. Hand-overs are now synchronous
   snapshot writes: a hold reads the spring's place and velocity, cancels the springs, installs a
   fresh catch-up `Animatable` at the distance to the finger and flips the flag, all in the caller's
   frame; a release does the same with a fresh settle `Animatable` where the thumb is. The springs
   run as children of one job, canceled together at each hand-over. The settle spring is also no
   longer driven by a `LaunchedEffect` keyed on the value, which a player's 16ms ticks restarted
   every frame — each restart canceled the old animation before the new one began, losing its frame
   time and velocity, so the thumb could stall. One `snapshotFlow` collector for the slider's life
   calls `settleTo`, which starts the new animation while the old one still runs, so `Animatable`
   carries both over. `MetoSliderMotionTest` drives the motion on a `BroadcastFrameClock` and pins
   these down: a hold and a release in one frame leave the thumb free, a value that changes every
   frame keeps it moving, and no hand-over jumps.
   *Amended again 2026-10-15.* With the spring retargeted rather than restarted, a playing video's
   thumb advanced in ticks. A spring counts as settled once it is within its visibility threshold of
   the target, and the threshold a spec carries by default is a hundredth of the value's unit — a
   hundredth of the *track*, for a fraction. A position that advances a fraction of a percent per
   update therefore finished every retarget on its first frame: the thumb snapped to each new
   value and moved at whatever rate the player reports (every 16ms on Android, 15fps on iOS, with
   whatever jitter the main thread adds), where the restarted spring had, by accident, smoothed
   that. The thumb's spring is now the scheme's spatial spring with a threshold of a ten-thousandth
   of the range (`thumbSpring`, under a pixel on any track). Its feel is unchanged, and every
   retarget, however small, is a continuous motion that carries its velocity into the next, so a
   ticking value is one glide about 80ms behind the player. The test for it drives a change of
   0.2 % and sees the thumb between the two values a frame later, not at the new one.
6. **A touch is claimed horizontally — or by staying.** The gesture emits the press at once (the
   lens grows) but takes the value only after a horizontal touch slop, on a lift without one (a
   tap), or — added 2026-10-15 — once the finger has rested on the track for the long-press
   timeout without moving, which no scroll wants. The thumb then glides to the resting finger and
   follows it whichever way it moves from there, so a press-and-hold scrubs without first having to
   travel the slop. A vertical scroll or a pager's swipe that starts on the track can still take the
   pointer; once claimed, every move is consumed, so nothing under a seek bar follows a seek.
   Arriving at either end of the range is felt once through `MetoHaptics.thresholdReached()`
   (R-FB-2); `onValueChangeFinished` follows the last value of a touch.
7. **What Material had and nothing else.** The API mirrors `Slider` — `value`, `onValueChange`,
   `enabled`, `valueRange`, `onValueChangeFinished`, `colors`, `interactionSource` — so the three
   migrations were renames. Range semantics with a `setProgress` action and `disabled` are
   declared; a focused slider answers the arrows (a hundredth of the range, mirrored right to
   left), Page Up/Down (a tenth) and Home/End. `steps` and the value label are left out until a
   screen asks for them (R-COMP-14); when one does, ticks go into the light, not over the glass.

## Consequences

- Material's `Slider` is no longer imported anywhere; R-COMP-51 forbids it. The three call sites
  changed one identifier each.
- A resting slider costs one glass pass (the track's, like a toggle) and one captured layer for the
  track; the lens and its pass exist only while the swell is above zero. A seek bar whose value
  ticks continuously rebuilds two brushes per frame (`drawWithCache`) and retargets one spring per
  tick, nothing more.
- How the video viewer drives the slider — live seeks while the finger holds the bar, playback
  paused for the scrub, a caption that is the bar's — is [ADR 0027](0027-live-video-scrubbing.md).
- The pure mappings — value to fraction and back, the thumb's place and the finger's place in both
  layout directions, the light's fade-in, the keyboard targets — are covered by `MetoSliderTest`.
- Dropping the Material handle means a thumb at rest is a 12dp by 17dp pill inside the track; the
  48dp touch target and the lens that grows on touch carry the affordance, as they do for the toggle.
