# ADR 0044: Desktop videos are sent as picked — one limit, said out loud

**Status:** Accepted (2026-10-22) · **Supersedes:** [ADR 0043](0043-desktop-video-transcoding.md)

## Context

ADR 0028 put the video tools (trim, mute, quality level) on Android and iOS and left the Desktop
out, because the JDK has no video toolkit. [ADR 0043](0043-desktop-video-transcoding.md) closed that
gap by shelling out to the machine's own `ffmpeg`/`ffprobe`: nothing bundled, discovered at run
time, with an honest "sent as picked" experience where the tools were missing.

It worked, and it cost more than it was worth:

- **It needs something installed.** A fresh Mac or Windows machine has no `ffmpeg`; the Desktop
  therefore starts in the as-picked state, and the first thing a user sees about video on that
  platform is a document explaining Homebrew. The feature is only real for people who already have
  the tools — and those are the people who least need the app to compress for them.
- **"Found" is not "can encode".** A distro build without `libx264` (Fedora's `ffmpeg-free`), a
  build older than 4.0 and an HDR source each needed their own detection, their own refusal and
  their own words — three states the user cannot act on without a terminal.
- **It is a child process with the user's privileges.** Cancellation, stderr draining, disk space,
  concurrency and exit codes all became this app's problem, and each was a finding of its own in the
  audit (the review and audit documents are in the history of the commits that introduced and
  removed the code).
- **It doubled the surface of a secondary platform.** Five JVM files, three test suites and a CI job
  for one feature on one platform — to save bytes the sender can already save by picking a smaller
  video or trimming it in another app.

The sender's real problem is not "my video is 100 MB". It is "the app took 100 MB and then failed
after the upload started". That is a limit problem, and it can be answered at the pick, without a
single external dependency.

## Decision

### 1. The Desktop has no video tools, and says so instead of acquiring some

`VideoTranscoder`, `VideoInspector` and `VideoToolkit` stay the platform seams (Android: Media3,
iOS: AVFoundation); the Desktop binds the `No*` implementations. Nothing is bundled, nothing is
installed, nothing is discovered, and a Desktop video is **never rewritten**: it leaves the device
exactly as it was picked.

The one fact the rest of the app reads is still `VideoCompressor.isSupported` — `false` on the
Desktop — so the editor, the composer and the sender limits cannot disagree about what this device
can do.

### 2. One limit, checked where the file is picked

The upload limit is `MessageLimits.MAX_FILE_BYTES` (50 MB, mirrored by the Storage bucket). Where a
device can reduce a video it may pick up to `MAX_VIDEO_SOURCE_BYTES` (2 GB) and shrink it later
(ADR 0028); where it cannot, **the picked file must already fit**. `CompressVideoUseCase.maxSourceBytes`
is that rule and the pick path (`ChatViewModel.attach`) applies it before anything is staged, so an
over-limit video on the Desktop never becomes a message that fails halfway.

### 3. The editor hides what cannot work

`canEditVideos` and `canCompressVideos` are `false` on the Desktop: no trim strip, no HD button, no
mute, no frames to read. In their place the media editor shows one line above the strip —
"Sent as picked, 34 MB. This device cannot trim or reduce videos." — quiet while it fits, in the
error colour with the error glyph when it does not ("Too large to send: 412 MB, and this device
cannot make a video smaller (limit 50 MB)"). The line is a polite live region, so it is announced
when a staged video changes.

A video whose file size is unknown (the composer's tile before a read) shows its size under its
name: on a device that cannot reduce it, that size is the whole decision.

### 4. Before the send, not after

Three places, one fact, so the tap is never the moment of surprise:

1. **The editor's line** (above).
2. **The composer**: while a staged video is known to be unsendable (`ChatUiState.hasUnsendableVideo`,
   computed from the same `videoSendNotice`), Send is disabled and
   `chat_composer_video_too_large` sits under the files, in the error colour, as a polite live
   region.
3. **The pick and the preparer**: an over-limit video is refused with
   `MessageError.VideoTooLargeAsPicked`, whose words name the cause and the way out ("This video is
   over 50 MB, the most one message can carry, and this device cannot make it smaller. Pick a
   smaller video or send it from a phone.") — never the generic "Files can be at most 50 MB".

Nothing is said while a video is still being read: a warning raised on an incomplete fact would be
withdrawn a second later.

### 5. What this costs, stated plainly

- **No thumbnails, no durations, no trim on the Desktop.** Bubbles show the file's name and size;
  the media editor shows the player and the line. That is the state ADR 0028 shipped and it is the
  state this decision keeps — deliberately, rather than as an accident.
- **Desktop videos are not compressed.** A 45 MB clip is uploaded as 45 MB, and a 55 MB one is
  refused rather than shrunk. The bytes are the sender's choice (pick a smaller video) instead of
  the app's silent one.
- **The 2 GB ceiling no longer applies on the Desktop**, because there is nothing to reduce the file
  afterwards: 50 MB is the ceiling there.

## Consequences

- `core:data` (`jvmMain`) loses `Ffmpeg`, `FfmpegCommands`, `JvmVideoTranscoder`,
  `JvmVideoInspector` and `JvmVideoToolkit`; `PlatformDataModule.jvm.kt` binds `NoVideoTranscoder`,
  `NoVideoInspector` and `NoVideoToolkit` again.
- `MessageError.StorageFull` and the two exceptions that only the encoder threw
  (`EncoderUnavailableException`, `InsufficientSpaceException`) are removed with it — an error
  state nothing can reach is a lie in the type system.
- The HDR fact (`VideoDetails.isHdr`, `VideoPreview.isHdr`) goes too: it existed only to stop the
  encoder from flattening a picture there is no encoder for.
- What stays, because it is right on every platform: the `VideoCompressor` fact and its
  `CompressVideoUseCase`, `VideoCompressionPolicy` and its estimate, `VideoSendNotice`,
  `MessageError.VideoTooLargeAsPicked`, `ChatUiState.hasUnsendableVideo` and the composer's gate,
  the composer tile's size, and the two-permit bound on video preparation.
- No new dependency, no new asset, no new version, no CI job, and no documentation that begins with
  "first install".
- [ADR 0028](0028-video-tools.md) stands for the phones; its Desktop paragraph is superseded here.
- **Known limit, accepted:** a Desktop user who wants a 4K clip sent must trim or compress it
  elsewhere first. The app says so before the tap instead of pretending otherwise, which is the
  whole point of this decision.
