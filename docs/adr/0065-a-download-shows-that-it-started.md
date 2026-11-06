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

## Verification and release limits

- `MediaDownloadsTest`: `aRingTurnsUntilItHasAFractionToDraw` (`0f` and `0.004` keep
  `Downloading(null)`; `0.02` starts the determinate ring), `aRingOnlyMovesWhenItIsWorthRedrawing`
  (a sub-1 % tick does not redraw, `1f` always lands) and `aDownloadOfUnknownSizeKeepsTurning`.
- On a device, with a voice message and an audio file that are **not** on the device:
  - tap the download disc — the outer circle must start turning within a frame
    (`Downloading(null)`), then fill as the bytes arrive, then become the player;
  - tap it again while it turns — nothing is fetched twice, and the ring keeps turning;
  - delete the copy, turn the network off, tap again — the ring turns, then the disc goes to its
    error tint and the bubble offers the download again.
- **Not verified here:** no JDK, no Android SDK, no Xcode in this environment — nothing was compiled
  and nothing ran on a device.
