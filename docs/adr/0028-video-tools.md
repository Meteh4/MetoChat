<!--suppress SpellCheckingInspection -->
# ADR 0028: Video tools — trimming, muting and compressing videos before they are sent

- **Status:** Accepted
- **Date:** 2026-10-15

## Context

The media editor ([ADR 0024](0024-media-editor.md)) previewed, ordered and captioned videos but
did not touch them: a video went out as recorded. That failed in two ways. Nothing over the
50 MB file limit (the Supabase free plan's, `MessageLimits.MAX_FILE_BYTES`) could be sent at
all — a minute of 4K is several hundred megabytes, a minute of 1080p phone footage close to a
hundred — and even a sendable video cost its recipient the whole download. And there was no way
to send the ten seconds that mattered of a two-minute clip, or to leave the sound out.

The user's brief: the video tools left out of ADR 0024, as the messengers people compare the app
with have them, evaluated as a team. They include trimming with a strip of frames and handles, muting, an HD
choice, the length, and about how large the video will be. Compression works as WhatsApp's does
(standard quality by default, HD on request), with the work done when the message is sent, not in the
editor. Drawing, text and stickers burned into video, and cropping or turning it, were set aside
for a later phase.

## Decisions

### 1. The edits are data in the draft; the data layer applies them when the message is sent

A video's edits are `VideoEdits` (`core:model`): a trim range in milliseconds of the picked
video, `muted`, and the `MediaQuality` level (`ImageQuality` renamed, as the HD choice now covers
videos). The editor keeps them on the staged file (`StagedAttachmentUi.videoEdits` and
`quality`), `buildDrafts` puts them in `MessageDraft.Video.edits`, and nothing is rendered on the
device until `MessagePreparer` prepares the message. Done in the trim screen is instant, and the
preview shows the kept part through the player's window (decision 5). The cost is paid once, in
the background, with progress on the bubble (`OutgoingMessageStatus.Preparing`), the way photos
are compressed. The picked video stays as it was, so the trim can be moved again at any time
before sending.

### 2. One policy says what a quality level means

`VideoCompressionPolicy` (`core:domain`) is the single place for the levels: Standard is a short
side of 720 px at 2.5 Mbit/s, High 1080 px at 6 Mbit/s (`MessageLimits`). A video is re-encoded
only when its picture is larger than the level's short side or its rate clearly above the level's
(a quarter over). A video already within its level is never re-encoded — re-encoding makes no
video better — so a plain trim or mute copies the streams where the platform can, and an unedited
small video is sent as it is. The same policy estimates the outgoing size, so what the editor shows
("about 3.4 MB") is what the preparer will do.

### 3. A platform transcoder behind an interface, with Desktop sending videos as picked

`VideoTranscoder` (`core:data`) writes the video as it is sent, always MP4 with H.264 and AAC,
which every player of the app reads:

- **Android** — Media3 **Transformer** (`media3-transformer`, `media3-effect`; the same Media3
  version the ComposeMediaPlayer Android player pulls in): a `ClippingConfiguration` for the
  trim, `removeAudio` for the mute, `Presentation.createForShortSide` and a requested encoder
  bit rate for the level, HDR tone-mapped to SDR on API 29+. The Transformer lives on the main
  looper: it is built, started, polled for progress and canceled there. Without picture changes
  an H.264 source is transmuxed, not re-encoded.
- **iOS** — an `AVAssetExportSession` over an `AVMutableComposition` holding the kept range of
  the video track and, unless muted, of the audio track. A trim or mute alone uses the
  passthrough preset (an edit list makes a mid-keyframe start play from the exact frame). A
  re-encode sets a video composition that turns the frames as recorded and scales them to the
  level's short side, with the highest-quality preset — which chooses the bit rate for the size,
  so iOS sizes are the estimate's rougher case. An `AVAssetWriter` pipeline with an exact bit rate
  is the known follow-up if sizes matter more.
- **Desktop** — the JDK has no video toolkit (as for thumbnails): `NoVideoTranscoder`, videos go
  out as picked within the file limit, and the editor shows no video tools there
  (`ChatUiState.canEditVideos` from `PreviewVideoUseCase.isSupported`). **[ADR 0043](0043-desktop-video-transcoding.md)
  briefly amended this** with a local `ffmpeg`, and **[ADR 0044](0044-desktop-videos-as-picked.md)
  superseded both**: the Desktop installs nothing and bundles nothing, a picked video must fit the
  file limit at the pick, and the editor, the composer and the refusal say so before the tap.

A picked video may be as large as 2 GB (`MAX_VIDEO_SOURCE_BYTES`) where videos are compressed;
what is uploaded must fit the file limit, checked on the output. A device whose encoder refuses a
video still sends the original when nothing was cut and it fits.

### 4. A `VideoToolkit` reads the video for the editor, through the view model

The editor needs what only the platform knows: the video's length and picture size, and frames
for the trim strip. `VideoToolkit` (`core:domain`, implemented in `core:data` with
`MediaMetadataRetriever` and `AVAssetImageGenerator`, keyframes only so a strip of ten is quick)
is read by `PreviewVideoUseCase`; the view model reads every staged video once when it is
attached (`LoadVideoPreview` for a missing one) and keeps the result as `VideoPreviewUi` in the
state, dropped with the file. Ten small JPEG frames per video serve the trim strip, and the first
frame of the kept part is the poster of the video's tiles in the strip and above the composer,
which showed a glyph on a dark tile until now. Frames are state, not a UI-side loader: the UI
dispatches, the view model owns (PROJECT_RULES §5.2).

### 5. The player's window: the preview plays the kept part

`VideoPlayback` ([ADR 0027](0027-live-video-scrubbing.md)) gains a `window` — the kept part in
milliseconds. Playing past its end starts it over from its start (a trim preview loops), playing
from before it goes to its start (a freshly opened video starts at the beginning), `play` from
outside it starts at its start, and the `shown` values map the seek bar and its captions onto
the window, so `VideoControls` needs no knowledge of trims. The seek back is an owner of its own
(`Looping`): the clock reads outside the window until the seek lands inside it, so the frames in
between can never move the bar — the Pending rule of ADR 0027 would hand the bar to the clock
that is still running past the end. `VideoPage` takes the window and a `muted` flag (the player's
volume), the editor's pages pass them from the staged edits, and the trim screen passes the trim
in progress.

### 6. The trim screen

A mode of the media editor like a photo's tools: the video over black, the glass chrome — cancel,
title, undo, redo, start over (`MetoIcons.Undo`, `MetoIcons.Redo`, `MetoIcons.History`) — and the
card with tenth-of-a-second times (`MediaFormatter.preciseDuration`) either side of the kept length
and its estimated size, the trim strip, a line of help and Done. While the video duration is
loading, the screen shows `MetoLoadingIndicator`. The strip (`VideoTrimStrip`) is built on
`MetoRangeSlider` (`core:designsystem`, [ADR 0026](0026-meto-slider.md)): its `trackContent` holds
the row of frames edge to edge (`MetoShimmer` while frames load, then `VideoFrame` cells separated
by subtle 1dp filmstrip dividers). The cut parts are dimmed outside the kept range, and the kept part is
framed inside a liquid-glass bracket (`glassFill(litContent = true)`) lit from behind by dual radial
and linear beams, with start and end handles that swell into `MetoPressLens` when held and a
spring-driven playhead. Above the strip, a floating glass loupe (`TrimTimeBubble`,
`MetoGlassSurface`) tracks the active handle, playhead or panned window with tenth-of-a-second
timestamps. A handle drags the trim's bound (`VideoTrimState`: never closer than a second,
`MIN_VIDEO_DURATION`, or the whole of a shorter video) and pauses the video on the frame under
it through the live scrub of ADR 0027, so the cut is made by eye. A long press inside a trimmed
window slides the whole range together while preserving its duration; the kept part scrubs and
seeks; releasing commits the snapshot to the undo/redo stack; and reaching a bound is a haptic. A size
over the file limit animates the strip's light, the readout and the help to the error color, fires
an error haptic once, and disables Done until the selection fits: keep less, or send in standard
quality. Back asks before changes are thrown away. The preview's top bar holds the one-tap video
tools — HD, sound, trim — and their toasts say about how large the video will be.

## Alternatives considered

- **Rendering in the editor on Done** (as photos) — rejected: a re-encode takes seconds to
  minutes; the editor would wait on it, and every reopen would start from a re-encoded copy.
- **Compressing only when the file is over the limit** — rejected: the recipients' downloads and
  the storage are the cost on every send, and the messengers people compare with compress always.
- **Another desktop video stack** (bundled ffmpeg, JavaFX media) — rejected: tens of megabytes for a
  secondary platform, a binary per OS and architecture to build, sign and keep patched. [ADR 0043](0043-desktop-video-transcoding.md)
  tried the middle road — the machine's *own* `ffmpeg`, nothing bundled — and
  [ADR 0044](0044-desktop-videos-as-picked.md) closed it: it needs something installed, "found" is
  not "can encode", and the sender's real problem (a failed upload after the tap) is answered by a
  limit checked at the pick.
- **Burned-in drawing, text, stickers, crop and rotation on video** — deferred: a video
  composition on every platform; a later phase if wanted.
- **Frames loaded by the UI with a platform loader** — rejected: the view model owns data, and the
  posters are needed where the editor is not open (the composer's tiles).

## Consequences

- `core:model` gains `VideoEdits`, `MediaQuality` (was `ImageQuality`) and
  `OutgoingMessageStatus.Preparing`; `MessageDraft.Video` carries `edits`.
- `core:domain` gains `media/video/` (`VideoToolkit`, `VideoPreview`, `VideoCompressionPolicy`),
  `PreviewVideoUseCase`, the video limits in `MessageLimits`, and the validator accepts picked
  videos up to the source limit and refuses trims under a second.
- `core:data` gains `VideoTranscoder` with Android (Media3 Transformer) and iOS (AVFoundation)
  implementations, `VideoToolkit` implementations, the shared `AndroidVideoReader`, and the
  preparer's transcoding step with progress. Android adds `media3-transformer`, `media3-effect`, and
  `media3-common` at the player's Media3 version.
- `feature:chat:impl` gains `VideoEditsUi`, `VideoPreviewUi`, `VideoFrameUi`, the view model's
  previews, the `SetVideoEdits` and `LoadVideoPreview` actions, and the trim screen
  (`VideoTrimScreen`, `VideoTrimChrome`, `VideoTrimStrip`, `VideoTrimState`). It also adds the video tools in
  the preview's top bar, posters and kept lengths on the video tiles, and `VideoPlayback`'s window;
  `core:designsystem` adds three icons (`ContentCut`, `VolumeOff`, `VolumeUp`).
- A video message's bubble shows the transcoding progress (`uploadProgress` covers both phases).
