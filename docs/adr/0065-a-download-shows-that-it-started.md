<!--suppress SpellCheckingInspection -->
# ADR 0065: A download shows that it started

- **Status:** Accepted; device validation pending
- **Date:** 2026-11-06
- **Scope:** Presentation of the media download state — the ring of the voice/audio disc, the glass
  ring of photos and videos, and the state they read. No data, network or storage change.

## Context

The report is about voice messages and audio files: *"the moment I tap download nothing reacts. It
waits for something, and the user cannot tell what, so they tap again and again."* The ask is
exactly what the Play Store does: *"the outer circle should start turning the moment it is tapped,
then advance with the progress."*

Both halves of that exist in the code, and the second half is what swallowed the first.

`AudioControlButton` draws its state from `MediaDownloadUi` (`MediaDownloads`): `NotDownloaded` is a
download disc, `Downloading(progress)` is the same disc with a ring, `Downloaded` is the player. The
ring is **determinate** as soon as it has any progress — `rawProgress != null` — and **indeterminate**
(an arc of 105° turning once every 1.1 s) only while `progress` is `null`. `MediaDownloadControl`
(photos, video posters) does the same with `CircularProgressIndicator`.

A tap goes `downloadMedia` → `MediaDownloads.begin(key)` — synchronously, so the turning state is
reached in the same frame — and then the download runs. The first thing the repository reports is
`onProgress(0f)` ("the download has started", before a single byte is asked for), and the first byte
that arrives reports a *fraction of a percent*. So:

1. **The ring turned for a single frame**, then `progress` arrived as `0f`;
2. `0f` is a fraction, so the ring became **determinate at zero**, which draws `sweepAngle = 0` —
   nothing but the track at 22% alpha;
3. the download then spent its first second in `Storage.exists()` and on the first bytes, with the
   control looking exactly like a button that had not been pressed;
4. a second tap was ignored (a download is already running: `canClick` is false), which a user reads
   as a broken button rather than as "it is working".

For photos the same window is short and mostly invisible, because a received photo starts downloading
the moment it scrolls into view (ADR: `autoDownload`). Voice and audio files are fetched **only** on
the tap, so their first tap was always a cold download — which is why the problem was reported there.

## Decisions

### 1. A ring with no fraction **turns**

`MediaDownloads.progress` treats a report as "a fraction" only when it can draw one: `0f` (nothing
received yet), `null` (size unknown) and anything below `PROGRESS_STEP` (1%, the redraw threshold)
while the ring has no fraction yet are all **no answer** — the state stays `Downloading(null)` and the
ring keeps turning. The first fraction of at least 1% takes over and the ring becomes determinate from
there; `1f` always lands.

So the tap produces, in this order: a turning ring **immediately**, then an arc that fills with the
bytes, then the player. There is never a frame in which the control is both "downloading" and
"unchanged".

### 2. The rule lives in the state, not in each control

`MediaDownloadUi` is read by the voice disc, the audio disc, the photo/video glass ring and the
document row alike. Putting "0 % is not progress" in the shared state means all of them agree, and a
future control cannot reintroduce the empty arc.

### 3. A second tap during a download stays ignored

The answer to "did my tap work?" is the turning ring, not a second request; the download of a file
runs once (R-OFF-4), and `canClick` stays false while it does.

### 4. A download can be stopped by the control that started it

The same report has a second half: *"it waits for something, and there is no way out of it"*. A
download the user started — the wrong file, a connection that is not coming back, a video that is
suddenly 200 MB — could only be waited out; the control was deliberately inert while it ran
(`canClick` was false for `Downloading`), which is also why a second tap felt like a dead button.

So the running control answers a tap, and the answer is **stop**:

- `AudioControlButton` treats a tap while `Downloading` as a cancel (the turning disc is the only
  thing there is to tap), and says **Cancel download** to a screen reader instead of "Downloading";
- `MediaDownloadControl`'s glass ring takes the same tap for photos and video posters;
- `ChatViewModel.cancelDownload` cancels the download's `Job` — registered *before* it starts
  (`CoroutineStart.LAZY`) so even a stop in the first frame finds it — and
  `PersistentMediaFileRepository` deletes its partial copy on cancellation, as it already did;
- `MediaDownloads.cancel` puts the control back to the **download** it was, not to a failure: the
  user is not being told about an error they caused, and nothing is left to clean up;
- a download the user stopped stays stopped: `MediaDownloads.wasCancelled` keeps a photo that
  scrolls back into view from starting it again over their head, until they ask for it themselves
  (`begin` clears the note).

Cancelling is not an undo of the *file*: nothing is kept, and asking again starts from zero.

## Alternatives considered

- **Showing 0 % and trusting the arc to be noticed.** An arc of zero degrees is the empty track: the
  control is pixel-identical to the untouched button.
- **Reporting `null` instead of `0f` from the repository.** It would fix the symptom for these two
  callers, but the same trap would remain for any progress source that starts at zero — a resumed
  download, a queued transfer, an upload — and the policy belongs where the ring is drawn from.
- **A minimum spin time (e.g. keep the ring turning for 400 ms).** It hides a flicker for very fast
  downloads, but it also lies about a finished download; and the real problem was not duration but
  the invisible 0 % arc.
- **A percentage next to the ring.** The disc is 48 dp; a number there is noise, and the ring already
  says how far it is (Play Store's own install button shows no percentage either).
- **Stopping a download with a long press.** It is the pattern with fewer accidents, but nothing on
  screen says it exists: a user who wants out of a 200 MB download taps the ring, and a long press
  they never discover is the same dead end as an inert control. A tap is what the finger tries first.
- **Leaving the tap inert and waiting for the download to end.** That is what the report was about:
  nothing the user can do, and no way to tell whether the tap was received.

## Verification and release limits

- `MediaDownloadsTest`: `aRingTurnsUntilItHasAFractionToDraw` (`0f` and `0.004` keep
  `Downloading(null)`; `0.02` starts the determinate ring), `aRingOnlyMovesWhenItIsWorthRedrawing`
  (a sub-1 % tick does not redraw, `1f` always lands) and `aDownloadOfUnknownSizeKeepsTurning`.
- `ChatViewModelTest`: `aDownloadTheUserStopsIsOfferedAgainAndNotAFailure` (the download is held open,
  stopped, and the bubble reads `NotDownloaded` with no error effect and exactly one attempt) and
  `aStoppedDownloadStartsAgainWhenItIsAskedFor` (asking again downloads it and clears the note).
- `MediaDownloadsTest`: `aStoppedDownloadIsOfferedAgain`, `askingAgainUndoesTheStop`,
  `aStoppedDownloadReportsNothingFurther` (a tick already on its way cannot bring the ring back) and
  `aFileOnTheDeviceIsNeverAStoppedDownload`.
- On a device, with a voice message and an audio file that are **not** on the device:
  - tap the download disc — the outer circle must start turning within a frame
    (`Downloading(null)`), then fill as the bytes arrive, then become the player;
  - tap it again while it turns — nothing is fetched twice, and the ring keeps turning;
  - delete the copy, turn the network off, tap again — the ring turns, then the disc goes to its
    error tint and the bubble offers the download again;
  - tap the turning disc — the download stops, the disc returns to its download icon with no error
    tint and no toast, and the photo/video grid behaves the same; scrolling a stopped photo out and
    back in must **not** start it again, while tapping its button must.
- **Not verified here:** no JDK, no Android SDK, no Xcode in this environment — nothing was compiled
  and nothing ran on a device.
