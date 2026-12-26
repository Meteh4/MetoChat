<!--suppress SpellCheckingInspection -->
# Message Motion — What to Add Next

- **Date:** 2026-10-30
- **Scope:** the message list, its bubbles, the composer, the media viewer and the chat's chrome.
- **Status:** P1, P2, P4, P6 and P9 are implemented in this branch (see *What landed*); everything
  else is still a proposal, and each item names the file it would touch.
- **Revision (same day):** P6 was finished as the literal flight — the ghost chip and its overlay
  layer (`ReactionFlights.kt`) replaced the bottom-edge approximation described below.
- **Method:** the chat's existing motion was audited first, then compared against Material 3's
  motion physics, Apple's HIG motion guidance, WCAG 2.2.2 / 2.3.3 and NN/g's frequency test. What
  follows is what survived.

## The honest starting point

This chat already animates more than most: arrivals rise and fade, deletions pop into pebbles,
status ticks swap with a scale, a tombstone crossfades in, reactions pop and re-count, the
composer swaps its send icon, the scroll-to-bottom button scales in, the theme reveals with an
ink wipe, the poll bars grow, the voice button breathes, and long presses press the bubble in.

So the gap is **not** "add animation". Three real gaps:

1. **Continuity between surfaces.** A photo becomes a full-screen viewer by fading in from
   nowhere; a message was sent by appearing at the bottom of the list with no relation to the
   composer it left; a reaction appears on the chip you did not touch. The motion says *what*
   changed but not *where it came from*. The sent half of this is closed below; the photo and the
   reaction are not.
2. **An accessibility gate that did not exist.** `rememberIsReduceMotionEnabled()` was `internal`
   and read only by `ThemeTransition.kt`, so the burst, the arrivals, the typing dots and every pop
   ignored it — a WCAG 2.3.3 / Apple HIG problem waiting for the first vestibular-sensitive user.
   Closed below; the gate is now public and the loudest choreographies honour it.
3. **Attention vocabulary.** There is a scroll-to-bottom button but no unread pill, no divider,
   and no signal that a *jump* to a quoted message landed. The list is calm; it is also silent
   about things the user came to see.

## What landed

| Item | Change | Files |
| --- | --- | --- |
| P1 | `rememberMetoReduceMotion()` and `LocalReduceMotion` are public; the platform read is observed instead of sampled (Android now watches `ANIMATOR_DURATION_SCALE` with a `ContentObserver`, so flipping "Remove animations" while the app is open takes effect without a restart). | `core/designsystem/.../theme/Motion.kt`, `SystemAppearance.*`, `ThemeTransition.kt` |
| P1 | The burst dissolves in place under reduce motion (`burstDissolveAlpha`, one fast effects spec) instead of throwing pieces, droplets and a ring. | `MessageBurst.kt` |
| P1 | A reaction chip fades in instead of popping; a delivery tick crossfades instead of scaling; the starred/edited labels fade instead of widening the meta row. | `ReactionChips.kt`, `BubbleParts.kt` |
| P2 | The typing dots are drawn at rest under reduce motion — the chat's only perpetual animation is now stoppable (WCAG 2.2.2). | `TypingIndicator.kt` |
| P4 | An own message enters from the end edge (12 dp out, 12 dp down, 0.96 → 1, growing from that corner); a peer's enters from the start with no scale. Both mirrored in RTL, both fade-only under reduce motion. | `MessageList.kt`, `MessageArrivals.kt` |
| P6 | A reaction given from the picker is carried to its bubble by a ghost chip that lifts off the tapped emoji, arcs over the message and settles on the slot; the chip then fades in where the ghost stopped. Anything that arrives without a flight grows out of its own bottom edge, 35 ms apart. | `ReactionFlights.kt`, `ReactionChips.kt`, `ReactionEmojiCell.kt` |
| P9 | The jump-to-latest button wears the number of messages that arrived while the reader was away, and the list marks where they start with a "New messages" line drawn from the same anchor; the count rolls over as more arrive, and the button's description says the number aloud. | `ChatScreen.kt`, `MessageList.kt`, `MessageArrivals.kt` |
| — | Rules **R-MOT-8** (the gate) and **R-MOT-9** (directional entrances) added; R-MOT-7 now states its reduced form. | `PROJECT_RULES.md` |

Unit tests pin the dissolve's ends (`theReducedBurstStartsAsTheBubbleAndFadesOut`) and the unread
count's boundaries (`unseenMessageCount`, in `MessageArrivalsTest`). The sandbox has
no Kotlin toolchain and no reachable Gradle distribution, so none of this was compiled here — the
edits are checked by hand (brace balance, imports, symbol references) and the pure curves by the
test that ships with them.

## The four principles the list is built on

| Principle | What it means here | Source |
| --- | --- | --- |
| **Spatial vs effects** | Movement, size and corner radius may overshoot; color and alpha may not. | [M3 motion physics](https://m3.material.io/styles/motion/overview/how-it-works) |
| **Frequency beats beauty** | The more often a moment repeats, the *less* motion it gets. Sends, ticks and typing are the most frequent things in a chat. | [NN/g, *Animation for Attention and Comprehension*](https://www.nngroup.com/articles/animation-usability/), [Apple HIG Motion](https://developer.apple.com/design/human-interface-guidelines/motion) |
| **Motion is optional** | A non-essential movement must be switchable off, and a burst/loop must survive that switch as a fade. | [WCAG 2.3.3](https://www.w3.org/WAI/WCAG22/Understanding/animation-from-interactions.html), [WCAG 2.2.2](https://www.w3.org/WAI/WCAG22/Understanding/pause-stop-hide.html) |
| **Never delay the hand** | Motion runs *beside* the next action, never in front of it: the keyboard opens, the list follows, the send lands while the bubble is still moving. | Apple HIG Motion, Nielsen's 100 ms / 1 s limits |

M3's own transition pages still document the **legacy** easing system and say so; that is another
reason to take durations from `MaterialTheme.motionScheme` (R-MOT-1) rather than copying M3's
500/400/200 ms numbers into new code. Those numbers are ceilings for full-screen changes, not
targets for a chat bubble.

## Tier 1 — Correctness: the motion gate (do this first)

### P1 — A real reduce-motion gate, exposed to features

- **Before:** `internal expect fun rememberIsReduceMotionEnabled()` in
  `core/designsystem/.../theme/SystemAppearance.kt`; consumed only by `ThemeTransition.kt`
  (`hostReduceMotion`). Android read `ANIMATOR_DURATION_SCALE == 0` on every recomposition, iOS
  observed `UIAccessibilityReduceMotionStatusDidChange`, JVM returned a constant.
- **Proposal:** make the read public — `rememberMetoReduceMotion(): Boolean` plus a
  `LocalReduceMotion` local so a screen can branch once at the top — and add a tiny
  `MetoMotion.reduceMotionSafe(spec)` helper that collapses any spec to a ≤120 ms effects fade.
- **Then:** `MessageBurst` pops as a 120 ms dissolve of the bubble instead of 16 spinning
  pebbles; arrivals keep their fade and lose the rise; reaction pops become fades; the typing
  dots stop oscillating and show a static "typing…" (P2).
- **Why:** M3's transition guidance says reduce-motion replaces slide/scale with a light fade and
  turns off shape morph and parallax; WCAG 2.3.3 requires that interaction-triggered motion be
  disable-able; Apple HIG lists the same switch. This is the one item on the list that is a
  defect, not a feature.
- **Where:** `core/designsystem/.../theme/SystemAppearance.*`, `MessageBurst.kt`,
  `MessageList.kt`, `TypingIndicator.kt`, `ReactionChips.kt`.

### P2 — One loop, and it must be able to stop

- **Today:** `TypingIndicator.kt` runs three dots on `infiniteRepeatable` (450 ms tween, 150 ms
  stagger, alpha floor 0.3). It is the only perpetual animation on screen and it never yields.
- **Proposal:** keep it — a typing peer is the legitimate "waiting on someone else" case — but
  (a) stop it under reduce motion, (b) stop it when the chat is not the active destination rather
  than relying on composition lifetime, (c) keep the amplitude at or below the current alpha
  range so it reads as breathing rather than blinking.
- **Why:** WCAG 2.2.2 asks for pause/stop/hide on anything that moves for more than five seconds;
  Apple HIG warns about slow perpetual oscillation (around 0.2 Hz) specifically because it is the
  pattern that triggers vestibular discomfort.
- **Where:** `TypingIndicator.kt`, `MessageList.kt` (the `KEY_TYPING` row).

### P3 — Interruptions retarget, never restart

- **Shipped as a rule:** **R-MOT-10** is in `PROJECT_RULES.md` — an interrupted animation is given
  the new target on the same `Animatable`, never re-created under a new key, and a value that
  changes twice in one frame animates once from where it is. The audit behind it: every one-shot
  entrance in the chat already starts in a `LaunchedEffect` keyed on the *thing*, not on the value
  it animates (`rowAnimation`, the burst, the chip, the tick), and every value that tracks state
  goes through `AnimatedContent` / `AnimatedVisibility`, which retarget by construction. The three
  named risks are therefore covered, and the rule is what keeps the next entrance written that way.
- **Why:** this is what separates "animated" from "smooth". A restart reads as a glitch, and a
  burst that restarts mid-air is worse than no burst.
- **Where:** `PROJECT_RULES.md` §11.4; the code it governs is `MessageList.kt` (`rowAnimation`),
  `bubble/BubbleParts.kt` (status), `bubble/ReactionChips.kt`, `MessageBurst.kt`.

## Tier 2 — Continuity: where things come from

### P4 — A send should look like it left the composer

- **Today:** every arrival rises the same `ArrivalRise` and fades, whichever side it belongs to.
- **Proposal:** give the arrival a direction. Own messages enter from the **end** side and from
  below (12–16 dp, scale 0.96 → 1, `fastSpatialSpec`), because that is where the send button was;
  peer messages enter from the **start** side with the existing rise and no scale. Nothing moves
  more than 16 dp, nothing leaves the viewport.
- **Why:** NN/g's second purpose for animation is *showing continuity between the states of an
  object*; M3 calls the same idea the relationship between start and end state. A uniform rise
  reads as "a row appeared"; a directional entrance reads as "the message you just sent landed".
  It is also the cheapest change here — `rowAnimation` already knows whether it is an arrival.
- **Reduce motion:** fade only, no offset.
- **Where:** `MessageList.kt` (`rowAnimation`), `MessageArrivals.kt` (carries the side).

### P5 — A photo should open *from* its thumbnail

- **Before:** the media viewer faded and scaled in as a whole screen; the thumbnail stayed behind
  and the photo appeared as a different object in a different place.
- **Shipped:** the tile in the bubble and the page in the viewer are **one element**. The shell
  wraps the nav host in a `SharedTransitionLayout` and hands the scope down
  (`LocalMetoSharedTransition`), each entry that wants it provides the pair of scopes Compose
  needs (`LocalMetoSharedElements`), and both sides call `Modifier.metoSharedElement(key)` with
  the *media page key* — the message's client id and the file's position, the same string the
  viewer already uses to find the page it opened at. The bounds morph with `sharedElement`: both
  sides carry the same picture, so only the opened page's content is drawn inside the moving
  bounds — which is also why neither the album's clip nor the list's can cut the photo on its way
  out of them — while the viewer's own black canvas and chrome fade underneath it.
- **And the screens must not move with it.** The first device pass found the real defect: the graph
  was still playing its shared-axis slide, so the bubble's copy of the photo travelled sideways
  while the same photo was flying towards the viewer — two pictures on two paths for one gesture.
  The viewer is now a `HeroDestination`, `Navigator` remembers whether the step it just made was
  one, and the shell gives that step a **crossfade** instead of the slide: the chat stays where it
  is, whole, until the photo lands (the old screen's fade is a one-frame drop at the very end, so it holds its last frame for the whole travel), and the viewer
  fades in over it for exactly as long as the element's own bounds animation runs
  (`HERO_TRAVEL_MILLIS`, 350 ms, shared by both). Every other destination keeps the graph's
  transitions; nothing about this is global.
- **Why:** it is the single strongest expressive win available and the interaction where users
  most expect continuity — the picture they tapped becomes the picture they see. It is also the
  one container transform the app is allowed (R-MOT-13): a hero that happens rarely.
- **Reduce motion / accessibility:** under reduce motion, and anywhere the layout is not provided
  (a preview, a test, a screen on its own), `metoSharedElement` adds nothing and the destinations
  swap exactly as before; the same information arrives without a journey (R-MOT-8).
- **Where:** `shared/…/navigation/RootNavigation.kt` (`SharedTransitionLayout`, the hero step),
  `core/designsystem/…/motion/SharedElements.kt` (the scopes, `metoSharedElement`,
  `HERO_TRAVEL_MILLIS`), `core/navigation/…/HeroDestination.kt` + `Navigator.kt` (which step is a
  hand-over), `ChatEntryProviderInstaller.kt` (the chat and viewer entries), `bubble/ImageAlbum.kt`,
  `media/ZoomablePhoto.kt`, `media/MediaViewerScreen.kt`.
- **Return correction (2026-11-04):** the opening transition above is unchanged. The viewer now
  shares the photo's visible `Fit` rectangle rather than the fullscreen zoom viewport: on return
  the incoming bubble's `Crop` image no longer briefly paints across the whole screen. The bubble
  tile clips its shared-element overlay to the album's own *outer* rounded corners, including when
  the album has multiple photos. A decoded bubble photo does not start a second resolve fade while
  it is the returning shared target; ordinary thumbnail loading keeps its own fade. For both regular
  and predictive back, the chat is drawn fully beneath the viewer from frame one and the viewer
  fades away over the photo's 350 ms travel, instead of remaining opaque and dropping in a single
  frame. Geometry, album shapes and graph transition specs have regression tests; device animation
  has **not** been verified yet.

### P6 — A reaction should come from where it was given

- **Before:** `ReactionChips` popped the chip in from its own center (`popsIn`, `Animatable` scale).
- **Proposal (original):** pass the tapped emoji's root bounds out of `ReactionEmojiPicker` and fly
  the chip from that point to its slot — a miniature container transform.
- **Shipped (1):** the chip grows out of its own **bottom edge** and rises 10 dp onto the row, and a
  set of reactions given together lands 35 ms apart (R-MOT-5). This is now the fallback: it covers
  every reaction that did not come from this device's picker (a peer's, or one given before the
  screen was opened) and every arrival the flight gives up on.
- **Shipped (2), the literal flight:** the two facts that killed the naive version — the picker is
  its own window on Android, and the chips row clips its content — do not kill the effect, they
  only rule out translating *the chip itself*. So the reaction travels as a **ghost chip** drawn in
  an overlay over the list (`ReactionFlightLayer`, the burst layer's mechanism), and the real chip
  waits for it, invisible, then fades in on the same spot:
  - `ReactionEmojiCell` reports its `boundsInWindow()` and, on tap, hands that point to a
    `ReactionFlights` holder (`launch(emoji, from)`).
  - The chip that appears for that emoji `take()`s the newest unclaimed flight for it and reports
    its own centre in window coordinates — the layer's aim point. Chips compose before they are
    drawn, which is why the claim happens in composition and the aim in layout.
  - The layer interpolates the ghost between the two points with a shallow arc
    (`GhostArc = MetoSpacing.xl`), in the layer phase only, and fades it in over the first third of
    the arc — the start of the flight is behind the sheet, and behind the composer.
  - The ghost is the real chip: same `labelMedium` glyph, same `sm`/`xxs` padding, so the handoff
    is a fade, not a jump. Window coordinates (not root) are what makes the picker's window and the
    list's window agree.
  - A flight never blocks a reaction: unclaimed for 400 ms → released and the chip pops in
    normally; the chip itself gives up after 700 ms (`FLIGHT_HOLD_MILLIS`) whatever happens.
- **Reduce motion:** nothing flies and nothing pops — no flight is launched, the chip fades in place
  (R-MOT-8).
- **Where:** `component/ReactionFlights.kt`, `component/bubble/ReactionChips.kt`,
  `component/actions/ReactionEmojiCell.kt`, `component/MessageList.kt`, `ui/ChatScreen.kt`.

### P7 — Cancelling a send should call the message back

- **Before:** a sending message with files could be canceled and the row simply disappeared —
  the same exit as a message that had been deleted, which says the opposite thing.
- **Shipped:** a bubble that leaves while it is still **sending** does not pop: it shrinks into a
  capsule and travels back to the composer's trailing corner, dissolving under the composer. The
  distinction is made where the list already knows what left (`BurstRow.sending`, from
  `MessageStatusUi.Sending`), it is drawn by a layer that is the burst layer's twin (one
  `Animatable` per return, poses read in the draw phase, R-MOT-4), and the endpoint is the
  composer's send button, computed from the layer's own bounds — the composer floats over the
  layer, so the bubble slips under it instead of landing on top of it. A cancel that arrives with
  a screenful of rows leaving at once (the conversation being cleared) keeps the ordinary pop: a
  flight per message would be a swarm, so the return is for the single case it describes.
- **Why:** the model the reader holds is "it has not left yet". Cancelling by deletion says it
  existed and died; cancelling by return says it never went.
- **Reduce motion / accessibility:** the bubble dissolves where it stood over one fast effects
  spec; the row still leaves at the moment it is cancelled (R-MOT-8).
- **Where:** `MessageBurst.kt` (`BurstRow.sending`, `ActiveRecall`, the spawn rule),
  `MessageRecall.kt` (the layer and the flight), `MessageList.kt` (the sending flag and the
  layer), `MessageBurstsTest.kt` (three cases: cancelled, sent, cleared).

### P8 — The quote you tap should be found, not just scrolled to

- **Shipped:** a message the chat **jumped** to no longer just fades a tint in: it pulses twice
  (on, off, on, resting on the second beat — 640 ms by `keyframes`, no loop) and the tint is then
  let go, where the old flat highlight sat for 1.5 s. The pulse is the *jump's* signal and is
  passed down as its own key (`jumpedKey`), so the tint a message wears while its action sheet is
  open is still a quiet fade. The `Animatable` is read in the draw phase, so the row never
  recomposes per frame (R-MOT-4).
- **Why:** after a jump the eye needs a target; a static tint arrives at the same moment as the
  scroll and gets lost in it. Two pulses is the minimum that reads as "here", and capping at two
  keeps it inside WCAG 2.2.2 (not a perpetual blink).
- **Reduce motion / accessibility:** one pulse under reduce motion (320 ms); the tint keeps the
  same `HIGHLIGHT_ALPHA` contrast it always had, so the message is identifiable without the pulse
  at all. Two beats is also the cap — WCAG 2.2.2 has nothing to stop, because nothing loops.
- **Where:** `MessageBubble.kt` (`isJumpedTo`, `JUMP_PULSE_MILLIS`), `MessageList.kt`,
  `ChatScreen.kt` (`HIGHLIGHT_MILLIS`).

## Tier 3 — Attention and progress

### P9 — An unread count, with a number that rolls

- **Before:** `ScrollToBottomButton` scaled in when the list was away from the newest edge; it said
  nothing about how much had arrived, and there was no divider for where reading stopped.
- **Shipped:** the button now wears the count of messages newer than the last row the reader had at
  the bottom — frozen while they are away, following the list while they are at the newest edge, so
  the auto-scroll that follows a new message never leaves a count behind (`unseenMessageCount`,
  pure and tested). The disc grows out of the button's corner and the number rolls upwards as more
  arrive (the same `AnimatedContent` count-roll `ReactionChips` uses), and the button's own
  description becomes "Jump to the latest message, N new messages", so the badge is not read twice.
- **The line in the list:** a hairline rule with "New messages" in the accent colour, drawn between
  the row that was newest when the reader last had the bottom and the rows that arrived after it.
  It turned out not to need a row in the chat's item model: the anchor is UI state
  (`seenNewestKey`, already carried for the badge), so `MessageList` inserts one extra `LazyColumn`
  row at the anchor's index — keyed, its own content type, no `ChatItemUi` and no mapper change. It
  exists only when the anchor is not itself the newest row, so the jump button (which scrolls to
  index 0) still lands on the newest message. A row that is inserted is composed already visible,
  which would push the list by the height of a line, so this one is inserted collapsed and opened on
  the next frame — it folds out of the gap it is about to fill (`expandVertically` over
  `fastSpatialSpec`); at the bottom the anchor catches up, the row leaves, and its neighbours slide
  through `animateItem`. One anchor, two readers of it: the badge counts, the line points.
- **Why:** this is the only place in a chat where grabbing attention is the *point* — the user
  explicitly left the newest edge. Everywhere else motion stays quiet.
- **Reduce motion:** the badge, the rolling number and the line's fold are fades (R-MOT-8).
- **Where:** `ChatScreen.kt` (`ScrollToBottomButton`, `NewMessageBadge`), `MessageList.kt`
  (`NewMessagesDivider`), `MessageArrivals.kt`.

### P10 — Progress that is honest about time

- **Today:** `UploadOverlay` fills a ring with `progress`, and spins while `progress == null`;
  there is no percentage and no failed state of its own.
- **Proposal:** keep the determinate ring, add a percentage once the upload passes ten seconds,
  and give failure a transition rather than a swap — the thumbnail desaturates while the retry
  control scales in. Retry itself presses with `fastSpatialSpec`.
- **Why:** moving, determinate feedback is perceived as faster than a static wait (Harrison, Yeo &
  Hudson, CHI 2010), and NN/g's response-time guidance puts a percentage on anything past ten
  seconds. A spinner on a 40 MB video is a lie about how long it will take.
- **Reduce motion:** the ring still fills (it is information, not decoration); the desaturation
  becomes an instant tint.
- **Where:** `bubble/BubbleParts.kt` (`UploadOverlay`), `MediaDownloads` states.

### P11 — A photo should resolve, not pop

- **Today:** media is drawn when it decodes; there is no blur-up and no crossfade at fixed bounds.
- **Proposal:** hold the bubble's final size from the metadata, then crossfade the decoded image
  over a low-resolution placeholder in ~120 ms (`fastEffectsSpec`), with the bubble's
  `animateContentSize` unchanged.
- **Why:** M3's skeleton-loader guidance is the same idea at a different scale: keep the layout
  stable and let the content arrive into it. It is also the cheapest perceived-quality win in the
  list — every photo in every conversation benefits once.
- **Reduce motion:** the crossfade stays (it is an effects fade); only decorative motion is
  dropped.
- **Where:** the chat's image composable and its decode state.

## Deliberately **not** proposed

The research is as useful for what it rules out:

- **No perpetual decoration in the list** — shimmer on empty rows, ambient gradients, looping
  Lottie. WCAG 2.2.2 cannot be satisfied by a decoration nobody can pause, and NN/g's
  peripheral-motion finding says it will steal attention from the messages.
- **No parallax or tilt on scroll.** It is the classic vestibular trigger and it fights the
  list's own scrolling.
- **No bouncy spring on frequent transitions.** M3 says so explicitly for transitions in common
  use; a send happens dozens of times an hour.
- **No confetti / celebration on ordinary sends.** It stops being a reward at the second message.
- **No motion that gates the next action** — nothing that must finish before the user can type,
  send or scroll (Apple HIG).
- **No per-row entrance on recycle.** Already covered by R-MOT-3; every new idea above must be
  checked against it before it ships.
- **No more than one primary motion per event.** Two things may move, but only one may be the
  thing the eye follows.

## Proposed rules for PROJECT_RULES §11.4

| ID | Rule (draft) |
| --- | --- |
| **R-MOT-8** | App-authored motion reads `rememberMetoReduceMotion()` and degrades to a fade of at most 120 ms. Every one-shot choreography (the burst, an arrival, a pop) has a stated reduce-motion form; a choreography that cannot be expressed as a fade is not shipped. |
| **R-MOT-9** | Entrances start from where the thing came from — the composer edge for an own message, the tapped emoji for a chip, the thumbnail for a viewer — travel no more than 24 dp, and never start outside the viewport. **Shipped** for rows, and for a reaction as a ghost chip that may cross the whole screen (the chip's travel *is* the relationship), with a 400 ms / 700 ms give-up on both halves of the handoff. |
| **R-MOT-10** | An interrupted animation retargets: the same `Animatable` is given the new target, never recreated; a value that changes twice in one frame animates once, from its current position. |
| **R-MOT-11** | Waiting is shown honestly: determinate progress whenever the duration is known, a percentage past ten seconds, and a cancel or retry control. An indeterminate spinner is only for work whose length is genuinely unknown. |
| **R-MOT-12** | At most one looping animation is on screen, it exists only while the app is waiting on someone else (a typing peer), and it stops under reduce motion. |

## Order of work

| # | Item | Effort | Value | Blocked by |
| --- | --- | --- | --- | --- |
| 1 | P1 reduce-motion gate + public API — **done** | S | accessibility defect | — |
| 2 | P2 typing loop obeys the gate — **done** | S | accessibility | P1 |
| 3 | P4 directional arrivals — **done** | S | "feels sent" | P1 |
| 4 | P6 reaction flown from the emoji that was tapped — **done** | M | continuity | — |
| 5 | P9 unread count on the jump button + the "new messages" line — **done** | M | attention | — |
| 6 | P7 cancel flight — **done** | M | continuity | P1, burst layer |
| 7 | P10 upload honesty | M | trust | — |
| 8 | P11 photo resolve | S | every conversation | decode state |
| 9 | P3 retarget rule — **done** (R-MOT-10 + audit) | S | smoothness | — |
| 10 | P8 jump pulse — **done** | S | findability | — |
| 11 | P5 shared-element viewer — **done** | L | the "wow" | nav graph work |
| 12 | P5 follow-up: a hero step crossfades instead of sliding — **done** | S | correctness | P5 |

## How this gets verified

- **Unit:** spec-selection tests (`MetoMotionTest`) asserting reduce-motion maps every choreography
  to an effects fade, and that a retarget keeps the same `Animatable` (mirrors the existing
  `MessageBurstsTest` style: pure math, no emulator).
- **Frame budget:** the existing rule that animated values are read in draw phase (R-MOT-4) is the
  testable part — a debug counter of compositions per gesture, with a ceiling.
- **Manual matrix:** light/dark, reduce-motion on/off, 200 % text, RTL, and a 120 Hz device, for
  each item — the same matrix the burst work used.
- Animated screenshots are not available in this sandbox; previews would need a device.

## Sources

- [M3 — Motion physics system](https://m3.material.io/styles/motion/overview/how-it-works)
- [M3 — Easing and duration](https://m3.material.io/styles/motion/easing-and-duration)
- [M3 — Applying transitions](https://m3.material.io/styles/motion/transitions/applying-transitions)
  (reduce motion → light fade, no bouncy springs in frequent transitions)
- [M3 — Transition patterns](https://m3.material.io/styles/motion/transitions/transition-patterns)
  (container transform for hero moments; M3 notes its transitions still use legacy easing)
- [Apple HIG — Motion](https://developer.apple.com/design/human-interface-guidelines/motion)
- [WCAG 2.2.2 — Pause, Stop, Hide](https://www.w3.org/WAI/WCAG22/Understanding/pause-stop-hide.html)
- [WCAG 2.3.3 — Animation from Interactions](https://www.w3.org/WAI/WCAG22/Understanding/animation-from-interactions.html)
- [NN/g — Animation for Attention and Comprehension](https://www.nngroup.com/articles/animation-usability/)
- Harrison, Yeo & Hudson, *Faster Progress Bars: Manipulating Perceived Duration with Visual
  Augmentations*, CHI 2010.
- [Compose — Shared element transitions](https://developer.android.com/develop/ui/compose/animation/shared-elements)
