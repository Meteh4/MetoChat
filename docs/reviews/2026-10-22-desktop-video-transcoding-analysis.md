<!--suppress SpellCheckingInspection -->
# Desktop video transcode — flawlessness audit

**Date:** 2026-10-22 · **Branch:** `arena/6d26481e-metochat` · **Companion:** [the four-lens
review](2026-10-22-desktop-video-transcoding-review.md), [ADR 0043](../adr/0043-desktop-video-transcoding.md),
[ADR 0028](../adr/0028-video-tools.md).

**Method.** A second, adversarial pass over every file the feature touches, asked as an analyst
rather than as a builder: *what would make this claim false?* Each finding below is a path through
the code that the happy-path review never walked — a binary that exists but cannot encode, metadata
ffprobe could not read, a copy that is still too large, a second video sent at the same time, a
machine that runs out of disk, a video read a second after the editor showed its size, a colour
space that is not 8-bit 4:2:0. Every claim carries `file:line`; nothing here is a green-build claim.

**Caveat, stated once and meant throughout.** This sandbox has **no JDK, no Gradle distribution, no
reachable Maven and no `ffmpeg`**. Nothing was compiled, no test was **run** — the counts below are
`grep -c @Test` counts, not results. §5 gives the exact commands and fixtures for the machine that
has them. The repository had no `.github/` directory when this pass started; C-06 added the one job
this feature needs, and the first run of it is part of the same gate.

---

## 1. Judgement

The feature answers the brief and the four lenses approved it. What a second pass found was not
"more polish" but **nineteen concrete failure modes**, and the branch now answers eighteen of them
with code, tests or docs; the exceptions are named where they occur (C-14's settings row, C-03's
fixture-level acceptance, C-15's two remaining seams). The three a user would have hit on a real
machine — the wrong explanation at send time (C-04), a binary that exists but cannot encode (C-05),
and a video that could have been reduced and was refused instead (C-03) — are closed.

What remains is not design work: it is **one command that has not run yet** (`§5.1`, V1/V2 on a
machine with a JDK). Nothing in this document is a green-build claim.

"Flawless" here is not "no bugs". It is eight invariants that can be attacked one by one:

| # | Invariant |
| --- | --- |
| **I1** | Every video that leaves the device was reduced where reduction was possible, **or** the sender was told before the send what is going out and why it cannot be smaller. |
| **I2** | No state ends in silence: pick, tile, editor and send say the same thing, from the same fact. |
| **I3** | The number the editor promises is the number that is uploaded, or the difference is explained. |
| **I4** | Nothing the app writes can outlive the message: files, child processes and failures included. |
| **I5** | A video the app accepts is never lost or corrupted: if no playable MP4 can be produced, the sender is told, and an untouched original within the limit still goes. |
| **I6** | Nothing is bundled, and nothing breaks when the binary is missing, too old, or built without an encoder. |
| **I7** | A desktop message costs what a phone message costs — bytes at rest and bytes of egress per recipient. |
| **I8** | The desktop gives up no privacy to gain the tools: metadata stripped, no new permission, no surprise upload of the original. |

The verdict in §8 is **conditional on the compile gate only**, and the condition is one command on a machine with a JDK.

---

## 2. Requirement traceability

### The brief

| # | Requirement | Status | Evidence |
| --- | --- | --- | --- |
| R1 | Desktop videos are transcoded, not sent raw | ✅ where `ffmpeg`+`ffprobe` exist | `JvmVideoTranscoder`, `PlatformDataModule.jvm.kt:50` |
| R2 | No bundle, no JNI, no licence question | ✅ | `Ffmpeg.kt:86-121`; no `libs.versions.toml` entry |
| R3 | Where nothing can be reduced, the app says so | ✅ | `VideoSendNotice` (`AsPicked`), composer tile detail |
| R4 | A size warning before the send | ✅ | `AsPickedTooLarge`, `TooLarge` |
| R5 | The refusal explains itself | ✅ at pick time and at send time (C-04 closed) | `pickedVideo`, `transcodeInto`, `MessageError` |
| R6 | The limits follow from what the device can do | ✅ | `CompressVideoUseCase.maxSourceBytes` |
| R7 | Android/iOS behaviour unchanged | ✅ | `VideoTranscoder : VideoCompressor`, both report `true` |
| R8 | Four perspectives evaluated | ✅ | companion review §4–§7 |

### ADR 0043, decision by decision

| Decision | Held? | Where it could break |
| --- | --- | --- |
| §1 locator, three implementations, nothing bundled | ✅ | §C-05: "found" ≠ "can encode" |
| §2 one domain fact, one limit | ✅ | — |
| §3 the command lines and their reasons | ✅ | C-07, C-12, C-17 closed; the colour tags are re-stated, the bit rate has one source, the frame maps its stream |
| §4 four places the "cannot reduce" fact is surfaced | ✅ | plus a fifth (while reading, C-09) and an action (Send is held, C-13) |

### Repository rules (PROJECT_RULES)

| Rule | Status |
| --- | --- |
| English identifiers, KDoc, strings, ADR, docs (R-LANG) | ✅ |
| `libs.versions.toml` is the only version source; no new dependency | ✅ (nothing added) |
| `commonMain` stays KMP (no JVM type leaks) | ✅ (`Ffmpeg*` in `jvmMain` only) |
| Koin wiring for every new collaborator | ✅ (`VideoCompressor` in `dataModule`) |
| `CancellationException` never swallowed (§13) | ✅ after C-02 (was violated in three readers) |
| No hard-coded dispatchers (§13) | ✅ after C-11 |
| No `println`, no PII in logs (§13) | ✅ (paths only) |
| Feedback for every action (§11.7) | ✅ after C-13 |
| `spotlessCheck`/`detekt` clean (§15/§16) | ⚠️ tasks do not exist in this build (recorded before in the device-sessions review); style was checked by reading |
| CI (§16.3) | ⚠️ only the video-tools job exists (`.github/workflows/video-tools.yml`); the full pipeline of §16.3 is still repo-level work |

---

## 3. Findings from this pass

Legend: **✅ closed in this branch** · **◻ open** · severity is what it costs if left. Everything below is closed except C-14's settings row and two tests, each named in place and in §8.

### ✅ C-01 · A failed encode explained itself as "exit code 1" *(fixed)*

`FfmpegCommands` runs with `-v error` (`FfmpegCommands.kt:75`), so the *only* line explaining a
graceful failure is the last one on stderr — and `readTail` kept the **first** 8 KB and stopped
appending, then dropped the rest silently. With a long warning-free run, the user's error string
was "exit code 1". `FfmpegResult.reason` even takes the **last** non-empty line, so the reader and
the reader's consumer disagreed. Now the tail is kept (`delete(0, length - MAX)`), which is the part
`reason` reads.

### ✅ C-02 · `runCatching` swallowed cancellation in three JVM readers *(fixed)*

`JvmVideoInspector.inspect`, `JvmVideoToolkit.preview` and `Ffmpeg.probe` wrapped suspending work in
`runCatching`, which catches `CancellationException` and turns a withdrawn send into a logged
failure — against `PROJECT_RULES` §13 ("`CancellationException` MUST never be swallowed; use
`suspendRunCatching`"). All three call sites now use `core:common`'s `suspendRunCatching`. Verified: no
`runCatching` remains in the JVM media package except the ones that cannot swallow a cancellation:
the pure-JSON one in `parseProbe`, where there is nothing to cancel, and the two on the reader
threads of `runFfmpegProcess`, which are plain threads with no coroutine context to cancel.

### ✅ C-03 · A video the policy declines to re-encode is never rescued *(P1, user-visible)*

**Closed.** `sendableVideo` keeps the two facts apart — `reducible` (tools present and the picture is not HDR) and `reductionWanted` (over the limit, or above the level, or the picture must be re-wrapped) — and `transcodeInto` reads the size that came out. A copy that is still over `MAX_FILE_BYTES` triggers **one** retry with `reduced = true`; a picked file over the limit whose facts were unknown is re-encoded at the draft's level before anything is refused. The untouched-original fallback now happens only when `edits.isIdentity` and the file fits (`MessagePreparer.kt`, `sendableVideo`/`transcodeInto`/`pickedVideo`). The fixture-level acceptance still needs a fake `VideoTranscoder` behind `MessagePreparer`; that one test is the remaining line in §8.

`sendableVideo` decides once (`MessagePreparer.kt:327-334`):

```
reencode = needsReencoding(shortSide, bitsPerSecond, quality)   // false when facts are unknown
if (!isSupported || (!reencode && edits.isIdentity)) → pickedVideo(...)   // copy, no reduction
```

`needsReencoding` returns **false when it knows nothing** ("unknown facts count as within the
level", deliberately). So one failed `ffprobe` — an unusual container, a truncated file, a parser
gap — turns a 300 MB video into `pickedVideo`, which then throws
`FileTooLarge`/`VideoTooLargeAsPicked` (`:363-372`) even though a Level re-encode would have made it
~19 MB. The same shape exists for a **copy that is still over the limit**: `-c copy` keeps the size,
so a trim of a 60 MB clip can come out at 55 MB and fail at `:349-352` although a re-encode fits.

*Why it matters:* this is the exact failure the task set out to remove — "desktop videos go out raw
or not at all" — reached by a different door.

*Remediation (small, contained):* in `sendableVideo`, after a copy that is over `MAX_FILE_BYTES`, or
when the picked file is over the limit and `reencode == false`, retry **once** with `reencode = true`
at the draft's quality before failing. Acceptance: a synthetically corrupted `ffprobe` (or a fixture
whose probe returns `{}`) still produces a ≤ 50 MB MP4; a fixture that fails both attempts still
fails with the current error.

### ✅ C-04 · At send time the refusal contradicts the editor *(P1, user-visible)*

**Closed.** The words now follow what happened, not what is bound: `MessageError.FileTooLarge` means a reduction was produced and is still over the limit, `VideoTooLargeAsPicked(MAX_FILE_BYTES)` means this machine could not reduce it at all (no H.264, an HDR picture, a copy that came out too large with nothing to shrink), `StorageFull` means the disk said no. `pickedVideo(..., reducible)` chooses between the last two; `transcodeInto` maps `InsufficientSpaceException` and `EncoderUnavailableException` into them.

`pickedVideo` chooses its words from `videoTranscoder.isSupported` (`:365-371`): with a compressor
bound it says "Files can be at most 50 MB" and discards the "cannot reduce" explanation. That is
right when nothing was attempted, and wrong in every case where a reduction **was** attempted and
failed (C-03, C-05): the editor promised a reduction, the send failed, and the words blame the file
size. The fact that decides the wording is not "is a transcoder bound" but "**was this video reduced,
and could this device have reduced it**".

*Remediation:* carry the attempt into the error — e.g. `MessageError.FileTooLarge` when a reduction
succeeded but the result is still too large (honest: the file really is large), and
`VideoTooLargeAsPicked` when the platform could not reduce it at all. Acceptance: a test that fakes
a failing transcoder on a 60 MB video asserts the "cannot reduce" wording.

### ✅ C-05 · Capability is detected as presence, not as ability *(P1, real machines)*

**Closed.** `Ffmpeg.canEncode()` asks the binary itself (`-encoders` contains `libx264`) once, and `FfmpegVersion.major` enforces `MINIMUM_MAJOR = 4` at locator time, so an old build is "not found" rather than a failed first probe. `JvmVideoTranscoder` refuses a `Level`/`Original` encode it cannot make with `EncoderUnavailableException`, which the sender turns into "cannot be reduced on this device" (C-04). The wrapper-script pass of §5.3 remains a manual check by nature.

`Ffmpeg.isAvailable` is `ffmpeg != null && ffprobe != null` (`Ffmpeg.kt:46`). Three real
environments break that assumption:

1. **A build without `libx264`** — Fedora ships `ffmpeg-free` without it (the LGPL build). Every
   `Level`/`Original` encode then fails with `Unknown encoder 'libx264'`, which surfaces as
   "A file couldn't be read" (C-04) on an action the editor offered.
2. **An old `ffmpeg`** — `-progress` is a decade old, but `stream_side_data` in `ffprobe`'s
   `-show_entries` needs ≥ 4.0 (2018): anything older fails on the *first* run, including a plain probe.
3. **A build without `libvpx`/`opus`/`mp3`** — irrelevant to writing, relevant to copying *into*
   MP4, which the `Original` retry already handles.

*Remediation:* probe once, at locator time, and split the answer into **two** facts:
`canRemux` (binaries + MP4 muxer) and `canEncode` (`-h encoder=libx264` exits 0). The editor offers
trim/mute where `canRemux` and quality where `canEncode`; `CompressVideoUseCase.isSupported` becomes
`canEncode` for the limit, because only an encode can shrink a file. Acceptance: a wrapper script
named `ffmpeg` that refuses `libx264` makes the app say "this device cannot reduce videos" instead of
failing a send.

### ✅ C-06 · There is no CI, and the ffmpeg path has no automated coverage *(P1, process)*

**Closed.** `.github/workflows/video-tools.yml` installs `ffmpeg`, runs `:core:data:jvmTest`, `:core:domain:jvmTest` and `:feature:chat:impl:jvmTest`, and prints the binary and its `libx264` line first so a `ffmpeg-free` image cannot fail silently. Three new suites cover the seam: `FfmpegCommandsTest` (19 cases, no tools needed), `FfmpegProcessTest` (10 cases — exit codes, the stderr tail, `-progress` lines, cancellation killing the child, `off`/`none`, `.exe`, version parsing; `/bin/sh` stands in for ffmpeg) and `FfmpegIntegrationTest` (a `lavfi` source read, trimmed, muted, reduced and framed for real, skipped where the tools are absent).

`PROJECT_RULES` §16.3 describes a GitHub Actions pipeline; the repository has no `.github/`
directory, and steps 1 and 3 name tasks (`spotlessCheck`, `detekt`, `koverVerify`) that this build
does not apply — a fact already recorded in the device-sessions review. Consequence for this
feature: `FfmpegCommandsTest` is in `jvmTest`, an executor that no job runs, and
`Ffmpeg`/`JvmVideo*` — the half of ADR 0043 that can actually break — has **zero** coverage: no test
executes a process, reads argv, or checks an exit code.

The source set exists and needs nothing new (`src/jvmTest` is the JVM target's default), so the
tests are writable today — but no job runs them and nothing in the repository says to.

*Remediation (in order of value):*
1. The command in the docs and in the PR checklist (`./gradlew :core:data:jvmTest`).
2. A process-level test that does not need `ffmpeg`: run `/bin/sh -c 'echo out_time_us=500000; exit 0'`
   through a `Ffmpeg` seam and assert progress, exit code, stderr tail and cancellation (kill).
3. An integration test gated on `Ffmpeg.isAvailable`, with fixtures generated by `ffmpeg -f lavfi`
   (§5.2), asserting the properties rather than the bytes.
4. Repo-level: the workflow from §16.3, with `:core:data:jvmTest` in it.

### ✅ C-07 · HDR and 10-bit sources are flattened without a word *(P1, quality)*

**Closed.** `ffprobe` now carries `pix_fmt`, `color_transfer`, `color_primaries` and `color_space`; `ProbedVideo.isHdr` reads them, `VideoDetails`/`VideoPreview`/`VideoPreviewUi` pass the fact to the editor, and an HDR source is **copied, never encoded** (`reducible = isSupported && !source.isHdr`) with its colour tags re-stated after `-map_metadata -1`. The editor's estimate stops promising a reduction for it (`estimateSentBytes(..., allowsReencoding = preview?.isHdr != true)`). Tone mapping is a deliberate non-goal: it needs `libzimg`, and a washed-out picture is worse than a large one.

`-pix_fmt yuv420p` (`FfmpegCommands.kt:139/156`) converts a 10-bit HDR source (HLG/PQ, BT.2020) to
8-bit 4:2:0 **without a tone map**, and `-map_metadata -1` (`:167`) also removes the colour
primaries/transfer/space tags, so the player is told nothing about what it has. The result is a
washed-out or crushed picture — a video that "went through the tools" and looks worse than the phone
path. The `Original` retry does not help: it uses the same pixel format.

*Remediation:* ask `ffprobe` for `pix_fmt`, `color_transfer` and `color_primaries`; when the source
is 10-bit or HDR, either tone-map (`zscale` + `tonemap`, which needs a build with `libzimg`) or fall
back to `-c copy` at the source size with the level's audio, and say so. Acceptance: a 10-bit HLG
fixture is either tone-mapped or copied unchanged — never silently flattened.

### ✅ C-08 · Two transcodes at once, and no disk-space guard *(P1, robustness)*

**Closed.** `MessagePreparer` holds `Semaphore(MAX_CONCURRENT_PREPARATIONS = 2)` over the whole preparation and `JvmVideoTranscoder` holds its own `Semaphore(MAX_CONCURRENT_ENCODES = 2)` around the encode, both with `withPermit`. Before an encode, `ensureRoom()` compares the expected output size with `usableSpace` on the output's volume and raises `InsufficientSpaceException`, which the sender reports as `MessageError.StorageFull` (`chat_error_storage_full`).

`OfflineFirstMessageRepository` bounds uploads (`uploadPermits`) but nothing bounds preparation: two
queued videos (a chat with two quick sends, or a retry) run two `ffmpeg` processes on the same
machine, each holding a core and writing hundreds of megabytes. And no path checks free space before
starting: with a 2 GB source, `MessageLimits.MAX_VIDEO_SOURCE_BYTES`, the outbox needs up to ~2× that
(original copy + output), and running out surfaces as `FileUnreadable` or `Unknown` — the sender is
told the file is unreadable when the disk is full. `MessageError` has no `StorageFull`
(`MessageError.kt`).

*Remediation:* a `Semaphore(2)` (injected) around `transcode`, and a `usableSpace` check before
starting with a dedicated error whose words say "not enough space"; both are small and both are
testable without a video.

### ✅ C-09 · The notice flickers while the video is being read *(P2, user-visible)*

**Closed.** `videoSendNotice` returns `null` while `canCompressVideos && preview?.isLoading == true`: a device that can read the file says nothing until the read answers, and only a device that cannot reduce it falls back to the picked size at once. Two cases in `VideoSendNoticeTest` pin both halves.

`estimatedSentBytes` needs the duration (`MediaEditorScreen.kt:283-294`), and a staged video's
preview starts as `isLoading = true` with no facts. Until the read finishes, `videoSendNotice` falls
back to `attachment.file.sizeBytes` (`VideoSendNotice.kt:80-86`) — so a 60 MB 1080p clip shows
**"Too large to send"** for about a second and then swaps to silence once the estimate (≈ 19 MB) is
known: an alarm raised and withdrawn, the one thing a warning must never do.

*Remediation:* a third, transient state — while `preview?.isLoading == true` there is no judgement
(no line, or "Reading the video…"), and the warning appears only once a fact exists. Acceptance: a
unit test with `VideoPreviewUi(key, isLoading = true)` and a 60 MB file asserts `null`.

### ✅ C-10 · The trim hint contradicts the level already selected *(P2, copy)*

**Closed.** `chat_media_editor_trim_too_large` now reads "Too large to send: keep less of the video." — an instruction that does not repeat the level the sender already picked.

`chat_media_editor_trim_too_large` (`strings.xml:580`) says "…keep less of the video, **or send it in
standard quality**", while `Standard` is the default quality and the button in the top bar already
is the only other level. On the default path the app advises the state it is already in.

*Remediation:* quality-neutral words ("keep less of the video"), or two strings chosen by the
current level (HD gets the "standard quality" advice, standard does not).

### ✅ C-11 · `Dispatchers.IO` is hard-coded inside `Ffmpeg.runProcess` *(P2, rules)*

**Closed.** `runFfmpegProcess` and the locator's `probeText` spawn on the caller's dispatcher and every caller sits in an injected IO context (`JvmVideoTranscoder`, `JvmVideoInspector`, `JvmVideoToolkit`); no `Dispatchers.*` remains in the JVM media package.

`Ffmpeg.kt:161` — `withContext(Dispatchers.IO)`. `PROJECT_RULES` §13: "Dispatchers MUST NOT be
hard-coded; a `DispatcherProvider` is injected via Koin". The three classes that call it *do* inject
`ioDispatcher`; the object underneath does not, so the dispatcher is untestable at the seam that
matters (a test cannot run the process on a test dispatcher or a single thread to prove ordering).
`JvmAudioInspector` and `JvmVoiceRecorder` share the same precedent, so this is a local pattern the
rule forbids, not a new invention — but the new code is the third instance.

*Remediation:* `runProcess(command, dispatcher, onStdoutLine)` and pass the injected dispatcher down;
`Ffmpeg` becomes a class (or gains a `dispatcher` parameter on `runFfmpeg`/`runFfprobe`/`probe`).

### ✅ C-12 · The audio bit rate exists twice *(P2, drift)*

**Closed.** `VideoCompressionPolicy.AUDIO_BITRATE` is `public const val 128_000L` and `FfmpegCommands.audioArguments()` derives `128k` from it; the duplicated string is gone and the test asserts the derived value.

`VideoCompressionPolicy.AUDIO_BITRATE = 128_000L` (the estimator) and
`FfmpegCommands.AUDIO_BITRATE = "128k"` (the encoder) are independent constants. They agree today;
the day one changes, the estimate silently lies — which is the property ADR 0028 §"the estimate is a
promise" exists to protect.

*Remediation:* derive the argument from the policy (`"${VideoCompressionPolicy.AUDIO_BITRATE / 1000}k"`).

### ✅ C-13 · An over-limit "as picked" video has nothing to act on *(P2, product)*

**Closed.** `ChatUiState.hasUnsendableVideo` is computed from the same `videoSendNotice` the tile uses, `canSendFromComposer(..., hasUnsendableVideo)` refuses the tap, and `ChatComposer` shows `chat_composer_video_too_large` under the staged files in the error colour with `LiveRegionMode.Polite`. Covered by `ChatViewModelTest` (a picked over-limit video sets the flag) and by the pure `canSendFromComposer` table in `OfflineMessageActionsUiStateTest`.

In the composer, the tile shows the size and the editor shows the warning, but **Send stays
enabled** and the only offered action is Remove; the honest words ("pick a smaller one or send it
from another device") arrive only after the tap, as an error. Worst case the editor page is not the
current page, so the line is not even visible (the notice describes the **shown** page only,
`MediaEditorPreview.kt:131`).

*Remediation:* disable Send while any staged attachment is known to be over the limit, with the
reason on the button's disabled state (and/or a one-line banner above the composer). Acceptance: a
test on the state (not the composable) that reports `canSend = false` and why.

### ✅ C-14 · No settings surface, and detection happens once per process *(P2 — closed in part)*

**Closed in part, deliberately.** The half that needed no new surface is done: detection is no longer once per process — while nothing is found, the locator looks again every 30 s (`MISS_RETRY_NANOS`), and a binary found on a later look resets the cached `libx264` answer, so installing `ffmpeg` while the app runs makes videos reducible without a restart. The half that needs a product decision — a Desktop settings row ("Video tools: /usr/bin/ffmpeg · 1.2 s per minute · Re-detect") writing `METOCHAT_FFMPEG`/`METOCHAT_FFPROBE` — is written down in §8 rather than half-built: it belongs to the settings surface, not to this feature's diff.

`Ffmpeg.tools` is a `by lazy` over the environment (`Ffmpeg.kt:32`): a user who installs `ffmpeg`
while the app runs sees nothing change, and a user whose binary is elsewhere has only an environment
variable — no file picker, no "locate", no "why are my video tools missing". ADR 0043 lists this as
a known limit; for "flawless" it is the difference between a documented workaround and a product.

*Remediation:* a row in Desktop settings — "Video tools: found at /usr/bin/ffmpeg · not found ·
Re-detect" — writing the same two variables. Out of scope for this task, but it is the item that
turns C-05 and C-14 from traps into states.

### ✅ C-15 · Untested seams *(P2, tests)*

**Closed except two seams.** Pure tests now cover the locator's directory order, `off`/`none`, the `.exe` names and the version parser (`FfmpegProcessTest`), the loading notice and the HDR estimate (`VideoSendNoticeTest`), and the composer gate (`OfflineMessageActionsUiStateTest`). Two deliberately remain: the copy → `Original` retry needs a fake `Ffmpeg` (it is an `object` — inverting it is a separate refactor), and the bubble's `Preparing` progress needs a fake preparer in the repository test; both are listed in §8.

| Seam | Why it matters | Test that would close it |
| --- | --- | --- |
| `Ffmpeg.locate` | `off`/`none`, an env path that is not executable, PATH vs the fixed directories, `.exe` on Windows | pure function over (env, path, dirs) — no I/O |
| copy → `Original` retry | the one recovery path in the transcoder | fake `Ffmpeg.runFfmpeg` returning a failure first |
| `estimatedSentBytes` | the number the editor promises | `VideoCompressionPolicy`-driven table test |
| notice while reading | C-09 | `VideoPreviewUi(isLoading = true)` |
| `Preparing` progress | the bubble's progress bar during a 3-minute encode | repository test with a fake preparer reporting 0.5 |

### ✅ C-16 · The docs stop at "use ffmpeg" *(P2, docs)*

**Closed.** `README.md` §3 and ADR 0043 now state the minimum version (4.0), the `libx264` requirement, what a build without it does (as-picked, never an error), where to get one per OS (`brew`, `apt`, `winget Gyan.FFmpeg`), the two environment variables, and what to expect in time (a 3-minute 1080p clip in tens of seconds, ten minutes of 4K in minutes, `ultrafast` above 5 minutes or 500 MB).

`README` names the variables and the ADR; neither states the **minimum version**, the need for
`libx264`, where to get a build per OS (`brew install ffmpeg`, `winget install Gyan.FFmpeg`,
`apt install ffmpeg`), or what to expect in **time** (a 3-minute 1080p clip ≈ 20–60 s on a laptop;
10 minutes of 4K is minutes). Support will meet all four.

### ✅ C-17 · Frame extraction assumes a plain video stream *(P3)*

**Closed.** `FfmpegCommands.frame` maps `0:v:0` and passes `-an`, so a cover-art-first MP4 or an audio-first container cannot make `-vf scale` land on the wrong stream; `FfmpegCommandsTest` asserts both arguments.

`FfmpegCommands.frame` (`:178-190`) maps no stream explicitly and does not pass `-an`. An input whose
first stream is a cover art (an MP4 with an attached picture) or an audio-first container makes
`-vf scale` apply to the wrong stream or fail; the editor then shows a strip of nothing while the
transcode would have worked.

*Remediation:* `-map 0:v:0` and `-an`, plus a test.

### ✅ C-18 · `-preset veryfast` on 4K is a visible cost *(P3, performance)*

**Closed.** `presetFor(durationMillis, sourceBytes)` returns `ultrafast` above 5 minutes or 500 MB and `veryfast` otherwise, and `JvmVideoTranscoder` passes the verdict into both `transcode(...)` calls (including the retry); the level's bit rate already caps the output, so the faster preset costs bytes, not quality targets.

A 10-minute 4K source at `veryfast` is several minutes of all-core CPU on a laptop — during which
the machine is loud and the app competes for the encode. `ultrafast` is typically 2–3× faster for ~10 % more
bytes at these bit rates (the rate is capped at the level anyway).

*Remediation:* choose by duration/size (`> 5 min` or `> 500 MB` → `ultrafast`), or expose it in the
same settings row as C-14.

### ✅ C-19 · The locator can pick a binary nobody expects *(P3, security hygiene)*

**Closed, with the precedence kept.** `PATH` is still searched before the fixed directories — a developer's own build should win over the system one — but the choice is no longer silent: the locator logs the absolute path, the version line and the `libx264` answer once, and `Ffmpeg.executable`/`Ffmpeg.version` expose them for the settings row of §8.

`PATH` is searched before the fixed directories (`Ffmpeg.kt:106-113`), so the first `ffmpeg` on a
user's `PATH` wins — including one in a project-local `bin/` on a machine with a polluted `PATH`.
Nothing is written by the child (the output path is explicit), so this is hygiene rather than a
vulnerability, but the log line should say **which** binary and **which version** was chosen, and
the fixed, root-owned directories could be preferred first.

---

## 4. The checklist — what must be true for this to be flawless

Legend: **✅ done in this branch** · **◻ open** · severity if left undone.

### A. Correctness (I1, I3, I5)

- ✅ **(P1)** The reduction decision is one policy (`VideoCompressionPolicy`) read by the editor's
  estimate and the transcoder alike.
- ✅ **(P1)** A copy that MP4 cannot hold falls back to an encode at the source's own size (F-06).
- ✅ **(P1)** A failed transcode of an untouched video within the limit still sends the original —
  and only then (`pickedVideo`).
- ✅ **(P1)** The output size is checked against the limit, and a partial file is deleted.
- ✅ **(P1)** A quarter-turn video reports the size it is shown at (F-15).
- ✅ **(P1)** A video the policy would not re-encode is retried once at the level before failing —
  C-03. Fixture-level evidence still pending (§8).
- ✅ **(P1)** The send-time refusal names the right cause — C-04 (`FileTooLarge` vs
  `VideoTooLargeAsPicked` vs `StorageFull`).
- ✅ **(P2)** The audio bit rate has one source — C-12.

### B. Behaviour the user can see (I1, I2)

- ✅ **(P1)** "Sent as picked, 34 MB" before the send, once per shown video.
- ✅ **(P1)** A warning over the limit, in the error colour, with a polite live region.
- ✅ **(P1)** A refused pick names the cause and the two ways out.
- ✅ **(P1)** The composer tile carries the size for a video that could not be read.
- ✅ **(P1)** With the tools present the editor is the phone's editor: HD, mute, trim, estimate.
- ✅ **(P2)** No false alarm while the video is being read — C-09, two cases in
  `VideoSendNoticeTest`.
- ✅ **(P2)** Send cannot be tapped for a message that is known to be too large — C-13, with the
  reason on screen and a polite live region.
- ✅ **(P3)** The trim hint does not recommend the level already chosen — C-10.

### C. Concurrency, lifecycle and resources (I4)

- ✅ **(P1)** Cancelling a send kills the child process (F-13): the blocking reads moved off the
  coroutine onto threads joined through a channel/deferred, so no internal `Job` opt-in is needed —
  asserted by `FfmpegProcessTest.aCancelledSendTakesItsProcessWithIt`.
- ✅ **(P1)** The error text crosses threads through an `AtomicReference` (F-14), asserted by
  `theEndOfALongComplaintSurvivesAndTheBeginningDoesNot`.
- ✅ **(P1)** The child's stderr is drained on its own thread; a full pipe cannot deadlock it.
- ✅ **(P1)** The scratch directory of a discarded message is deleted.
- ✅ **(P1)** Cancellation is rethrown everywhere in the JVM media package — C-02.
- ✅ **(P1)** At most two encodes at once, and free space is checked first — C-08.
- ✅ **(P2)** The process runs on the caller's (injected) dispatcher — C-11.

### D. Platform reality (I6)

- ✅ **(P1)** Nothing is bundled; a missing pair is a normal state with its own words.
- ✅ **(P1)** A `METOCHAT_FFMPEG` that names a non-executable is refused, with a log line.
- ✅ **(P1)** The fixed directories cover a macOS app launched without a shell profile.
- ✅ **(P1)** "Found" is not "can encode": `libx264` and a minimum version are checked — C-05.
- ⚠️ **(P2)** Re-detection without a restart is done (30 s while nothing is found); pointing at a
  binary without the environment needs the settings row — C-14, §8.
- ✅ **(P3)** The chosen binary and its version are logged — C-19.

### E. Rules conformance

- ✅ **(P1)** English everywhere; no new dependency or version.
- ✅ **(P1)** One fact, one binding (`VideoCompressor` in `dataModule`), no platform drift.
- ✅ **(P1)** `commonMain` compiles without a JVM type; `jvmMain` holds the tools.
- ✅ **(P1)** `suspendRunCatching` — C-02.
- ✅ **(P2)** No hard-coded dispatcher — C-11.
- ⚠️ **(P2)** `spotlessCheck`/`detekt` do not exist in this build (repo-level, recorded before).
  Style was checked by reading: XML parses, braces balance, imports ordered.

### F. Tests (the evidence that A–D hold)

- ✅ **(P1)** `FfmpegCommandsTest` — **19** cases over the command lines, the probe reading (colour,
  rotation, HDR), the progress reading, the presets, frame times and trimming.
- ✅ **(P1)** `FfmpegProcessTest` — **10** cases: exit code and reason, the stderr tail, stdout with
  and without a line reader, cancellation killing the child, a missing executable, the locator's
  order, `off`/`none`, `.exe`, the version parser.
- ✅ **(P1)** `FfmpegIntegrationTest` — **2** `ffmpeg`-gated cases (read → trim → mute → reduce →
  frame; a non-video refused), skipped where the tools are absent.
- ✅ **(P1)** `CompressVideoUseCaseTest`; `VideoSendNoticeTest` now **8** cases; `ChatViewModelTest`
  (the flag follows the staged video); `OfflineMessageActionsUiStateTest` (the composer gate).
- ✅ **(P1)** `./gradlew :core:data:jvmTest` is documented and runs in `.github/workflows/video-tools.yml`
  — C-06.
- ✅ **(P2)** The locator matrix, `off`/`none`, `.exe`, the version parser, the loading notice and the
  HDR estimate are tested — C-15.
- ⚠️ **(P2)** Two seams remain untested by construction: the copy → `Original` retry (needs a fake
  `Ffmpeg`, which is an `object`) and the bubble's `Preparing` progress (needs a fake preparer in
  the repository test). Named in §8.

### G. Cost and docs (I7, I8)

- ✅ **(P1)** Nothing is re-encoded that is already within its level.
- ✅ **(P1)** Metadata, chapters and the recording location are stripped on every path.
- ✅ **(P1)** `+faststart`: a recipient plays while downloading.
- ✅ **(P1)** The installer and the app's own CDN are unchanged.
- ✅ **(P1)** HDR/10-bit is not silently flattened — C-07: copied, colour tags re-stated, and the
  editor stops promising a reduction.
- ✅ **(P2)** Minimum version, `libx264`, install commands and expected times are documented — C-16.
- ✅ **(P3)** The encode preset does not turn a laptop into a heater for ten minutes — C-18.

---

## 5. Verification plan (for the machine that has a toolchain)

### 5.1 The commands, in the order that finds the most first

```bash
./gradlew :core:model:compileKotlinJvm :core:domain:compileKotlinJvm \
          :core:data:compileKotlinJvm :feature:chat:impl:compileKotlinJvm   # V1: compile
./gradlew :core:domain:jvmTest :core:data:jvmTest :feature:chat:impl:jvmTest  # V2: unit + command lines
./gradlew :desktopApp:run                                                # V3: a real send
```

`:core:data:jvmTest` is the executor for `FfmpegCommandsTest` (19), `FfmpegProcessTest` (10) and
`FfmpegIntegrationTest` (2, skipped without a local `ffmpeg`); it also runs in
`.github/workflows/video-tools.yml` together with `:core:domain:jvmTest` and
`:feature:chat:impl:jvmTest` (C-06). **None of the three has been run here** — the counts are
`grep -c @Test`.

The static hazards this pass could not compile away, to look at on the first build: the `-vf`
expression reaching `ProcessBuilder` intact; `MetoGlassSurface(tint = …)` over `errorContainer`;
`StringBuilder.append(char[], int, int)` / `delete(int, int)` bounds in `readTail`;
`VideoSendNotice`'s extension `estimatedSentBytes` resolving across `attachment/editor`;
`ChatUiState.canCompressVideos` present at both `ChatViewModel` builders and in every
`ChatUiState(...)` literal in `ChatScreenPreviews`.

### 5.2 Fixtures, generated, never committed

```bash
ffmpeg -f lavfi -i testsrc2=size=1920x1080:rate=30 -f lavfi -i sine=f=440 -t 4 \
       -c:v libx264 -pix_fmt yuv420p -c:a aac landscape.mp4           # 1080p, the level above Standard
ffmpeg -display_rotation 90 -i landscape.mp4 -c copy portrait.mp4     # a phone video: stored turned
ffmpeg -i landscape.mp4 -c:v libvpx-vp9 -c:a libopus clip.webm        # MP4 cannot hold it → Original
ffmpeg -f lavfi -i testsrc2=size=640x480 -t 2 -c:v libx264 silent.mp4 # no audio stream at all
ffmpeg -f lavfi -i testsrc2=size=1920x1080 -t 1 -c:v libx264 -pix_fmt yuv420p10le hdr.mp4  # 10-bit
printf 'not a video' > broken.mp4                                    # ffprobe fails → C-03
```

`FfmpegIntegrationTest` now generates its own `lavfi` source and asserts the read (1920×1080, not
HDR, a length), a trim to 700 ms copied without an encoder, a reduction whose short side is within
the Standard level, and a JPEG frame with the right first two bytes — plus a text file that is
refused rather than crashed on. Assertions still worth adding on the first machine with a JDK:
duration within ±200 ms of the kept part; no audio stream when muted and one when not;
`location`/`creation_time` gone; the copy path's first frame within one GOP of the requested start;
the 10-bit fixture copied rather than flattened.

### 5.3 The two manual passes

| Pass | How | What it must show |
| --- | --- | --- |
| As-picked | `METOCHAT_FFMPEG=off` on a machine **with** ffmpeg | tools hidden, "Sent as picked, 34 MB", a > 50 MB video refused at pick with its own words, a small video within the limit still sendable |
| Capability | a wrapper script named `ffmpeg` that fails on `libx264` (C-05) | "this device cannot reduce videos", not "A file couldn't be read" |

---

## 6. Cost register (unchanged by this pass, restated so it is not lost)

| Scenario | Before | After (tools present) | After (no tools) |
| --- | --- | --- | --- |
| 1080p minute (~100 MB) | refused | ≈ 19 MB at Standard | refused, with the reason |
| 4K minute (~400 MB) | refused | ≈ 19 MB | refused, with the reason |
| 45 MB clip within its level | 45 MB stored + per-recipient egress | 45 MB (no re-encode) | 45 MB |
| Same clip trimmed to 10 s | impossible | ≈ 3.4 MB | ≈ 7 MB (copy) |
| Installer / app CDN | — | unchanged | unchanged |
| Per 1 000 videos | ≤ 50 GB | 3.4–19 GB | ≤ 50 GB, and only for files that already fit |

The one line worth adding: a desktop without `ffmpeg` costs the app **the same as before** — this
task did not make the worst case worse, it made it visible and, on most machines, 3–13× cheaper.

---

## 7. Residual risk, stated plainly

1. **Nothing here has been compiled** (V1). This is now the *only* structural risk left. The
   highest-probability compile failures are the ones a compiler would catch in seconds: the named
   `runFfmpegProcess(…, onStdoutLine = …)` calls in the new tests, `suspendRunCatching` resolving in
   `jvmTest`, and the `ChatUiState.hasUnsendableVideo` argument reaching every `ChatUiState(...)`
   literal and preview.
2. **The integration behaviour is unproven here** (V3), but no longer untested: `FfmpegProcessTest`
   runs a real child process through `/bin/sh`, and `FfmpegIntegrationTest` runs real `ffmpeg`
   wherever one is installed. CI installs one; the first run of `.github/workflows/video-tools.yml`
   is the evidence that replaces this paragraph.
3. **C-05's field case** (a distro build without `libx264`) is now a *state*, not a trap: the editor
   and the sender both say "cannot be reduced on this device", and the CI job fails loudly if the
   image it tests on ever loses `libx264`.
4. **The two unbounded seams** — the copy → `Original` retry and the bubble's `Preparing` progress —
   are the remaining untested code paths; both are small, and both need a seam that does not exist
   yet (a fake `Ffmpeg`, a fake preparer).
5. **iOS/Android were not re-reviewed.** `VideoTranscoder` gained a supertype and both platforms
   already reported `isSupported = true`; the change is additive by construction, and the compile
   gate is the proof.

---

## 8. Verdict and backlog

**Conditional PASS.** The feature does what the brief asked on all four lenses, and the nineteen
findings of this pass are answered: eighteen are closed in code, tests or docs, and the three that
are not are named below with the reason they were not half-built. The condition is no longer design
work — it is **the compile gate**: `§5.1`, V1 and V2, on a machine with a JDK, plus the first run of
the new CI job.

| Priority | Item | Effort | Acceptance |
| --- | --- | --- | --- |
| **P0** | Run V1 + V2 and the CI job (`§5.1`), fix what they find | 1 h | green compile, green tests, the video-tools job green with a real `ffmpeg` |
| **P1** | C-14's settings row: a Desktop row showing the binary, its version and "Re-detect", writing `METOCHAT_FFMPEG`/`METOCHAT_FFPROBE` | 1 day | a user can point at a binary without a terminal; `Ffmpeg.executable`/`.version` are already there to read |
| **P2** | C-15's two seams: a fake `Ffmpeg` for the `Copy → Original` retry, a fake preparer for the bubble's `Preparing` progress | 1 day | both paths assert their behaviour instead of being read |
| **P2** | C-03's fixture-level acceptance behind `MessagePreparer` | 2 h | a corrupted probe on a 300 MB video still yields a ≤ 50 MB MP4 |
| — | Repo-level: the full `PROJECT_RULES` §16.3 pipeline (`spotlessCheck`, `detekt`, `koverVerify`) does not exist in this build | — | recorded before this task; the video-tools job is deliberately narrow |

**What "done" looks like for this task, in one sentence:** on any machine, a desktop video either
leaves reduced with the number the editor promised, or leaves as picked with the sender having been
told why before the tap — and no machine state (missing binary, old binary, encoder-less build,
full disk, HDR source, unreadable metadata) can turn that sentence into a generic error.

**What changed in this pass, in one paragraph.** The send path learned to retry once before refusing
and to name the real cause (C-03, C-04); the tools are now checked for *ability*, not presence
(C-05); HDR is copied with its colour re-stated instead of flattened (C-07); encodes are bounded and
the disk is checked (C-08); the composer holds a send it knows will fail and says why (C-13); the
notice waits for the read (C-09); the preset follows the size (C-18); and the whole seam acquired
tests that run a real child process (`FfmpegProcessTest`) and a real `ffmpeg` where there is one
(`FfmpegIntegrationTest`), in a CI job that exists (`C-06`).
