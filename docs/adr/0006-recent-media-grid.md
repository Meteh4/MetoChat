<!--suppress SpellCheckingInspection -->
# ADR 0006: Recent photos in the attachment panel

- **Status:** Superseded by [ADR 0025](0025-remove-recent-media-grid.md) — the grid, the
  `DeviceMediaLibrary` port and the photo-library permissions were removed on 2026-10-15.
- **Date:** 2026-10-12

## Context

The attachment panel ([ADR 0005](0005-message-actions.md)) opens in place of the keyboard with
four choices. Other messengers show the newest photos of the device right under these choices,
so a photo is sent with two taps instead of opening a picker. Showing them means reading the
device photo library, which neither Compose Multiplatform nor FileKit offers: FileKit only opens
the system pickers. Reading the library needs a runtime permission on Android and iOS, and on
Android it falls under the Google Play *Photo and Video Permissions* policy.

## Decisions

### 1. A `DeviceMediaLibrary` port in `core:domain`, platform adapters in `core:data`
- `DeviceMediaLibrary` lists the newest photos and videos (`recent`), loads small previews
  (`thumbnail`) and turns a chosen item into a `LocalFile` for sending (`toLocalFile`).
- Android: `MediaStore` query of images and videos, previews with `ContentResolver.loadThumbnail`
  (API 29+) or the legacy thumbnail APIs, files sent straight from their `content://` URI.
- iOS: `PHAsset` fetch, previews from `PHImageManager`, files copied into the cache with
  `PHAssetResourceManager` (iCloud downloads allowed, so a photo that is only in iCloud works).
- Desktop: `UnsupportedDeviceMediaLibrary`; the panel simply shows no recent photos.
- `LoadRecentDeviceMediaUseCase` (60 items) and `ImportDeviceMediaUseCase` wrap the port. Results
  are `AppResult<…, MediaLibraryError>` (`Unsupported`, `AccessDenied`, `Unavailable`, `Unknown`).

### 2. Previews go through Coil
`AsyncImage(model = DeviceMediaThumbnail(id))` is served by `DeviceMediaThumbnailFetcher` in the
app's image loader: it asks the library for a preview at the size Coil resolved, so previews are
memory-cached, cancelled when a cell leaves the screen and never decoded at full size. (Coil's own
`ContentUriFetcher` decodes MediaStore images at full size and does not handle videos.)

### 3. Access is asked for only when the user taps "Allow access"
- The panel never prompts on its own. Without access, it shows a card explaining the benefit with
  **Allow access**, and after a refusal **Open settings** (`rememberAppSettingsOpener`).
- `AppPermission.PhotoLibrary` requests `READ_MEDIA_IMAGES` + `READ_MEDIA_VIDEO` (+
  `READ_MEDIA_VISUAL_USER_SELECTED` on Android 14+), `READ_EXTERNAL_STORAGE` up to Android 12, and
  Photos read access on iOS. Any grant counts: partial access is a first-class state.
- **Limited access** (Android 14+ "select photos", iOS limited library) shows only the shared items
  with a **Manage** action (`rememberPhotoSelectionEditor`) to change the selection.
- The **system picker stays available** at all times (the "Photos & videos" choice and the
  "All photos" tile), so users who decline the permission lose nothing.
- The panel reloads when it opens and when the app returns to the foreground while it was shown
  (the user may have changed access in the settings).

### 4. Selection stages attachments
Tapping a photo stages it as an attachment above the composer (the panel stays open for more);
tapping it again removes it. The cell shows its position in the selection. `StagedAttachmentUi`
keeps the library id it came from, so the selection is derived from the staged attachments and
can never disagree with them. Items being prepared (iCloud downloads) show a spinner and ignore
further taps.

## Consequences

- **Google Play:** the release needs the *Photo and Video Permissions* declaration in the Play
  Console, explaining that the in-app recent photos grid is a core messaging feature. Should the
  declaration be rejected, removing the two `READ_MEDIA_*` permissions from the manifest disables
  the grid (the library then reports `AccessDenied`) and the system picker keeps working.
- iOS needs `NSPhotoLibraryUsageDescription` in `Info.plist`.
- No new dependencies: the adapters use platform APIs only.
- Desktop keeps the panel without the grid.
