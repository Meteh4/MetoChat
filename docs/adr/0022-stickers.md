<!--suppress SpellCheckingInspection -->
# ADR 0022: Stickers — GIFs, a full-screen editor, and a picker in the house style

- **Status:** Accepted
- **Date:** 2026-10-15

## Context

The sticker library of [ADR 0012](0012-sticker-library-backup.md) was sound underneath — offline
first, privately backed up — and rough on top:

- **The picker was a form.** Packs in a dropdown, stickers in a plain grid with a "Remove" text
  button under each, the app's own stickers in a `FlowRow` at the bottom, a backup note, and
  `OutlinedTextField` dialogs. Nothing of the glass sheets the rest of the app had settled on
  ([ADR 0017](0017-profile-editing.md) to [ADR 0021](0021-location-sharing.md)). There was no way
  to find a sticker sent yesterday, no way to rename a pack, and no way to keep a sticker a
  friend had sent.
- **The editor was a sheet with a fixed canvas.** Brushes at one scale, no zoom, no way to turn
  a photo that arrived sideways, no undo, and the automatic cutout replaced the picture instead
  of becoming an edit.
- **GIFs were refused.** The server allowed `image/png` and `image/webp` only, in the backup
  rows, the bucket and `send_message`; the client agreed. Animated WebP worked, but no device
  produces animated WebP — people have GIFs.

The user's brief: bring every sticker part in line with the rest of the app, give the editor
fine control ("zoom in / zoom out" and what a professional editor has), let GIFs be stickers, and
add what a professional messenger has around stickers — without bending the architecture.

## Decisions

### 1. One list of sticker formats, and GIF is on it

`StickerFormats` (`core:model`) is the single list of what a sticker may be — PNG, WebP, GIF —
with the size cap (5 MiB, the bucket's `file_size_limit`), the longest side (512), the frame
budget (90) and the pixel budget an animated sticker may hold while it plays. The library, the
backup synchronizer and `MessagePreparer` all read it, so a format is never accepted in one place
and refused in the next. The database mirrors it: `20261022120000_gif_stickers.sql` widens the
`sticker_pack_items` type and path constraints, the `sticker-library` bucket and `send_message`
to `image/gif`, and nothing else — a GIF travels as itself, end to end.

### 2. Animations are normalized on the way in, never on the way out

`StickerAnimationNormalizer` (`core:data`, ImageKodec) sees every file that enters a pack —
picked from the device or saved from the editor — through `StickerFileImporter`. A still, or an
animation inside the budget, is kept byte for byte (a transparent WebP stays WebP). An animation
beyond it is decoded, thinned to at most 90 frames whose delays add up to the same duration,
scaled to the largest side the pixel budget allows, and written back as a GIF, the one animated
format the pure-Kotlin codecs write with transparency. Sources beyond 600 frames or 24 Mpixel
are refused as `AnimationTooLong` rather than decoded; a file that cannot be made to fit leaves
nothing on disk. Everything that shows a sticker — the bubble, the picker cell, the preview —
therefore plays what it is given without a budget of its own, and `AnimatedStickerImage`'s limits
and cache are sized to the same numbers.

### 3. Recent stickers are a device-local list

`sticker_recent_uses` (Room 11, `MIGRATION_10_11`) keeps the last 24 stickers sent from this
device, newest first, as `StickerRef`s — a pack sticker by pack and sticker id, a bundled one by
its id. `SendSticker` carries the ref it was picked from and the view model records the use after
sending. The picker's Recent section is `observeRecentStickers()` filtered against the live
packs, so a sticker whose pack is gone leaves the list with it. The list is deliberately not
backed up: it is a convenience of the hand that sent them, not part of the library.

### 4. The editor is a full screen in the language of the map screens

`StickerEditorScreen` replaces the editor sheet. The photo on an edge-to-edge checkerboard is the
backdrop (`metoBackdropSource`), and everything over it is the chat's floating glass chrome
(`FloatingTopBar`, `FloatingTitlePill`, `FloatingCard` — the map screens' chrome of ADR 0021,
generalized in `ui/component/FloatingChrome.kt`). That chrome provides back, title and undo/redo on top; round zoom
buttons with a level readout at the right edge; and the bottom card with the tool hint, the brush
size, the tool row and the button that leads to saving. Back asks before edits are thrown away.

Inside:

- **Viewport.** `StickerEditorGeometry` maps the image, its orientation (turn and mirror) and a
  1×–8× zoom onto the canvas; pinch and double tap zoom around the finger, the buttons step by
  1.5×, a Move tool pans with one finger and a drag outside the image always pans. The brushes
  paint in source pixels, so zoomed in they paint finer — the fine control the brief asked for.
- **Edits as a mask.** Erase and Restore paint a mask multiplied into the source alpha at draw
  time; Crop drags a frame with a 5 % minimum. The automatic cutout (`RemoveStickerBackground`,
  the device segmenter) arrives as `StickerEditorUi.cutout` and is applied as a mask stroke like
  any other edit, so it can be undone and refined instead of replacing the picture. The segmenter
  works on stored pixels, so its result is turned the way the photo was decoded. Undo and redo
  keep 24 steps.
- **Tools are a tool row.** `MetoLabeledIconButton` gained `selected` (R-COMP-50): the active
  tool keeps its disc lit, wears its own color and is announced; rotate, flip and the automatic
  step stay plain actions in the same row.
- **Saving is a sheet.** `StickerSaveSheet` renders the finished 512² sticker with the very code
  that exports it (`renderEditedSticker`), offers the white outline as a toggle and takes the
  name; the file is saved as PNG through the importer like any other. On success the editor
  closes, the picker comes back open on that pack and says so.

### 5. The picker is a glass sheet with a shelf of covers

`StickerPickerSheet` (`ui/sticker/picker/`) is a `MetoGlassModalBottomSheet` at the sheets' 0.88
height with `ChatSheetHeader` — the header the poll and save sheets share, now one composable —
and under it:

- **The shelf** (`StickerShelf`): Recent, Included (the app's own stickers), the user's packs with
  their first sticker as the cover, and New pack — each the attachment panel's lit disc with a caption
  (`MetoLabeledIconButton`, or `PackCover` drawn to match), the open one ringed in its color.
- **The section** (`StickerSectionPage`): a `MetoSectionCaption` with the count and, for a pack,
  the `MoreVert` menu (`MetoDropdownMenu`: Rename, Delete), over an adaptive grid of 84 dp cells
  (`StickerGrid`). A pack's first two cells are its actions — From photo, Import files — as lit
  discs, so adding is where the stickers are. Empty sections explain themselves in place of the
  cells; when there are no packs at all the sheet's subtitle says how to start.
- **A tap sends, a long press previews.** `StickerCell` shrinks under the finger and ticks on a
  long press, which opens `StickerPreviewDialog`: the sticker at twice its size, playing, with
  where it lives, Send, and Remove for a pack sticker. There is no "Remove" under every cell.
- **Packs are managed in dialogs.** `PackNameDialog` (create and rename, `MetoTextField`, the
  repository's 40-character cap enforced in the field, Done confirms) and `DeletePackDialog`
  (destructive, in `error`). A pack created from the sheet opens as soon as it appears; the
  open section survives configuration changes by its key and falls back when its pack is deleted.
- **The sheet hosts its own toasts** (`MetoToastHost` inside the sheet, R-COMP-43), the same
  state the editor shows; `ChatDestination` routes sticker feedback there while either is up and
  to the screen otherwise. Imports, removals and saves now report success
  (`StickersImported` with a count and how many files were skipped, `StickerRemoved`,
  `StickerSaved`, `StickerAddedToPack`); failures keep their `StickerLibraryError` texts.

### 6. A received sticker can be kept

Tapping a sticker bubble (`StickerBody.onOpen`, enabled like the media bodies) opens
`StickerMessageSheet`: the sticker large — from the bubble's loaded bytes when it has them, so a
GIF plays — and the user's packs as `MetoSettingTile`s to keep it in, plus a tile that starts a
new pack. `SaveStickerToPack` takes the message's bytes (the bounded sticker cache first, else
`LoadImageBytesUseCase`), sniffs their type from the header (`stickerMimeTypeOf`, ImageKodec —
the message's declared type is not trusted for what is written into the library), and saves them
through the importer under that type so a GIF stays a GIF. The app's own stickers only say
where they already live.

## Consequences

- **Apply `supabase/migrations/20261022120000_gif_stickers.sql`** (`supabase db push`) before
  using this version: without it the backup rejects GIF rows and objects, and `send_message`
  refuses GIF stickers. Room moves to version 11 with a real migration (the recent-uses table).
- New in the design system: `MetoLabeledIconButton(selected)` (R-COMP-50) and sixteen editor
  icons. New in the chat feature: `FloatingTopBar` / `FloatingTitlePill` / `FloatingCard` (the
  map chrome of ADR 0021 under their general names), `ChatSheetHeader`, `stickerMimeTypeOf`.
- `ChatAction.SendSticker` gains an optional `ref`; `RenameStickerPack` and `SaveStickerToPack`
  are new actions; `ChatUiState.recentStickers` is new. `MessageCallbacks.onOpenSticker` is new.
- The picker's cells read their files once the grid rests and play animations in place; a pack of
  many GIFs costs decoded frames while it is open, bounded by the per-sticker budget and the
  shared decode cache.
- GIF export is 1-bit alpha: an animation the normalizer re-encodes loses soft edges (pixels under
  50 % alpha become transparent, the rest opaque). Stills are never re-encoded, so a PNG or WebP
  sticker keeps its anti-aliased edge.
- Not done, proposed for later:
  - **Sticker search** (names are stored; a search field over the open pack is a small addition).
  - **Reordering** within a pack (positions exist, drag-to-reorder does not).
  - **Sharing a pack** between accounts (the backup is private by design — a share would be a new
    public path with its own policy).
  - **A sticker suggestion row** above the keyboard from the recent list when the composer holds an
    emoji.
  - **Animated WebP export** from the editor (the codec writes only still WebP today).
