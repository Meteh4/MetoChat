<!--suppress SpellCheckingInspection -->
# ADR 0009: Audio file messages and sound in the media viewer

- **Status:** Accepted
- **Date:** 2026-10-09

## Context

Users could record voice messages, but they had no way to send an audio file they already had,
such as a song or a recording made in another app. The only option was to send it as a
document, which other apps then had to open. The full-screen viewer ([ADR 0008](0008-media-viewer.md))
showed photos and videos only, so voice messages could not be swiped through or saved from
there.

## Decisions

### 1. A new message kind, `audio_file`, separate from `audio`

- `audio` keeps its meaning: a **voice message** recorded in the app. It always has a length
  and a waveform, and never has a caption.
- `audio_file` is a **picked audio file**. It keeps the name it was sent with, may have a
  caption (like videos and documents), and its length is optional, because not every
  file reports one.
- We did not reuse `audio` with optional fields. The two kinds look, behave and are named
  differently (the chat list shows a voice message's length but an audio file's name), and a voice message without
  a waveform would be an invalid state.
- **Database.** `20261012120000_audio_file_kind.sql` adds the enum value. A new enum value cannot
  be used in the transaction that adds it, so `20261012120100_audio_file_messages.sql` follows
  with the code that uses it:
  - `send_message` accepts exactly one `audio/*` file from the message's own folder, a
    required `file_name`, an optional `duration_ms` and an optional caption;
  - `edit_message` lets the sender edit that caption.
  Reading needs no change, because the views already return `file_name` and `duration_ms` for
  every kind. Older app versions show the new kind as "unsupported".
- **Client.**
  - Model: `MessageKind.AudioFile`, `MessageContent.AudioFile(AudioFileAttachment, caption)` and
    `MessageDraft.AudioFile`.
  - Room stores contents as JSON, so no Room migration is needed.
  - `MessagePreparer` copies the file into the outbox, then reads the length from that copy
    through the `AudioInspector` port:
    - Android: `MediaMetadataRetriever`;
    - iOS: `AVURLAsset`;
    - Desktop: Java Sound, which reads fewer formats; when it cannot read a file, the file is
      sent without a length.
  - When the platform reports an odd type (`application/ogg`), the file name decides.
- **Picking.** The attachment panel has an **Audio** entry. It opens FileKit's file picker filtered
  to `MessageLimits.AUDIO_FILE_EXTENSIONS`, so no permission is needed. Some platforms let
  other files through this picker; those files are sent as documents (`AttachSource.Audio`,
  `audioKindOf`).
- **Bubble.** `AudioFileMessage` shows an icon, the file name (middle ellipsis, so the extension
  stays visible), the type and size, a play button and a seek bar. It shares one
  `AudioPlayback` with voice messages, so only one sound plays at a time.

### 2. Sound in the media viewer

- `ConversationMedia` now also contains `MediaFile.Voice` and `MediaFile.Audio`. Documents are
  still opened in other apps.
- **Opening.** Voice messages and audio files are opened from the long-press actions
  (**Open in full screen**). Tapping the bubble keeps its usual meaning: play in place.
  Opening a full-screen page on every tap would get in the way of the most common action.
- **Pages.** `AudioPage` shows:
  - a large icon;
  - the name: "Voice message", or the file name;
  - a waveform (voice) or a seek bar (file);
  - the position and length;
  - a play button.
  The streaming URL is fetched when the page is shown (`ResolvePlayback`, which also covers
  videos), so playback starts at once on tap.
  The page never plays by itself, and it pauses when it is swiped away or the app goes to the
  background. Each page has its own player and releases it when it leaves composition, so the
  chat's player is not affected.
- **Menu.** Save, Share and Delete work as for photos. Rotate is hidden for sound pages.

### 3. "Save as" for sound

Photos and videos go to the gallery. Sound has no equivalent place that works on every
platform, so it is saved through a **save dialog** where the user picks the folder and the
name:

- `rememberSaveFileAs` wraps FileKit's `rememberFileSaverLauncher`;
- the file is downloaded to the cache first, then copied to the chosen destination;
- the suggested name is the original file name for audio files, and
  `MetoChat-<date>-<time>.<ext>` for voice messages.

No permission is needed, because the user picks the destination. The path waiting for the
dialog is kept in `rememberSaveable`, so it survives the activity being recreated while the
system dialog is open.

## Consequences

- Run `supabase db push` before shipping. Older clients keep working and show audio files as
  "unsupported".
- Every exhaustive `when` over `MessageKind`, `MessageContent`, `MessageDraft`, `MediaFile` and
  `MediaContentUi` must handle the new cases. The compiler enforces this.
- Desktop cannot read the length of some formats, for example MP3 with stock Java Sound. Those
  bubbles show the length once the file is played.
- A long-press is needed to open sound in the viewer. Users can discover it there, next to
  Reply and Copy.

## Addendum (2026-10-19, [ADR 0031](0031-video-zoom-and-ios-media-playback.md))

The played position shown by `AudioPlayback` is now `AudioProgressClock`'s: a smooth 1x run
bounded by the player's own samples. The iOS player reports whole seconds once a second, and
reading it tick by tick moved the waveform and the timestamp in visible ticks; the clock glides
between those steps and holds a seek's target until the seek lands.
