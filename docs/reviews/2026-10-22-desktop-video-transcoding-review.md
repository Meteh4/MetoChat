<!--suppress SpellCheckingInspection -->
# Desktop video transcode — senior review

**Date:** 2026-10-22 · **Branch:** `arena/6d26481e-metochat`
**Scope:** [ADR 0043](../adr/0043-desktop-video-transcoding.md) (new), ADR 0028 §3 and its
alternatives (amended), `PROJECT_RULES` §2 (stack row), `README`, `core:model`
(`MessageError.VideoTooLargeAsPicked`), `core:domain` (`VideoCompressor`, `CompressVideoUseCase`,
`DomainModule`, the video limits), `core:data` (`VideoTranscoder`, `DataModule`, `MessagePreparer`,
the JVM module, `Ffmpeg`, `FfmpegCommands`, `JvmVideoTranscoder`, `JvmVideoInspector`,
`JvmVideoToolkit`), `feature:chat:impl` (`ChatUiState.canCompressVideos`, `ChatViewModel`,
`ChatMediaUseCases`, `VideoSendNotice` + its line and previews, the media editor's bottom bar and
preview, the composer's video tile, the string resources) and the tests below.

**Reviewers (four explicit roles):** Senior UI designer · Senior UX designer · Senior Compose
Multiplatform developer · Senior Kotlin developer — plus the two labels the brief itself names,
`engineering-video-streaming-engineer` and `engineering-finops-engineer`, in §8.

**Method:** full static read of every touched file and of ADR 0028; the ffmpeg command lines were
traced argument by argument against the documented behaviour of `-ss`, `-c copy`, `-vf scale`,
`-progress`, `-movflags` and `-map_metadata`; the coroutine/process lifecycle was traced through the
failure and cancellation paths (no `ffmpeg`, a broken binary, a cancelled send, a codec MP4 cannot
hold, an unknown duration); every changed signature was followed to each call site (including
previews and tests); every new symbol was checked against the module it has to be visible from.

**This sandbox has no JDK, no Gradle distribution, no reachable Maven repository and no `ffmpeg`.**
Nothing was compiled, no test was run and no command was executed. Nothing below is a green build;
§9 is the list of what CI and a machine with `ffmpeg` must confirm.

---

## 1. Verdict

**CONDITIONAL PASS.** The gap the task names is closed in the place the architecture asks for it,
and it is closed both ways the brief allowed — not by choosing one of them.

| | |
| --- | --- |
| The task's two options | **both**, layered: `ffmpeg` where the machine has one, the honest as-picked path where it does not (§2) |
| Where the capability is decided | one domain fact (`VideoCompressor`), one use case, one Koin binding for all three platforms (§5, §7) |
| What the Desktop gains with `ffmpeg` | trim, mute, HD, reduced size, poster frames, length in the bubble, progress on the bubble — the whole of ADR 0028 |
| What the Desktop says without `ffmpeg` | the size of what will be sent, that it goes out as picked, a warning over the limit, and its own error at pick time |
| New dependencies, assets or versions | **none** — no `libs.versions.toml` entry, no binary, no asset |
| Defects found during this review | 15 (F-01…F-15); all fixed in the branch, 4 of them would have been user-visible |
| Build / test confidence | **medium until CI compiles** (§9): 3 new test classes (23 cases) plus 2 cases in `ChatViewModelTest`, none executed here |

The honest summary for a reviewer: the *design* is settled and the *code* is unverified. Everything
that could be checked without a compiler was checked, twice, and two real defects (F-01, F-04) were
caught that way.

---

## 2. The task, requirement by requirement

The brief: *desktop video transcode — replace `NoVideoTranscoder` with ffmpeg/JavaCV, **or** a clear
"squeezing is not possible, it goes as it is" UX plus a size warning; because desktop video goes out
raw.*

| # | Requirement | Where | Status |
| --- | --- | --- | --- |
| R1 | Desktop videos are transcoded, not sent raw | `JvmVideoTranscoder` + `Ffmpeg` (`core:data`, `jvmMain`), bound in `PlatformDataModule.jvm.kt` in place of `NoVideoTranscoder` | ✅ where `ffmpeg`/`ffprobe` exist |
| R2 | …without a bundle, a JNI surface or a licence question | the machine's own binaries, located once (`METOCHAT_FFMPEG`/`METOCHAT_FFPROBE`, `PATH`, the usual install directories); nothing added to `libs.versions.toml` | ✅ |
| R3 | Where nothing can be squeezed, the app says so plainly | `VideoSendNotice` (`AsPicked`) in the media editor; the composer tile shows the size | ✅ |
| R4 | A size warning, before the send | `VideoSendState.AsPickedTooLarge` / `TooLarge` in the editor's line, in the error color with the error glyph and a polite live region | ✅ |
| R5 | The refusal at pick time explains itself | `MessageError.VideoTooLargeAsPicked` from `ChatViewModel.tooLargeErrorOf` (and from `MessagePreparer` as the last line) | ✅ |
| R6 | The limits follow from what the device can do | `CompressVideoUseCase.maxSourceBytes` — 50 MB as picked, 2 GB reduced | ✅ |
| R7 | Everything else keeps working (Android/iOS untouched in behaviour) | `VideoTranscoder : VideoCompressor`, bound in `dataModule`, not in the three platform modules | ✅ (`isSupported = true` on both phones, as before) |
| R8 | Four senior perspectives, evaluated | §4–§7 | ✅ |

**Why both options and not one.** The brief offers them as alternatives. As a *product* they are
not: compression is what makes a desktop message cost what a phone message costs, and the honest
line is what must happen when compression is impossible. Choosing only the second would leave every
desktop message at its maximum size; choosing only the first is not available without shipping tens
of megabytes. The layering costs one interface (`VideoCompressor`) and gives each machine the best of
what it has.

**Why not JavaCV.** It is in the brief as an option and it was rejected on evidence: `bytedeco`'s
`javacv-platform` pulls several hundred megabytes of native artifacts (one per platform × backend)
to reach the same encoders that a process call reaches, and it would put a JNI surface, its
licensing (LGPL/GPL depending on the build) and its CVE feed inside the app — for a secondary
platform. ADR 0043 §alternatives records the same for a bundled `ffmpeg` and for JavaFX media.

---

## 3. Findings & remediations

| ID | Severity | Area | Finding | Resolution |
| --- | --- | --- | --- | --- |
| **F-01** | **Critical (Correctness)** | `Ffmpeg` | `runProcess(listOf(requireNotNull(tools.ffmpeg) { … } + command))` does not concatenate lists: `String.plus(Any?)` turns the executable and the arguments into one **string**, so `ProcessBuilder` would have been handed a single command name. Compiles, runs, fails on every machine. | Explicit `val executable = requireNotNull(…); runProcess(listOf(executable) + command, …)` in both `runFfmpeg` and `runFfprobe`. |
| **F-02** | High (Design) | Limits | `ChatViewModel.sizeLimitOf` derived a video's source limit from `previewVideo.isSupported` — the ability to *read* a video — while the thing that decides the limit is the ability to *write* one. The two coincide today by accident of how the JVM module is wired. | `CompressVideoUseCase` (`isSupported`, `maxSourceBytes`); `sizeLimitOf` and `tooLargeErrorOf` ask it, the editor asks it, and `dataModule` binds `VideoCompressor` to the platform transcoder once for all three platforms. |
| **F-03** | High (Test) | `ChatViewModelTest` | `tooLargeAndUnreadableFilesAreReported` staged an over-limit **video** and expected `FileTooLarge`; with video-specific wording it would have failed — or, worse, been "fixed" by weakening the assertion. | The test keeps its purpose with a photo over the limit (`FileTooLarge`); two tests were added: a video over the limit on a device without an encoder (`VideoTooLargeAsPicked`, nothing staged) and a video over the limit on a device with one (staged, `canCompressVideos`). |
| **F-04** | High (Copy) | Strings | The first version of the new strings escaped the apostrophe of the contraction inside the resource. Whether the resources parser renders that as an apostrophe, as an escaped sequence or as a backslash depends on the parser: a defect nobody would catch without running the app. | Wording avoids contractions entirely ("This device cannot reduce videos"), which is also the tone of the rest of the app's errors. |
| **F-05** | Medium (Test) | `FfmpegCommandsTest` | A drafting leftover asserted `assertFalse(command.contains("copy_a"))` and an arithmetic identity on `-c:a` counts — assertions that can never fail and hide a real regression (a muted copy re-adding audio). | The muted test now asserts what matters: `-an` present, no `0:a:0?` mapping, no `-c:a` at all. |
| **F-06** | Medium (Correctness) | `JvmVideoTranscoder` | A video within its level that is only trimmed needs no reduction — but if its streams cannot live in MP4 (VP9, Opus, an MPEG-TS container) the copy fails and the send fails with it, even though the video was sendable. | A failed copy is retried with `VideoEncoding.Original`: H.264 at the **source's own** size and a quality-based rate (`-crf 20`, even sides), so a video that needed no reduction is not forced into the level's. |
| **F-07** | Medium (Privacy) | `FfmpegCommands` | A re-encode copies the container's metadata by default: the recording **location**, camera and time of a desktop clip would have travelled with a video that phones strip. | `-map_metadata -1` and `-map_chapters -1` on every transcode, asserted by the command test. |
| **F-08** | Medium (Correctness) | `FfmpegCommands` | Scaling computed from ffprobe's coded width/height squashes a rotated (portrait) phone video, because ffmpeg autorotates *before* the filter sees the frame. | The scale is an ffmpeg expression (`if(gt(iw,ih),-2,min(iw,720))` …) evaluated after autorotate: the short side, never enlarged, even sides, orientation kept. The test pins the expression. |
| **F-09** | Medium (Lifecycle) | `Ffmpeg` / `JvmVideoTranscoder` | A cancelled send (message withdrawn, screen left) would have left `ffmpeg` encoding to the end of the file, holding a core on the user's machine and writing to a path the caller deletes. | The caller's `finally` destroys the process on every exit path, and the pipes are read on threads with the coroutine waiting on a channel/deferred — so a cancelled coroutine reaches that `finally` at once (see F-13). |
| **F-10** | Low (UX) | `MediaEditorScreen` | The `TooLarge` case existed only *inside* the trim screen: a two-hour clip reduced to standard quality still does not fit, and the preview said nothing. | `VideoSendState.TooLarge` on the same line, with its own words ("Still too large to send… Keep less of the video"). |
| **F-11** | Low (Process) | `DataModule` | One import landed out of order (`VideoTranscoder` before `SupabaseMediaRepository`), which ktlint's import ordering rejects. | Re-ordered. |
| **F-12** | Low (Design coverage) | `VideoSendNotice` | A new visual surface with no preview, against the feature's convention (R-COMP-40). | `VideoSendNoticePreviews.kt`: as picked (dark), as picked over the limit (dark), too large while reducing (light). |
| **F-13** | High (Lifecycle) | `Ffmpeg.runProcess` | The process was killed from an `invokeOnCompletion` handler without `onCancelling = true`, which only runs when the job *completes* — and a job blocked on the child's pipes cannot complete, so cancelling a send would have waited for the whole encode before the kill. | The blocking reads moved off the coroutine: stdout is read on a thread and awaited through a `CompletableDeferred`/`Channel`, `waitFor` likewise, so cancellation is seen at a suspend point and `finally` kills the child. (An earlier fix used `invokeOnCompletion(onCancelling = true)`; that is an opt-in on an internal `Job` API, which the compiler rejects for external code, so the blocking was removed instead of opted into.) |
| **F-14** | Medium (Concurrency) | `Ffmpeg.runProcess` | The stderr-reading thread appended to a `StringBuilder` that the caller read after a *timed* join: if the join timed out the two threads touched it at once. | The thread publishes an immutable `String` through an `AtomicReference`; the caller reads it only through `get()`. |
| **F-15** | Medium (Correctness) | `FfmpegCommands.parseProbe` | The reported picture size was the *stored* one, so a phone video recorded landscape and stored turned (the usual case) reached the editor as landscape: the wrong box for the trim screen and the wrong aspect for the strip. | `probe` also asks for `stream_side_data=rotation` (and the older `rotate` tag) and a quarter turn swaps the two sides; pinned by a test with both spellings and with half a turn. |

---

## 4. Senior UI designer

**Verdict: approved.**

- **Reuse before invention.** The line is a `MetoGlassSurface` — the editor's own material — with
  `MaterialTheme.shapes.medium`, `bodySmall`, `MetoSpacing.md`/`xs` padding and an 18 dp glyph. No
  new component, no new color, no new icon: `MetoIcons.Videocam` for the fact and `MetoIcons.Error`
  for the warning, both already in the set (ADR 0028 added the video glyphs).
- **Two weights, one surface.** Quiet glass + `onSurfaceVariant` while the line is a fact; an
  `errorContainer` tint at 22 % + `colorScheme.error` while it is a warning. The tint is deliberately
  *low*: over the black player, a filled red bar would outshout the send button for something the
  user can still fix by trimming.
- **Where it sits.** Above the thumbnail strip inside the bottom bar's column, so it participates in
  the bar's measured height and the pager's insets — it can never cover the photo or the scrub bar on
  any window size (the desktop window is resizable; this was the reason not to float it).
- **Hierarchy holds at a glance:** icon → the number that matters (`34 MB`) → the reason. The size is
  formatted by `MediaFormatter.fileSize`, the same formatter as the trim readout, so "about 3.4 MB"
  in the editor and "3.4 MB" on the strip can never disagree in style.
- **The composer tile** carries the same fact at a smaller weight: a video that was not read shows
  its glyph, its name and its size (`labelSmall`, one line, ellipsized) where a read video shows its
  poster, play glyph and kept length. The two never appear together, so the tile stays two lines.
- **Previews:** the three states (§F-12: two on the dark player, the third in the light theme). The
  warning state is the one that must be seen before it ships; it is now one preview away.
- **Dark and light:** the glass falls back to `surfaceContainerLow` where there is no backdrop, so
  the line is legible in the light theme over a bright video too (the same guard `MetoGlassSurface`
  gives every chrome element).

**One deliberate omission.** No badge on the composer tile for a video close to the limit. A tile is
72 dp; a percentage there is noise, and the editor — one tap away — already says it precisely.

---

## 5. Senior UX designer

**Verdict: approved.**

- **The gap was silence, and the fix is a sentence.** Before: the video tools simply were not there,
  and a video over the limit produced "Files can be at most 50 MB" with no explanation of why a phone
  could send it. Now the same screen says "Sent as picked, 34 MB. This device cannot reduce videos."
  before the send, and a refusal names both the cause and the way out ("Pick a smaller one or send it
  from another device").
- **Nothing is a surprise after the tap.** The four checkpoints (§2 R3–R6) are ordered by when the
  user meets them: on the *pick* (refusal with its own words), on the *tile* (the size), in the
  *editor* (the fact or the warning), and in the *preparer* (the last line of defence, which by then
  only fires for a file that changed under the app).
- **The warning is actionable, not decorative.** Over the limit it names the size *and* the limit and
  offers the two moves that exist: pick a smaller video, or send from a device that can reduce it.
  Where the device *can* reduce, the warning says the one thing that still helps: keep less of it.
- **The good path is unchanged.** With `ffmpeg` present the editor looks exactly like a phone's: HD,
  mute, trim, "about 3.4 MB", the strip in the trim screen, a poster on the tile, the length on the
  bubble. A desktop user with `ffmpeg` never sees the new line at all.
- **Estimates are honest, which is the point of an estimate.** The desktop now writes the level's
  rate (`-b:v`/`-maxrate`/`-bufsize`), so the number the editor promises is the number that lands —
  the part of ADR 0028 that iOS still approximates.
- **Accessibility.** The line is a polite live region: it is announced when a trim or the HD button
  changes the estimate, without stealing focus. Its glyph is decorative (`contentDescription = null`)
  because the text already carries the meaning — a screen reader must not hear "error" twice.
- **Recovery.** A failed transcode falls back exactly as ADR 0028 decided: an unedited video that
  fits is still sent as picked; anything else fails with an error that names the reason. Cancelling a
  send stops the encode, so the machine is not left working for a message that no longer exists.
- **Discoverability of the fix.** The desktop user learns *why* their machine cannot compress and
  what to do — the only thing missing is a settings row that finds `ffmpeg` for them. That is a
  separate decision (ADR 0043 consequences), not a hole in this one: the message and the environment
  variable are documented in the ADR.

---

## 6. Senior Compose Multiplatform developer

**Verdict: approved.**

- **State, not UI, decides.** `canCompressVideos` travels in `ChatUiState` from the ViewModel's use
  case; the editor receives it as a value and the notice is computed by a **pure function**
  (`videoSendNotice`) that takes the attachment, what was read of it, and that flag. No platform call
  from composition, no `expect/actual` in the UI, no loader on the UI side (PROJECT_RULES §5.2, and
  the rule ADR 0028 §4 set for frames).
- **Recomposition discipline.** `MediaEditorScreen` builds `noticeOf` in a `remember(videoPreviews,
  canCompressVideos)` alongside the existing `previewOf`, mirroring the pattern already there; the
  bottom bar takes the resolved `VideoSendNotice?` and renders one `MetoGlassSurface` row. The
  animation is a single `animateColorAsState` with `MaterialTheme.motionScheme.defaultEffectsSpec()`
  — the same spec as `VideoTrimChrome`, so the warning settles with the rest of the editor.
- **Layout safety.** The line lives **inside** the bottom bar's `Column`, whose height is measured
  into `bottomHeightPx` and handed to the pager as `bottomInset`. A window that grows, a long warning
  that wraps, a caption that grows: the pages keep clear, nothing overlaps. A floating overlay would
  have had to duplicate that measurement.
- **Common code stays common.** Everything added to `commonMain` is Compose Multiplatform API only
  (`MetoGlassSurface`, `MetoIcons`, `MediaFormatter`, `stringResource`); the platform `when` in
  `MediaEditorTopBar` still branches on `AttachmentKind`, not on the platform. All user-facing text
  is a resource key, English, no concatenated sentences (R-LANG-3).
- **Nothing leaks across targets.** `Ffmpeg`, `FfmpegCommands`, `JvmVideo*` live **only** in
  `core:data/src/jvmMain`; `commonMain` gains one interface and one use case, which the phone
  implementations satisfy without a change. iOS and Android builds do not see a single new JVM
  symbol.
- **Previews.** Three previews for the new surface; the existing `ChatScreenPreviews` construct
  `ChatUiState` with defaults, so they keep compiling and now default to the as-picked wording
  (which is the right default for a state nobody filled in).

**One accepted trade-off.** `MediaEditorPreview` now takes a second lambda (`noticeOf`) next to
`posterOf`. Two lambdas is the ceiling for that signature; a third derived value should move into a
small `VideoPreviewUi`-shaped state object rather than another parameter.

---

## 7. Senior Kotlin developer

**Verdict: approved.**

- **The layering is right.** The domain knows an *ability* (`VideoCompressor`) and a *limit*
  (`CompressVideoUseCase`), not a tool. The data layer knows `ffmpeg`. The UI knows neither: it reads
  a boolean. `VideoTranscoder : VideoCompressor` makes "the platform's answer" a single instance
  rather than two that can drift, and `dataModule` — not the three platform modules — holds the one
  binding (`single<VideoCompressor> { get<VideoTranscoder>() }`), so a fourth platform cannot forget
  it.
- **The CLI is data, and it is tested as data.** `FfmpegCommands` is a pure object: argument lists in,
  three readings out (`parseProbe`, `progress`, `frameTimes`). `FfmpegCommandsTest` locks the exact
  copy/trim command line and asserts the properties that matter elsewhere (short side and rate from
  the policy, `-map_metadata -1`, no `-c:a` when muted, no `-progress` without a length, the scale
  expression's `min()` and `-2`). This is the part of a process-based integration that can be tested
  without a process, and it is where the bugs are (F-05, F-07, F-08 all surfaced here).
- **Process handling is careful, not optimistic.** The executable is resolved to an absolute path
  once (a packaged desktop app often has a minimal `PATH`, macOS especially), stdout is drained on the
  calling thread while stderr is drained on a bounded daemon thread (a full pipe blocks the child),
  the exit code and the last line of stderr become the exception message, and `finally` destroys the
  process on every path. Cancellation is a completion handler on the calling job, so structured
  concurrency owns the lifetime of a native child.
- **Nullability is the contract.** Every fact that a container may not have (`width`, `height`,
  `duration`) is nullable from `ProbedVideo` through `VideoDetails`; `VideoCompressionPolicy`
  already treats unknown as "within the level", so an unreadable video is sent as picked rather than
  refused. `VideoInspector` never throws (as its KDoc promises); the toolkit returns
  `VideoPreview.Empty`; only the transcoder throws, and the preparer already has the fallback for it.
- **No locale leaks.** Seconds for ffmpeg are formatted by hand (`2.000`), never by
  `String.format("%.3f")` — on a Turkish or German desktop that would emit a comma and break the
  argument (`R-LANG`, and a real bug seen in JVM video pipelines).
- **Errors are typed.** `MessageError.VideoTooLargeAsPicked` is a case of its own because its remedy
  is different from `FileTooLarge`; the sealed `when` in `MessageErrorText` is the only exhaustive
  consumer and was updated with it (checked: no other `when` over `MessageError` exists).
- **Tests.** `CompressVideoUseCaseTest` (the limit derivation), `FfmpegCommandsTest` (15 cases
  over the CLI and the four readings), `VideoSendNoticeTest` (6 cases: photo, as-picked, as-picked
  over the limit, reduced and fitting, reduced and still too big, and the fallback when a duration is
  unknown), and two `ChatViewModelTest` cases for the pick-time behaviour.
- **Style.** No new dependency or version (PROJECT_RULES §2), `explicitApi()` respected in
  `core:domain` (both new declarations are `public` with KDoc), `internal` everywhere in `core:data`,
  imports ordered, KDocs explain *why* (the arguments table lives in ADR 0043 and is referenced from
  the code).

**What a Kotlin reviewer should still distrust until CI runs.** `MetoGlassSurface`'s tint parameter
color over an error tint; the exact `-vf` string reaching ffmpeg intact through `ProcessBuilder`
(no shell, so quoting is ffmpeg's own — the documented form, but unexecuted here); and
`StringBuilder.append(char[], int, int)` bounds in `readTail`. All three are on the §9 list.

---

## 8. The brief's own labels

**`engineering-video-streaming-engineer`.** The output contract is ADR 0028's and is unchanged:
MP4 with H.264 video and AAC audio, because every player of the app reads it. What is new is the
discipline behind it: an input seek (`-ss` before `-i`) so a 2 GB source is not decoded from its
start; a copy path with no generation loss wherever nothing about the picture changes, and a
documented keyframe boundary when it is used; an exact cut when the picture is re-encoded; a scaler
that never enlarges, keeps even dimensions (4:2:0) and respects the stored orientation; a constant
rate at the level so the estimate is a promise; `+faststart` so a recipient can start playing before
the download ends; metadata dropped; and progress read from ffmpeg's own microsecond counter instead
of guessed. The two fallbacks (copy → encode-as-recorded; encoder → original when nothing was cut)
mean a sendable video is not refused for a reason the sender cannot see.

**`engineering-finops-engineer`.** The economics that mattered are the two the old behaviour got
wrong, and the new one fixes them without adding a byte to the app:

| | Before (Desktop, no tools) | After (Desktop, `ffmpeg` present) |
| --- | --- | --- |
| 1080p minute (~100 MB) | **cannot be sent at all** | ~19 MB at the standard level |
| 4K minute (~400 MB) | **cannot be sent at all** | ~19 MB |
| 45 MB clip already within its level | 45 MB stored, 45 MB per recipient download | 45 MB (correctly not re-encoded, ADR 0028) |
| A trim of the 45 MB clip to 10 s | impossible | ~3.4 MB |
| Installer / app CDN | — | **unchanged** (`ffmpeg` is the machine's, not ours) |
| Storage and egress per 1 000 videos | ≤ 50 GB, each byte a full-price download | ~3.4–19 GB, and 2.6–13× fewer bytes per recipient |

Two properties are worth stating as decisions rather than accidents: the policy never re-encodes a
video already within its level (spending CPU and quality to save nothing), and the desktop spends no
CPU at all when the machine has no encoder — it copies, which is I/O-bound and finishes in the time
the upload takes. The unbundled choice is itself the FinOps answer: the recurring cost (storage,
egress, and the CDN for our own installer) is what the app pays for; a binary that is already on the
user's machine costs neither.

---

## 9. Verification gates (nothing here is executed)

| # | Gate | Why it cannot be closed here | Where |
| --- | --- | --- | --- |
| V1 | **Compile** all touched modules (`core:model`, `core:domain`, `core:data`, `feature:chat:impl`, `shared`, `desktopApp`) | no JDK, no Gradle distribution, no reachable Maven | CI |
| V2 | **Unit tests**: `FfmpegCommandsTest`, `CompressVideoUseCaseTest`, `VideoSendNoticeTest`, `ChatViewModelTest`, `OfflineFirstMessageRepositoryTest` | same | CI |
| V3 | **ffmpeg on a real machine**: trim, mute, standard, HD, copy of an MP4, copy of a WebM (expect the `Original` fallback), a rotated portrait clip (expect no squash), a 2 GB source (expect a fast start) | no `ffmpeg` in this sandbox | manual, one machine per OS |
| V4 | **The as-picked path**, twice: `METOCHAT_FFMPEG=off` on a machine that *has* `ffmpeg`, and a machine without it | needs a running desktop app | manual |
| V5 | **Style and static analysis**: `spotlessCheck`/`detekt` and the Compose rules — note that this build applies neither plugin yet (a target state, recorded in the device-sessions review), so style is review-only until it does | no Gradle | CI or review |
| V6 | **Previews** render in both themes (`VideoSendNoticePreviews`) | no IDE/Compose preview host | manual |

Until V1–V5 are green, this review's claim is the design and the trace, not the build. The two
highest-risk items for CI to catch first are F-01's shape (`listOf(executable) + command` is a
`List<String>` again) and the exact `-vf` string in `FfmpegCommandsTest`.

---

## 10. Known limitations, stated on purpose

1. **A copy-trim starts at the keyframe before the chosen moment.** Inherent to `-c copy`; a
   re-encode cuts exactly, and the policy re-encodes whenever the picture changes anyway.
2. **`ffmpeg` without `ffprobe` counts as neither.** Deliberate: the editor's ability to read a
   video and to write one must not disagree, or the notice and the tools contradict each other.
3. **No in-app way to point at a binary.** `METOCHAT_FFMPEG`/`METOCHAT_FFPROBE` are the supported
   way; a settings row and a file picker are a separate decision with its own UI.
4. **A bundled binary remains open.** The locator is the seam: drop one next to the app and point the
   variable at it. That decision brings back installer size, signing, notarization, CVE upkeep and
   licensing, and is not taken here.
5. **The metadata strip is unconditional.** A user who wanted the location kept cannot keep it; that
   is the safer default for a chat app, and the same choice the phones already make.

---

## 11. After the audit

[The flawlessness audit](2026-10-22-desktop-video-transcoding-analysis.md) walked the same files a
second time and found nineteen ways the claims above could be false. All but three are closed in
this branch; the three are named in the audit's §8 with the reason they were not half-built (the
Desktop settings row, and two seams that need a fake `Ffmpeg`/fake preparer before they can be
tested). That document, not this one, is the current statement of where the feature stands.

Four things this review asserted are now superseded by the audit's fixes:

| This review said | The audit changed it to |
| --- | --- |
| `-preset veryfast`, always | `presetFor(duration, size)`: `ultrafast` above 5 minutes or 500 MB |
| an HDR source is re-encoded like any other | never re-encoded; copied, with its colour tags re-stated |
| `Ffmpeg.isAvailable` means the tools work | `isAvailable` (both binaries, version ≥ 4) **and** `canEncode()` (`libx264`) |
| "the refusal names the cause" | split into `FileTooLarge`, `VideoTooLargeAsPicked`, `StorageFull` |
