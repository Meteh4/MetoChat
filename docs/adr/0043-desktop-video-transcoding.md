<!--suppress SpellCheckingInspection -->

> **Superseded by [ADR 0044](0044-desktop-videos-as-picked.md).** The Desktop no longer uses a local
> `ffmpeg`: a desktop video is sent exactly as it was picked, within the 50 MB limit, with the
> editor, the composer and the refusal saying so before the tap. This document is kept as the record
> of the decision, its alternatives and what it cost — the reason it was reverted is §1 and §5 of
> the superseding ADR.

# ADR 0043 (superseded): Desktop video — a local `ffmpeg` where there is one, and an honest "sent as picked" where there is not

- **Status:** Superseded by [ADR 0044](0044-desktop-videos-as-picked.md)
- **Date:** 2026-10-22
- **Amends:** [ADR 0028](0028-video-tools.md) §3 (Desktop) and its "another desktop video stack" alternative

## Context

[ADR 0028](0028-video-tools.md) gave Android and iOS trimming, muting and compression before a
video is sent, and left the Desktop out on purpose: the JDK has no video toolkit, and a bundled one
was measured in tens of megabytes for a secondary platform. The result on a desktop was a hole in
the product that grew with every phone that records 4K:

- **Nothing could be sent that did not already fit.** The desktop path copies the picked file, so
  the upload limit (50 MB, `MessageLimits.MAX_FILE_BYTES`) applied to the video *as recorded*. A
  minute of 4K (several hundred MB) or a minute of 1080p phone footage (close to a hundred) could
  not be sent at all — and the only thing the sender saw was "Files can be at most 50 MB" after
  picking, with nothing anywhere saying that other platforms would have taken it.
- **What could be sent cost the most it possibly could.** A 45 MB clip was stored as 45 MB in the
  Supabase bucket and downloaded as 45 MB by every recipient, where the same clip on a phone goes
  out at a few MB. Storage and egress are the running cost of this app; the desktop was the one
  platform where every message paid the maximum.
- **The editor was silently narrower than on a phone.** No trim, no mute, no HD, no poster frame,
  no duration — the video tools simply were not there, without a word about why, while the photos
  beside them were fully editable.
- **Bubbles showed a glyph and a file name.** `NoVideoInspector` reads nothing, so a desktop-sent
  video had no length and no thumbnail, also for the people receiving it.

Nothing in the JDK changed. What did change is what a desktop usually *has*: `ffmpeg` is installed on
a large share of Linux machines, on most developer and creator machines, and is one `brew`/`winget`
command away on the others. The cost structure the ADR 0028 decision was protecting — installer size
and CDN egress of the app itself — is unaffected by *using* a binary that is already there.

The user's brief for this task: desktop video transcode — either `ffmpeg`/JavaCV, or a clear
"squeezing is not possible, it goes as it is" experience with a size warning. Reviewed as a video
streaming engineer and as a FinOps engineer, the second option is not an alternative to the first but
its fallback: compression where the machine allows it, truth where it does not.

## Decisions

### 1. The desktop video tools are the machine's own `ffmpeg` and `ffprobe`, never a bundled one

`Ffmpeg` (`core:data`, `jvmMain`) locates the pair once per run:

| Where | How |
| --- | --- |
| `METOCHAT_FFMPEG` / `METOCHAT_FFPROBE` | an explicit path; `off` or `none` keeps the app from using the tools at all |
| `PATH` | the usual lookup, first hit wins |
| `/opt/homebrew/bin`, `/usr/local/bin`, `/usr/bin`, `/opt/local/bin` | where a desktop session started without a shell profile still finds them (macOS especially) |

Both executables must be found — and "found" means **able**, not merely present: the locator keeps
the build only when `ffmpeg -version` reports major **4** or newer (the arguments below use
`stream_side_data`, 2018) and only when the build can write H.264 at all (`-encoders` contains
`libx264`; Fedora's `ffmpeg-free` cannot). A machine with a binary that fails either check is a
machine without the tools, and the app says so with the same words as if none had been installed —
never with "a file couldn't be read". While nothing is found the locator looks again every 30 s, so
installing `ffmpeg` while the app is running is enough; a later find also drops the cached encoder
answer.

Otherwise the app behaves exactly as before (videos as picked) and says so in the log once — naming
**which** of the two is missing, which one was found, the directories that were searched and the two
variables that point at a build, so the line is enough to fix the machine from. When the tools are
there, the log names the binary, its version and whether it can encode. Nothing is downloaded, bundled, patched or kept
up to date, so the installer and the app's own CDN keep their size — the reason ADR 0028 said no. The same locator is the hook a
future *bundled* binary would plug into (drop it next to the app and point the variable at it); that
stays a separate decision with its own size and licensing costs.

Three implementations use the pair:

- `JvmVideoTranscoder` — trimming, muting and reducing (below).
- `JvmVideoInspector` — the facts a bubble needs: picture size, length and a JPEG of an early frame.
  Desktop bubbles gain their thumbnail and duration, also for recipients.
- `JvmVideoToolkit` — the editor's reading of a video: the same facts and ten frames for the trim
  strip, one short `ffmpeg` run per frame that seeks before it reads, so a long video costs a
  keyframe jump rather than a decode from its start.

With the pair in place the whole of ADR 0028 works on a desktop: the video tools in the preview, the
trim screen with its strip, HD, mute, the size estimate, the poster tiles and the progress on the
bubble (`onProgress` is fed by ffmpeg's own report).

### 2. "Can this device reduce a video?" is a domain fact, asked once

`VideoCompressor` (`core:domain`) carries the one bit the two halves of the app need to agree on.
`VideoTranscoder` *is* a `VideoCompressor` (the platform's answer is the same instance), and
`DataModule` binds it — not the three platform modules — so Android, iOS and Desktop cannot drift
apart. `CompressVideoUseCase` exposes it with the limit that follows from it:

| `isSupported` | A picked video may be | What the editor says |
| --- | --- | --- |
| `true` | `MAX_VIDEO_SOURCE_BYTES` (2 GB), reduced to fit the upload limit | the tools, and the estimate of what will be sent |
| `false` | `MAX_FILE_BYTES` (50 MB), sent as it is | "Sent as picked, 34 MB", and a warning over the limit |

`ChatViewModel` asks `compressVideo.maxSourceBytes` instead of inferring the limit from
`previewVideo.isSupported` — the editor's ability to *read* a video is not the ability to *write* one.

### 3. The command lines, and why each argument is there

| Goal | Flags |
| --- | --- |
| Seek, then read | `-ss <start>` **before** `-i` (a long video is not decoded from its beginning) |
| Keep a part | `-t <kept>` from the end minus the start |
| The picture as recorded | `-c:v copy` — no quality lost, no time spent; the cut lands on the keyframe before the start |
| The level's picture | `-vf scale=w='if(gt(iw,ih),-2,min(iw,720))':h='…'` — the short side, never enlarged, even sides, and **orientation-safe**: ffmpeg turns the frames as recorded before a filter sees them, so a portrait video is not squashed |
| The level's rate | `-b:v`/`-maxrate` at `VideoCompressionPolicy.bitrate` with `-bufsize` at twice it, `libx264 -preset` (`veryfast`, or `ultrafast` above 5 minutes / 500 MB — the rate is capped anyway and a laptop should not encode a 4K clip for ten minutes) `-pix_fmt yuv420p` (what every player reads) |
| The sound | `-map 0:a:0?` and `-c:a aac -b:a 128k`; muted leaves the audio track out entirely (`-an`), it is not silenced |
| Privacy | `-map_metadata -1`, `-map_chapters -1` — the recording time, camera and **location** of the original do not travel |
| The colour of the picture | the same strip removes the colour tags, so `-color_primaries`/`-color_trc`/`-colorspace` are written back from what `ffprobe` read, or a player guesses (and guesses Rec.601 for HD) |
| An HDR picture | never re-encoded: `pix_fmt`/`color_transfer` say 10-bit or PQ/HLG, so the streams are copied at the source's size and rate. The tools have no tone map, and a washed-out picture is worse than a large one |
| The right stream | `-map 0:v:0` everywhere (a cover art first in the file must not receive the scale filter); `-an` when muted, `-map 0:a:0?` otherwise |
| Streaming | `-movflags +faststart` — the index first, so playback can start while downloading |
| The size it is shown at | `-show_entries stream=width,height:stream_side_data=rotation:stream_tags=rotate` — a phone records landscape and stores the frame turned, so a quarter turn swaps the reported sides |
| Progress | `-progress pipe:1 -nostats`, read from `out_time_us` against the kept length |
| Never the wrong file | `-y`, and the caller deletes a partial output on failure |

Three guards keep it from failing where it can succeed, and from failing *quietly* where it cannot:
at most two preparations and two encodes run at once (`Semaphore(2)` in `MessagePreparer` and in
`JvmVideoTranscoder`); free space on the output's volume is compared with the expected size before an
encode starts (`InsufficientSpaceException` → `MessageError.StorageFull`); and an H.264-less build or
an HDR source reports `EncoderUnavailableException`, which the sender turns into "this device cannot
reduce videos" rather than a generic failure.

Two fallbacks keep it from failing where it can succeed: a stream copy that MP4 cannot hold (VP9,
Opus, an MPEG-TS container) is retried re-encoded **at the source's own size and quality**
(`-crf 20`, even sides), not at the level's — a video that needed no reduction must not be forced
into one; and a cancelled message destroys its process — the pipes are read on threads of their
own, the coroutine waits for them through a channel and a deferred, and `finally` kills the child —
so withdrawing a send stops the encode instead of leaving a core busy.

The estimate of ADR 0028 is now honest on the desktop too: the standard level is written at the
standard rate, not at whatever the encoder felt like.

### 4. Where nothing can be reduced, the app says so before the send, not after

Four places, all fed by the same fact, so a sender can never be surprised after tapping send:

1. **The editor's line** (`VideoSendNotice`, under the video, above the strip): "Sent as picked,
   34 MB. This device cannot reduce videos." — quiet glass while it fits; the error color, the error
   glyph and a polite live region when it does not ("Too large to send: 412 MB, and this device
   cannot reduce videos (limit 50 MB)"). The same line warns when a device *can* reduce a video but
   even the reduction does not fit (a two-hour clip), which the trim screen only says inside itself.
2. **The pick**, before anything is staged: an over-limit video on such a device fails with
   `MessageError.VideoTooLargeAsPicked`, whose words name the cause and the way out ("This video is
   over 50 MB and this device cannot reduce videos. Pick a smaller one or send it from another
   device") instead of "Files can be at most 50 MB".
3. **The composer's tile**: a video that was not read shows its size under its name — on a desktop
   without `ffmpeg` that is the one fact that decides whether the send will work.
4. **The composer's Send button**: while a staged video is known to be unsendable
   (`ChatUiState.hasUnsendableVideo`, computed from the same notice), Send is disabled and
   `chat_composer_video_too_large` sits under the files in the error color with a polite live
   region — the tap is refused before it happens, not after an upload attempt.
5. **The preparer**, as the last line of defence: a video over the limit that reaches it without an
   encoder fails with the same error, not a generic one; a reduction that came out too large says so
   with the limit (`FileTooLarge`), and a full disk says `StorageFull`.

Nothing is warned about while the video is still being read: a device that can reduce says nothing
until its probe has answered, so the line never appears and disappears a second later.

The video tools themselves stay hidden where they cannot work (`canEditVideos`), exactly as ADR 0028
decided — hiding is right, hiding *silently* was not.

## Alternatives considered

- **Bundling `ffmpeg` (or wrapping it) in the installer** — rejected: tens of megabytes on every
  download of a secondary platform, a binary per operating system and architecture to build, sign,
  notarize and keep patched for CVEs, and an LGPL/GPL question that depends on the build. The
  machine's own binary costs nothing to ship and nothing to update.
- **JavaCV / `bytedeco`** — rejected: several hundred megabytes of native artifacts to get what one
  process call gives, with the same licensing question and a JNI surface to keep alive. It buys
  nothing here that `ffmpeg` on `PATH` does not.
- **JavaFX media** — rejected: it decodes and plays, it does not encode a new file.
- **Server-side transcode** (upload the original, let an Edge Function reduce it) — rejected: it
  moves the storage and egress cost to the exact place the app is paying for it, requires the
  original to be uploaded first (the thing that does not fit), and puts users' videos through a
  server they did not ask for.
- **Only the "cannot reduce" UX** (no `ffmpeg` at all) — rejected as the whole answer: the honest
  line is the fallback, not the ceiling. Compression is what makes a desktop message cost what a
  phone message costs.
- **Always re-encode on the desktop** — rejected for the same reason ADR 0028 rejects it everywhere:
  re-encoding a video already within its level makes it no better and doubles the time.

## Consequences

- `core:domain` gains `media/video/VideoCompressor` and `media/usecase/CompressVideoUseCase`; the
  source limit of a picked video now follows from what the device can do, not from whether it can
  read a video.
- `core:data` (`jvmMain`) gains `Ffmpeg` (locator, process runner, probe), `FfmpegCommands` (the
  argument lists and the three readings of them), `JvmVideoTranscoder`, `JvmVideoInspector` and
  `JvmVideoToolkit`; `DataModule` binds `VideoCompressor` to the platform's `VideoTranscoder`;
  `core:data`'s JVM module binds the three implementations instead of the `No*` ones.
- `core:model` gains `MessageError.VideoTooLargeAsPicked` and `MessageError.StorageFull`;
  `MessagePreparer` gained a two-permit semaphore, a disk-space check and a one-shot retry at the
  level before any refusal.
- `feature:chat:impl` gains `ChatUiState.canCompressVideos`, `VideoSendNotice` (state, sizes,
  judgement), `VideoSendNoticeLine` with previews, the line in the media editor's bottom bar, the
  size on an unread video's tile, and its own words for a refused video.
- No new dependency, no new asset, no new version to pin.
- `METOCHAT_FFMPEG` / `METOCHAT_FFPROBE` are the supported way to point the app at a specific build
  (and `off`/`none` the way to see the as-picked experience on a machine that has one).
- **Known limits.** A copy-trim starts at the keyframe before the chosen moment (a re-encode cuts
  exactly); a machine with `ffmpeg` but without `ffprobe` counts as having neither; the tools are
  not configurable inside the app — the locator re-checks every 30 s while nothing is found, but a
  settings row and a "locate `ffmpeg`" flow are a later, separate decision; a bundled binary
  remains a future option behind the same locator.
- **Audit.** The flawlessness audit (formerly `docs/reviews/2026-10-22-desktop-video-transcoding-analysis.md`, removed in the 2026-12-27 cleanup) walked
  this decision a second time and closed its findings in code, tests and docs: capability detection,
  the retry before a refusal, the right words at send time, HDR and colour, concurrency and the disk,
  the composer's gate, the preset, and the CI job that runs the JVM suites.
- **What CI must confirm** (this environment has no JDK, no Gradle and no reachable Maven, so nothing
  here was compiled or run): that the modules compile; that `FfmpegCommandsTest` (19),
  `FfmpegProcessTest` (10), `FfmpegIntegrationTest` (2, skipped without the tools),
  `CompressVideoUseCaseTest`, `VideoSendNoticeTest` (8) and the two chat suites pass; and that
  `.github/workflows/video-tools.yml` is green with a real `ffmpeg` installed — a trim, a mute, a
  reduction and a copy of a non-MP4 source each producing a playable MP4.
