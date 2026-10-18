<!--suppress SpellCheckingInspection -->
# ADR 0014: Downloaded media — an offline store for message files

- **Status:** Accepted
- **Date:** 2026-10-13

## Context

Every message file was played, opened and shown **straight from the network**: a voice message got a
signed Storage URL and was streamed into the player, a photo was loaded by Coil from that URL, a
document was downloaded into a cache directory only at the moment another app was asked to open it.
Three things followed from that:

- **Nothing worked offline.** A conversation with no connection showed bubbles whose media could not
  play, however often it had been played before.
- **Nothing was remembered.** Saving a photo to the gallery left no trace in the app: the viewer
  offered to save the same file again, and a document was fetched again on every open.
- **The cache was not ours to keep.** `downloadToCache` wrote into the OS cache directory, which
  Android and iOS clear when they need space, so even a file the user had just opened could be gone
  a day later.

Media messages themselves are described in [ADR 0003](0003-media-messages.md), the viewer in
[ADR 0008](0008-media-viewer.md) and audio files in [ADR 0009](0009-audio-file-messages.md).

## Decisions

### 1. One store, in a directory the app owns, with a record of what it holds

`MediaFileRepository` (core:domain) is the only port to it; `PersistentMediaFileRepository`
(core:data) implements it over `LocalFileStore`:

- Files live in `mediaDirectory()` — a **persistent** app directory, not the OS-clearable cache —
  one child directory per Storage path (`c/u/1/0.jpg` → `c_u_1_0.jpg/`).
- Every file that survives is recorded in Room (`media_files`, primary key `path`, migration 8 → 9):
  local path, the name it keeps, kind, mime type, size, when it was downloaded, and whether it was
  saved to the device. The record is what makes the app *remember*.
- A download writes `target.part` and moves it into place, so a half-finished file is never mistaken
  for a whole one; cancellation deletes the partial file in a `NonCancellable` block.
- One `Mutex` per path: two bubbles asking for the same file download it once.
- A file that is already on disk but not recorded is **adopted** (recorded, reported as complete)
  instead of being fetched again — the case after a reinstallation of the record or an interrupted move.
- `localFileFor(path)` trusts the disk, not the record: a file the OS took away is forgotten.
- Signing out erases the whole directory (`LocalDataOwner.erase()`).

### 2. Use cases compose the store with the network; repositories do not

`DownloadMediaUseCase` fetches (a `Local` source is returned as it is), `GetPlayableUrlUseCase`
prefers the copy on this device and falls back to a signed URL — that preference is the whole
offline-playback hook — `GetOpenableFileUseCase` downloads before handing a file to another app, and
`SaveMediaToDeviceUseCase` marks the record `savedToDevice` after a successful gallery save.
`ObserveStoredMediaUseCase` streams the store, which is what a storage-management screen lists and
what tells a bubble its file is already here.

`SupabaseMediaRepository` knows nothing about local copies: injecting the store into it was
considered and rejected, because a repository that both fetches and decides whether to fetch hides
that decision from the layer that owns policy.

### 3. A bubble shows where its file is, and only plays it when it is here

`MediaDownloadUi` (`NotDownloaded` → `Downloading(progress)` → `Downloaded(localPath)`, with
`Failed` offering the download again) is held in `MediaDownloads`, **one snapshot-state entry per
file**, keyed by Storage path so the same file forwarded into two chats is one download and both
bubbles change together. It is app-scoped (Koin `single`) rather than screen-scoped: leaving a chat
does not lose what its downloads achieved, and coming back shows the truth instead of asking again.
Progress ticks smaller than a hundredth of the file are dropped, so a fast download does not redraw
its bubble hundreds of times.

- **Voice and audio files:** the play control *is* the download control — a filled download button,
  then a ring that fills while the file arrives, then the play button the user expects.
- **Video:** the poster frame carries a glass download button, then the ring, then a glass play
  button; the poster only opens the viewer once the file is here.
- **Photos:** the tile keeps the shape the photo will fill, shows the download arriving in it, and
  then shows the photo from the copy on the device.
- The glass over a picture blurs that picture, so the item owns a backdrop: the picture is drawn
  first as the source and the control after it as a sibling (`PictureWithGlassControl`,
  COMPONENT_RULES R-COMP-42). The chat-level backdrop does not reach inside a bubble.

### 4. What is fetched automatically, and what is left alone

- **Incoming photos fetch themselves** as soon as their tile is composed: they are small, and a
  chat full of photos that only appear when tapped is not a chat. They wait their turn behind two
  permits, and a refusal is quiet — the tile simply offers the download.
- **Video, voice and audio files are asked for**, one tap each: they are large, and a download the
  user did not ask for is data they did not agree to spend.
- **The user's own media is untouched.** It streams (or loads through Coil) exactly as before: the
  file it was sent from still belongs to the outbox, which needs it to retry delivery, and moving or
  copying it into the store was considered and rejected. So own media shows no download control.
- Downloads run in the **application scope**, not the screen's: a back press does not throw away a
  download the user asked for.

### 5. One name per file, so a file is never held twice

A downloaded copy and a file saved to the gallery are named by the same rule
(`mediaCopyName` ≡ `localFileName`): `MetoChat-<yyyyMMdd-HHmmss>[-position].<ext>`, and an audio
file or document keeps the name it was sent with. Storage's own per-message names (`0.jpg`,
`1.m4a`) say nothing to a user reading a storage list or opening the file in another app, so they
are never used as copy names.

### 6. The store is the user's to see and to empty

A **storage screen** (Profile → *Storage and files*, `StorageRoute` in feature:profile) lists what
the store holds — each file's kind, the name it keeps, its size, the day it arrived, and whether it
was also saved to the gallery — with the space they take together at the top. Files are deleted one
at a time (a long press or a tap starts marking, `MetoCheckbox` marks, the top bar marks all) or all
at once, after a question. The list *follows* the store instead of being told about it: a download
that finishes appears, a deleted file disappears, and an empty store is never shown as "nothing
here" before the store has answered once.

The **viewer** reads the same store: a page whose file is already in the device's gallery says
"Saved on this device" instead of offering to save it again, and a save made from the viewer flips
that page — the record, not the screen, is what remembers. The viewer keeps streaming the media it
shows: it is on screen for a moment, and its save goes through `SaveMediaToDeviceUseCase`, which
downloads into the store on the way to the gallery.

## Consequences

- Media that was downloaded once plays, opens and shows **with no connection at all**.
- The app knows what it holds and what it saved, so a button never offers to do something already
  done.
- Disk use grows with use and is not bounded by an OS cache policy anymore, so the storage screen
  of decision 6 is part of the same feature rather than a later idea: the space the app takes is
  visible, and it is the user's to give back.
- The send pipeline is unchanged: delivery still retries from the outbox scratch files.
- `MediaRepository.downloadToCache` is gone; anything that needs a local file goes through the use
  cases above.
