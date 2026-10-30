<!--suppress SpellCheckingInspection -->
# Adaptive Voice and Audio Viewer — Four-Perspective Review

- **Date:** 2026-10-30
- **Scope:** The fullscreen viewer's voice-message and audio-file pages; photo/video rendering and
  domain playback APIs are unchanged.

## Findings

The previous fixed vertical stack combined 160dp artwork, single-line titles, large spacers,
seeking, timestamps and a 72dp play control. It did not adapt to short windows, had no scrolling
fallback, and reserved only status-bar height rather than the real floating sender bar. Its
playable-URI effect also left preparation outstanding when a page lost focus or the app paused.
Android has no orientation lock here and iOS already enables both landscape orientations; the
missing support was primarily layout, not a platform manifest setting.

## Senior UI Designer

- Preserve the black fullscreen canvas and the viewer's existing forced dark theme.
- Reuse `MetoIconDisc`, `AudioControlButton`, `VoiceWaveform` and `AudioSeekBar` / `MetoSlider`.
  No copied Material slider, feature-local card, new glass primitive or asset is introduced.
- Portrait uses a bounded, centered identity/transport stack with shared spacing tokens. Landscape
  uses a smaller artwork/identity pane beside a wider transport pane; large windows cap at 880dp.
- Keep existing voice-primary and audio-orange accents, readable white text, tabular timestamps,
  radial play feedback and draw-phase breathing. Permit two title lines and center metadata.
- Page-only geometry is named; there are no new arbitrary color literals or animation timings.

**Assessment:** Consistent with the existing lit-disc and floating-glass language. Seven Compose
previews cover portrait, landscape, tablet, long titles, preparing, error and large-text states.
Actual previews/screenshots have not been rendered in this sandbox.

## Senior UX Designer

- Choose layout from available content constraints, not a platform orientation flag. A landscape
  phone, tablet and resized desktop/split window get usable panes only when enough width exists.
- Larger system text increases the minimum two-pane width. Narrow/short layouts scroll vertically
  rather than shrinking touch targets or clipping play/seeking/error content.
- Reserve measured sender-bar height and existing measured reply-field height. Respect horizontal
  safe-drawing insets for the player, top bar and reply chrome (landscape cutouts/navigation bars).
- Playback still requires an explicit play/seek. Opening a page no longer eagerly resolves a URL.
  Leaving it or backgrounding cancels pending preparation so a late URL cannot start unwanted sound.
- Preserve paging, chrome toggling, waveform scrubbing, elapsed/duration labels, preparing/error
  states, reply, save/share/delete and existing seek accessibility actions.
- Missing non-voice filenames now fall back to the localized “Audio file”, not “Voice message”.

**Assessment:** Removes the fixed-height failure mode without inventing new player actions. Device
verification remains required for gestures, keyboard overlap, screen-reader order and rotation.

## Senior Compose Multiplatform Developer

- `AudioPage` retains player/lifecycle ownership. `AudioPageContent` is presentation-only and uses
  callbacks for ticking progress/time; the title/artwork layout does not read the playback clock.
- Both adaptive branches use the same player outside their composition. Window resizing within
  the existing composition does not create a second native player. OS Activity recreation may
  recreate the page/player; persistent playback across Activity recreation is not claimed.
- `BoxWithConstraints` drives only structural layout. A scrollable, viewport-filling column centers
  normal content and allows overflow, including 2× text. Portrait content is capped by the shared
  form-width token. Current control sizes remain above the 48dp touch-target minimum.
- Metadata and error text use theme typography. The title is an accessibility heading. Decorative
  artwork has no redundant spoken label; existing play/pause and seek semantics are reused.
- Top/reply safe insets remain sibling-layer chrome over the pager's existing backdrop.
- Previews never construct a native player or resolve media URLs.

**Assessment:** Common Compose APIs only; no Android configuration/orientation API or new dependency.
No frame-time/memory improvement is claimed without profiling.

## Senior Kotlin Developer

- `useWideAudioLayout` is a pure, internal policy with finite-constraint checks, minimum readable
  width, aspect check and font-scale adjustment; four tests cover phones/tablets, boundaries,
  split windows, large text and invalid/transient constraints.
- Two additional native-player-free tests guard preparation cancellation and explicit restart.
- Current page/audio/callback references use `rememberUpdatedState`; the URI effect is page-keyed.
- Background/page-exit preparation cancellation builds on `AudioPlayback.start` ignoring a URI
  whose key is no longer preparing. Native playback, ownership and release APIs are unchanged.
- Files separate lifecycle, presentation, layout policy and previews; the content file stays below
  the project's 300-line guideline. No global scope, new repository or persisted player state.

**Assessment:** Small internal surface and testable policy; Kotlin compilation and common tests
must still be run on a configured build machine.

## Verification performed

- `python3 tools/design-system-reuse-check.py` — passed (no new Material widget imports).
- `git diff --check` — passed.
- Tree-sitter syntax parsing — passed for the four AudioPage production/preview files,
  `MediaViewerScreen`, and the two new test files. This does not resolve Kotlin references.
- Compose resource XML — parsed successfully; new fallback label is resource-backed.
- `./gradlew :feature:chat:impl:jvmTest --no-daemon` — blocked before compilation: no Java/JDK.
  The six new test functions are added, **not reported as executed/passing**.

## Remaining device checks

Build Android/iOS/Desktop, then exercise portrait ↔ landscape while paused, playing and preparing;
short windows and 200% text; left/right cutouts and system navigation; reply keyboard and multiline
reply; swipe between media during URL resolution; background during preparation; waveform/slider
versus pager gestures; TalkBack/VoiceOver and RTL; unknown-duration files and unavailable audio.
Confirm photo/video zoom, rotation, controls and shared chrome remain unaffected. Render the
previews and inspect light/dark app entry into the intentionally dark viewer before release.
