<!--suppress SpellCheckingInspection -->
# ADR 0063: Media viewer recovery and page ownership

- **Status:** Proposed — common tests, iOS framework build and physical-device validation required
- **Date:** 2026-11-06

## Problem

The viewer could silently substitute the newest media when the requested item was missing, clear a
reply before it was accepted, or leave a failed media URL permanently unavailable. A photo's loading
and error UI was inside its zoom transform and could disappear when dimensions were unknown. A
neighboring video could resolve its URL before becoming the settled page, and a late URL could start
playback after the app had paused.

## Decision

- Find the requested stable message/file key; after bounded older-message searches show an explicit
  error, retry and back instead of showing an unrelated file. An observation failure before opening
  is an error state, not an indefinite spinner. Later successful observations can still recover.
- Keep reply text by settled page key for the life of the viewer and do not clear it on send; a
  successfully accepted reply closes the viewer. Use that same settled page for the header and
  actions. This is an in-memory viewer draft, not a durable draft across process death.
- An explicit video or audio retry may resolve a previously failed URL. Deduplicate in-flight
  requests and associate cached results with the media source, so a pending local file is not reused
  after its message is confirmed with a different source. Audio retry prepares the URL; the user
  presses play to start it.
- The viewer exposes labelled show/hide-controls accessibility actions on media surfaces; the video
  seek control has a label and ten-percent accessibility actions, alongside its progress semantics.
  This is not a substitute for TalkBack and VoiceOver testing of gestures, focus and announcements.
- Draw photo loading/error/retry outside the zoom transform; treat invalid dimensions as unknown and
  report the already Fit-scaled photo bounds to Telephoto. Until a usable size is available, the
  zoom bounds match the centered-square fallback rather than hiding content. This does not change
  the 2048-pixel image decode limit or claim a device-measured quality/performance result.
- Request a video URL only after its page settles. A player opens or resumes only when the lifecycle
  is resumed and its page is current; a user-paused video does not resume solely because the app
  returned to the foreground. The underlying player also has lifecycle observers, so interaction
  with them must be tested on each platform.
- The full-screen viewer requests dark system-bar contrast as a nested scoped override, independent
  of the root theme-transition controller. On iOS this temporarily changes the app root controllers'
  interface style (not the window's root preference); UIKit's status bar and native descendants may
  inherit it. The current root preference is restored after the last override, including changes
  made while the viewer was open. This uses the existing app-wide window traversal and must be
  checked on iPhone/iPad, native sheets, transitions and multi-scene configurations.
- Active foreground video playback owns a scoped screen-awake lease on Android and iOS. Overlapping
  players share ownership and restore the pre-existing platform flag after the last lease; desktop is
  a no-op. This coordinates these video leases, not independent code that mutates the same flag.
- Player errors offer an explicit retry: the viewer asks the repository for a playable URL again
  and reopens the player even when the returned URL is unchanged. The trim editor reopens its local
  URI directly. For an unsealed remote stream the retry bypasses and invalidates the signed-URL
  cache, serializing per-path sign requests so an older request cannot overwrite the refresh. Local
  and decrypted copies remain preferred. Each source/reopen has its own video surface and frame
  readiness session, including same-URL retries; late callbacks cannot mark a replacement ready.
  Native audio errors and start timeouts are also surfaced in
  the viewer, where retry resolves again and the user then presses play. During a player retry the
  audio controls wait for a newly resolved generation (or a failure) so the old URL cannot be played
  again while signing is in flight; per-page generations survive source replacement and a forced
  retry arriving during an existing resolution is queued once. Player error messages are
  not logged because they can contain signed URLs. Unsupported codecs may continue to fail.
  ComposeMediaPlayer 0.11.4 also logs the full opened URI at debug level on iOS if its global
  internal logging is enabled; that upstream logging is disabled by default and must stay disabled
  or be redacted before being enabled.
- A stalled seek is watched for at most two seconds while paused. Its requested thumb position is
  retained rather than treating a timeout as proof of seek completion; playback resumes sampling the
  player's clock. Rapid new seeks cancel earlier watchdogs. The platform still exposes no reliable
  seek-completion callback here, so late paused seeks require device validation.

## Validation required

Run the viewer ViewModel and geometry tests; build the iOS framework on macOS. On real devices test:
missing/deleted start, observation and older-load failure/retry, reply failure and page-swipe drafts;
offline video/audio/photo retry, a pending local video becoming remote; small and large portrait,
landscape and square photos, absent/invalid metadata, slow or failed load, pinch and rotate; video
URL arriving during backgrounding, user pause vs foreground, rapid page swipes, call interruptions,
VoiceOver, iPad, Android and desktop regressions.

These changes do not establish device-level iOS system-bar contrast, idle-timer behavior, or
accessibility. They do not implement drag-to-close, prove renderer buffer safety, reduce frame-copy
cost, or guarantee that a newly signed URL is accepted by the server. Those require separate
decisions, tests and device profiling (ADR 0062). The viewer draft is not saved across process death.
