<!--suppress SpellCheckingInspection -->
# ADR 0008: A conversation-wide media viewer

- **Status:** Accepted
- **Date:** 2026-10-09

## Context

Tapping a photo or video opened a full-screen viewer that showed only the files of that single
message. It had a close (X) button, handwritten pinch zoom, and no actions. Users expect what
other messengers offer:

- swiping through **every** photo and video of the chat, with older ones to the right;
- a top bar showing who sent the file and when ("Aynur", "3 October, 16:57");
- a back arrow, plus an overflow menu with save, share, rotate and delete;
- a reply field, so the user can answer a photo without leaving the viewer;
- smooth, natural zoom.

## Decisions

### 1. The viewer is a live view of the conversation's messages

- **Route.** `MediaViewerRoute(conversationId, clientId, position)` names the tapped file
  instead of carrying a list of files. The route stays small and serializable, and it still
  works when restored after process death.
- **Building the media list.** `ObserveConversationMediaUseCase` maps the message timeline (the
  same offline-first stream the chat uses) to `ConversationMedia`:
  - every photo and video, newest first;
  - unconfirmed messages come first;
  - an album lists its files from the last one to the first.
  Because of this, the viewer works offline. New media, deletions and confirmations appear
  while it is open, and it can never disagree with the chat.
- **Paging.** Pages are newest first in a `HorizontalPager` with `reverseLayout = true`, so
  swiping to the right shows older media. Older pages are appended at the end, so the current
  page never moves.
- **Loading older media.** When the user is within 3 pages of the oldest one, older *messages*
  are loaded page by page with `LoadOlderMessagesUseCase`. These pages are shared with the
  chat. Loading stops in three cases:
  - a failure, until the next swipe;
  - 40 pages in a row without media;
  - the start of the conversation.
  This keeps it from looping.
- **When the opened file is missing.** If the opened file is not among the loaded messages
  (e.g. after process death), up to 10 older pages are tried. After that, the newest file is
  shown.
- **Page keys.** Pages are keyed `"clientId:position"`. The client id survives the server's
  confirmation, so a page keeps its state when its message is confirmed.

### 2. Telephoto for zoom

Photos use `me.saket.telephoto:zoomable` 0.19.0 (Apache 2.0, Kotlin Multiplatform: Android, iOS,
desktop). It provides:

- pinch zoom;
- double tap, and one-finger zoom (double tap and drag);
- flings with rubber banding at the edges;
- mouse-wheel zoom on desktop;
- correct cooperation with the pager: while zoomed in, a swipe pans the photo, and it moves the
  pager only once the photo's edge is reached.

`ZoomableContentLocation.scaledInsideAndCenterAligned` uses the photo's size (from the
attachment, or from the decoded image) for the zoom bounds.

The alternatives were weaker:

- Our previous `detectTransformGestures` code fought the pager and had none of the above.
- `zoomable-image-coil3` is Android-only.

### 3. Actions

- **Save.** A `DeviceMediaSaver` port lives in `core:domain`, and `FileKitDeviceMediaSaver` in
  `core:data` implements it with FileKit's `saveImageToGallery` / `saveVideoToGallery`:
  - Android: MediaStore;
  - iOS: Photos;
  - desktop: the Pictures / Videos folder.

  `SaveMediaToDeviceUseCase` first downloads remote files to the cache. The download is reused
  later for sharing.

  `AppPermission.SaveMedia` is requested only when the user taps Save. It asks for
  `WRITE_EXTERNAL_STORAGE` on Android 9 and older (declared with `maxSdkVersion="28"`) and for
  add-only Photos access on iOS (`NSPhotoLibraryAddUsageDescription`). Android 10 and newer need
  no permission at all.
- **Share.** The viewer downloads the file to the cache and opens FileKit's share sheet on
  Android and iOS. Desktop has no share sheet, so the option is hidden there.
- **Rotate.** Rotation is view-only and is not saved: the photo or video turns by quarter turns
  with an animation, scaled so it still fits the screen, and the zoom bounds follow the rotated
  size.
- **Delete.** The viewer reuses the chat's deletion dialog and use cases ([ADR 0005](0005-message-actions.md)).
  Deleting a photo of an album deletes the whole message, and the dialog says so.
- **Reply.** The app's message field sits at the bottom, above the navigation bar and the
  keyboard. The reply quotes the message, and its thumbnail is the photo the user replied to.
  After sending, the viewer closes, back to the chat.

### 4. Performance

- **Neighboring pages.** Pages next to the visible one are composed only when swiped to
  (`beyondViewportPageCount = 0`).
- **Videos.** A video's streaming URL is fetched when its page first shows. A video plays only
  while its page is the settled one, and pauses when the app goes to the background.
- **Top bar and reply field.** These read the current page themselves, so swiping recomposes
  only them and not the pager.
- **Photo decoding.** Photos decode at most at `MessageLimits.MAX_IMAGE_DIMENSION`. This is
  sharp enough to zoom, yet bounded for large originals that are still being sent.

## Consequences

- One new dependency (`me.saket.telephoto:zoomable`), used only in `feature:chat:impl`.
- Old Android versions get a new permission (`WRITE_EXTERNAL_STORAGE`, up to API 28), and iOS
  gets a new `Info.plist` key.
- Opening a file far back in the history loads the messages in between. The chat shares this
  cache, so going back to the chat costs nothing.

## Addendum (2026-10-19, [ADR 0031](0031-video-zoom-and-ios-media-playback.md))

Videos now zoom like photos, through the shared `rememberMediaZoom` — the zoom bounds are the
video's fit box — and the tap that toggles the chrome is `zoomable`'s click. On iOS the video
canvas is the app's own (`VideoCanvas`), sized from the video's live size, because the library's
surface sizes a 16:9 canvas from a state value that never updates.
