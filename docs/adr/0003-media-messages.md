<!--suppress SpellCheckingInspection -->
# ADR 0003: Media messages (photos, videos, voice, documents, locations)

- **Status:** Accepted
- **Date:** 2026-10-09

## Context

Besides text, MetoChat must send every message type of the previous app: `TEXT`, `IMAGE`,
`MULTI_IMAGE`, `VIDEO`, `AUDIO`, `DOCUMENT` and `LOCATION`. It has to work on Android, iOS and
Desktop. Files go to Supabase Storage. Maps and place search must be free, because the project has no
budget and no domain of its own. This ADR records the design and where it differs from
`PROJECT_RULES.md`. It builds on [ADR 0002](0002-messaging-architecture.md).

Schema, Storage bucket and RPCs: `supabase/migrations/20261009120000_media_messages.sql`.

## Decisions

### 1. One message, one kind; files in `message_attachments`
- **Kind:** `messages.kind` is a `message_kind` enum.
  - `body` holds the text of a text message, or the optional caption of a photo, album, video or
    document.
  - A location lives in `latitude`, `longitude` and `location_label` columns of `messages`.
- **Files:** every file is one row of `message_attachments`, ordered by `position`.
  - An album is a single message with 2–10 attachments, not ten messages.
  - Each row stores the dimensions, the duration, the video thumbnail path and the voice waveform
    (48 bars, 0–100).
- **Reading:** `get_messages` and `send_message` return rows of the `message_details` view, with
  attachments inlined as JSON. A page is therefore still a single request.
- **Unknown kinds:** a kind that the app version does not know becomes `MessageContent.Unsupported`.
  So does a row that lacks what its kind needs. The rest of the page still loads, and new kinds
  never break older apps.
- **Chat list:** `get_my_conversations` adds kind, attachment count, file name and duration. The list
  can then show "3 photos" or "Voice message (0:07)" with a matching icon, without loading the message.

### 2. Upload first, then commit with `send_message`
- **Bucket:** files go to the private bucket `chat-media` (50 MB per file, which is the Supabase
  free-plan limit). Object names follow `<conversation_id>/<sender_id>/<client_id>/<index>.<ext>`.
  - The client id is known before the row exists, so a retry reuses the same paths.
  - Upserts are disabled, so a path always means the same bytes. A "this object already exists"
    response is treated as success, which covers an upload whose response was lost.
  - Names contain no user input. Extensions are reduced to `[a-z0-9]{1,8}`, and the original file
    name is stored in `message_attachments.file_name`.
- **Storage RLS:**
  - Participants can read every file of their conversations.
  - Users can upload only into their own folder (`folder[2] = auth.uid()`) of a conversation they
    belong to.
  - Senders can delete their own files only while no message references them, which covers
    discarded messages.
- **Commit checks:** `send_message` checks that every referenced file exists in the folder of *this*
  message. Size and MIME type come from Storage's own metadata, never from the client. A missing file
  fails with `MC009`, and the app then uploads the files again and commits once more. An invalid
  request fails with `MC008`.

### 3. Delivery pipeline (core:data)
`SupabaseMessageRepository.sendMessage(conversationId, draft)` returns at once. The bubble shows the
picked files immediately, and the delivery runs on the application scope:

1. **Prepare** (`MessagePreparer`, on the IO dispatcher):
   - **Photos:** decoded, oriented, scaled to at most 2048 px and re-encoded as JPEG (quality 82). PNGs stay
     PNG to keep transparency, and GIFs are sent untouched to keep the animation. Re-encoding also
     strips EXIF data such as the GPS position.
   - **Videos:** sent as recorded, with a JPEG thumbnail, width, height and duration
     (`VideoInspector`: `MediaMetadataRetriever` on Android, `AVAssetImageGenerator` on iOS, none on
     Desktop).
   - **Documents and voice notes:** sent as they are.
2. **Upload:** at most two messages upload files at the same time, across all chats (`Semaphore`). Progress is shown
   on the bubble as `Uploading(progress)`, and finished paths are remembered, so a retry uploads only
   what is missing.
3. **Commit:** `send_message` runs under the per-conversation send mutex, which keeps the user's order
   across message kinds.

Text and location messages skip steps 1–2, so they keep the synchronous ordering of ADR 0002.

- **Discarding:** a failed message can be retried or discarded. Discarding cancels the job and
  deletes the scratch files and the uploaded objects.
- **Cleanup:** after a successful commit, the scratch copies (compressed photos, thumbnails, the voice
  recording) are deleted.

### 4. Reading files: authenticated URLs for images, signed URLs for players
- **Images** (Coil):
  - `AsyncImage(model = MediaSource)` goes through `StoredMediaInterceptor` in `:shared`. It turns a
    `MediaSource.Remote(path)` into the stable authenticated Storage URL plus the user's
    `Authorization` header.
  - The memory and disk cache keys are the path, which never changes (decision 2), so photos are
    downloaded once and never re-signed.
  - `MediaSource.Local(uri)` loads the file on the device, so the sender sees their own photos without
    any download.
- **Players:** video and audio players cannot send headers, so `MediaRepository.playbackUrl` hands out
  signed URLs. They are valid for 6 h, cached, and reused while at least 30 min of validity remain.
- **Documents:** they are downloaded once into the cache (`downloads/<path>/<safe file name>`) and
  opened with the platform's default app (FileKit `openFileWithDefaultApplication`).

### 5. Voice messages
- **Recording format:** voice notes are recorded as AAC in `.m4a` on Android (`MediaRecorder`) and iOS
  (`AVAudioRecorder`). Desktop records WAV with Java Sound, because the JDK has no AAC encoder.
- **Sampling and limits:** `PollingVoiceRecorder` samples the input level every 100 ms for the live
  meter and the stored waveform. Recordings shorter than 1 s are discarded, and recording stops at
  15 min.
- **Permission and screen exits:** the microphone permission is requested at the moment the user
  presses the mic button. Leaving the screen cancels a recording, so nothing is sent behind the
  user's back.
- **Playback:** a single `AudioPlayer` per chat screen (ComposeMediaPlayer) plays one message at a
  time. It is created lazily, which keeps previews safe.

### 6. Locations: OpenStreetMap only
- **Tiles:**
  - The map is drawn by our own `OsmMap` in `core:ui`: Web Mercator math, with Coil loading the
    standard `tile.openstreetmap.org` tiles.
  - It sends an identifying `User-Agent` and `Referer` (`AppHttpIdentity`) and always shows the
    required "© OpenStreetMap contributors" attribution.
  - Coil caches the tiles. Nothing is prefetched or bulk-downloaded (tile usage policy).
- **Geocoding:**
  - Reverse geocoding and search use the public **Nominatim** API, with at most one request per
    second (serialized client), an identifying `User-Agent`, and results cached in an LRU cache.
  - Reverse lookups wait until the map has rested for 1 s.
  - Search runs only when the user submits the query, never while typing, because Nominatim forbids
    autocomplete.
- **Device position:**
  - **Android:** `LocationManagerCompat`, no Google Play Services.
  - **iOS:** `CLLocationManager`, through a small Swift bridge (Kotlin/Native cannot subclass the
    delegate).
  - **Desktop:** cannot locate the device and starts from the map.
- **Opening a location:** a received location opens a full-screen map. "Open in maps" hands it to the
  platform's maps app (`geo:` on Android, Apple Maps on iOS) and falls back to openstreetmap.org.
- **The screens and the bubble around this engine** (glass chrome over the map, the dropping pin,
  the device dot, the watermark attribution, night tiles) are [ADR 0021](0021-location-sharing.md).

None of this needs an API key, a billing account or a domain.

### 7. Chat UI
- **Composer:**
  - The attachment menu offers photos & videos, camera (mobile), documents and location.
  - Picked files are staged above the text field (at most 10). On send they become messages in a
    fixed order: all photos as one album, then each video and document on its own. The text becomes
    the caption of the first message.
- **Bubbles:**
  - One composable per kind, all fed with precomputed `MessageBodyUi`.
  - Rows get `contentType = "mine|peer:<kind>"`, so the `LazyColumn` reuses compositions per kind.
- **Media viewer:** photos and videos open full screen in a pager (`MediaViewerRoute`). Photos have
  pinch and double-tap zoom. Videos play only while their page is settled and pause when the app goes
  to the background.
- **Routes:** `MediaViewerRoute`, `LocationPickerRoute` and `LocationViewerRoute` are serializable
  `NavKey`s in `feature:chat:api`.

## Deviations from PROJECT_RULES.md

| Rule | Deviation | Reason |
| --- | --- | --- |
| §8.6 buckets `avatars`, `attachments` | Message files are in the bucket `chat-media` | The name says what it holds. `avatars` is unchanged. |
| §8.6 path `attachments/{conversation_id}/{message_id}/{file_name}` | `<conversation_id>/<sender_id>/<client_id>/<index>.<ext>` | The message id does not exist before the upload, but the client id does. The sender folder lets Storage RLS check uploads, and names without user input cannot be abused. |
| §8.6 "private files are displayed through signed URLs" | Images use authenticated URLs with an `Authorization` header. Signed URLs are only used for media players. | Stable cache keys (decision 4). Signed URLs change on every request and would defeat Coil's caches. |
| §8.6 "max 1920 px on the long edge" | 2048 px | Sharper on large phone screens; a 2048 px JPEG is still about 300–600 KB. |
| R-IMG-3 "Supabase Storage images use the supabase-kt `coil3-integration`" | Own `StoredMediaInterceptor` with `MediaSource` models | The integration's models are supabase-kt types, which must not reach UI modules (Supabase only in `core:network`/`core:data`). `MediaSource` also covers local files. |

`PROJECT_RULES.md` §8.6 and R-IMG-3 were updated to match. A new §8.7 records the OpenStreetMap
usage policy.

## Consequences

- **Free-plan limits:** Supabase allows 1 GB of Storage and 50 MB per file, and photos are compressed.
  Videos are not transcoded (see future work), so long videos fill the free quota fastest.
- **Losing access:** a participant who leaves a conversation loses access to its files, because the
  Storage policy checks membership on every read.
- **Desktop:** it has no camera capture, no video thumbnails and no device location. Every other
  feature works.
- **Nominatim:** its policy allows light use only. If the app grows beyond that, the repository
  interface allows switching to a self-hosted or paid geocoder without touching the UI.

## Future work

These are deliberately not part of this change:

1. **Message events / effects:** sending confetti, hearts and similar effects with a message
   (`MessageEvent`), played once for the receiver.
2. **Replies / quotes:** quoting an earlier message (`reply_to_id`, with a preview of the quoted
   message).
3. **Editing and deleting:** `updated_at` and `deleted_at` on `messages` ("edited" label, "this message
   was deleted" placeholder), plus deleting the Storage objects of deleted messages.
4. **Orphan Storage cleanup:** uploads whose message was never committed (the app was killed between
   upload and commit) stay in `chat-media`. A scheduled job (`pg_cron` + Edge Function) should delete
   unreferenced objects older than 24 h.
5. **Local-copy reuse:** the sender's device still has the original files. Mapping `remote path → local
   file` after sending would let the sender open their own videos and documents without downloading
   them.
6. **Video transcoding:** videos are uploaded as recorded. Client-side transcoding to H.264 720p
   (Media3 Transformer on Android, `AVAssetExportSession` on iOS) would cut size and upload time
   several times over.
7. **Cleanup of staged `picked/` copies:** files that had to be copied into the cache when picked (iOS
   documents, Android files without a known size) are only removed by the OS cache eviction. They
   should be deleted when the attachment is removed or the message is delivered.
