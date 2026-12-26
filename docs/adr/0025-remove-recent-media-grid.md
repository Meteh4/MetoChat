<!--suppress SpellCheckingInspection -->
# ADR 0025: Removing the recent photos grid — the attachment menu alone, no photo-library permission

- **Status:** Accepted (supersedes [ADR 0006](0006-recent-media-grid.md))
- **Date:** 2026-10-15

## Context

[ADR 0006](0006-recent-media-grid.md) put the newest photos of the device under the attachment
choices: a keyboard-height panel with a `MediaStore` / `PHAsset` grid, its own permission card,
limited-access handling and a Coil fetcher for the previews. Behind it stood a vertical slice of
its own — `DeviceMediaLibrary` with three platform adapters, two use cases, four model types, an
`AppPermission`, a photo-selection editor on two platforms — and the Google Play *Photo and
Video Permissions* declaration that `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` require.

With the media editor of [ADR 0024](0024-media-editor.md) the system photo picker became the
better path: "Photos & videos" opens the picker, the picks open the editor at once, with
cropping, drawing, text, ordering and a caption. The grid had become a second way to the same
screen, one that costs a runtime permission, a Play declaration and the only code in the app
that reads the user's whole library. The user asked for it to go: "the user can already do this
by tapping the photo picker; it is no longer a necessary part".

## Decisions

### 1. The attachment button opens the choices, and only the choices

The paperclip toggles the `AttachChoices` row in the composer's glass header — the lit discs,
one per attachment kind — and turns into a close button while the row shows. There is no panel under
the composer anymore: the keyboard stays where it is, nothing replaces it and nothing slides in
its place, so the message list does not move when the menu opens. A choice closes the row and
opens its picker or sheet; focusing the field, a back press, starting a recording, opening the
search or the media editor close it too. `AttachPanelState` (`Closed` / `Open` /
`YieldingToKeyboard`) and its keyboard-height bookkeeping are gone with the panel.

### 2. The whole slice goes, not only the grid

Nothing else read the device library, so the port and everything built for it were removed
rather than left as dead code: `DeviceMediaLibrary`, its Android, iOS and desktop adapters,
`LoadRecentDeviceMediaUseCase`, `ImportDeviceMediaUseCase`, `DeviceMedia`,
`DeviceMediaThumbnail`, `RecentDeviceMedia`, `MediaLibraryAccess`, `MediaLibraryError`,
`DeviceMediaThumbnailFetcher` in the image loader, `AppPermission.PhotoLibrary`,
`rememberPhotoSelectionEditor`, `RecentMediaUi`, `PhotoLibraryAccess`, the `libraryId` of a staged
attachment, the recent-media actions, state and effect of the chat contract, their strings and
tests, and the continue button ADR 0024 had added to the panel. `DeviceMediaSaver` (saving to
the gallery, ADR 0008) is unrelated and stays.

### 3. No photo or video read permission in the manifest

`READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_VISUAL_USER_SELECTED` and
`READ_EXTERNAL_STORAGE` were declared for the grid only. The system photo picker and the camera
need none, so they were removed, together with `NSPhotoLibraryUsageDescription` on iOS (the picker
is `PHPickerViewController`; saving keeps its add-only `NSPhotoLibraryAddUsageDescription`). The
app no longer falls under the Play *Photo and Video Permissions* policy and no longer has a
declaration to maintain. R-PERM-4 now says so: a feature that needs a read permission is an ADR
first.

### 4. Video thumbnails in the media editor

A video picked from the grid carried the library's thumbnail into the editor's strip; a video from
the picker never did. All videos now show the dark tile with the video glyph (the page itself
plays the video), as ADR 0024 already described for picked videos. Decoding a frame for the tile
would need `coil-video` (Android only) or a player per tile — not worth it for a 56 dp thumbnail.

## Alternatives considered

- **Keeping the grid but hiding it** — rejected: hidden code still carries the permission, the
  declaration and the maintenance; the user asked for the part to go.
- **Keeping the panel as an empty keyboard-height sheet for the choices** — rejected: the choices
  already live in the header; a panel with seven buttons in it would hide the keyboard for nothing.
- **Hiding the keyboard when the menu opens** (as WhatsApp does) — rejected for now: the row is
  two lines of discs above the field; keeping the keyboard avoids two layout animations in a row
  and keeps the caption the user was typing in view.

## Consequences

- One fewer runtime permission, no Play declaration, and no code path that enumerates the user's
  library. Reviewers can check the manifest: the only storage-related permission left is
  `WRITE_EXTERNAL_STORAGE` for Android 9 and older, used by Save.
- `ChatMediaUseCases` lost two members; Koin resolves the rest unchanged. `createMetoImageLoader`
  takes the media repository only.
- `core:model` and `core:domain` shrink by the media-library types; nothing in the database, the
  RPCs or the Edge Functions is involved.
- The `AttachChoices` previews moved to `AttachChoicesPreviews.kt`; the attachment panel previews are
  gone with the panel.
