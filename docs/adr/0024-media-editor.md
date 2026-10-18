<!--suppress SpellCheckingInspection -->
# ADR 0024: The media editor — previewing, ordering, editing and captioning photos before they are sent

- **Status:** Accepted (the recent-strip entry point described below — the numbered multi-select
  and the round continue button — went with the recent photos grid in
  [ADR 0025](0025-remove-recent-media-grid.md); the pickers and the staged tiles remain)
- **Date:** 2026-10-15

## Context

Picking photos ended in a row of 72 dp tiles above the composer. There was no way to see a photo
large before sending it, to crop one that was framed badly, to write on it, to put the album in
order, or to choose how much it is compressed. Every messenger people compare the app with opens
a full-screen editor the moment media is picked: WhatsApp's has crop/rotate, HD, text, drawing,
a strip of thumbnails that doubles as the pager's indicator, long-press reordering and a caption
field at the bottom.

The user's brief: that screen, in the app's design language and architecture — the glass chrome
of the map and sticker screens, the composer's own field for the caption — with nothing added
beyond what WhatsApp does unless asked. Agreed before building: the recent strip keeps its
numbered multi-select and gains a round "continue" button; gallery and camera results open the
editor directly; and a tap on a staged tile opens it too. The editor provides crop presets, rotate and flip; pen, marker
and eraser with undo/redo; text in a palette with plain, pill and outline styles; and HD per photo.
Videos are previewed, ordered and captioned, but not edited.

## Decisions

### 1. Edits are data, kept in the photo's own frame, and rendered once on Done

A photo's edits are `ImageEditsUi` (`feature:chat:impl`, `ui/model`): quarter turns, a mirror, a
normalized crop rectangle, strokes and texts — all in **source coordinates**, the frame of the
photo as decoded, independent of how it is shown. A stroke's points and a text's center are
fractions of the photo's width and height; a stroke's width and a text's size are fractions of
the shorter side, so the same edits draw identically on a 300 px thumbnail and a 2048 px render.
`StickerOrientation` ([ADR 0022](0022-stickers.md)) maps the frame to and from the screen;
`ImageEditGeometry.kt` holds that math once.

Editing is non-destructive: the editor works on a copy (`ImageEditState`, with an undo/redo
history of fifty steps), and the picked file is kept as `StagedAttachmentUi.original`. On Done
the edits are baked by `renderEditedPhoto`: the photo is decoded at the size the app sends
(`MessageLimits.MAX_IMAGE_DIMENSION`), drawn through the very `drawEditedPhoto` the canvas shows,
and encoded with the platform's encoder (JPEG q95, PNG when the source is PNG) into
`cacheDir/edited/<uuid>/<name>`. `ApplyImageEdits` then swaps the staged file for the render while
remembering the edits. Reopening the editor starts from them; undoing everything (`ClearImageEdits`)
puts the original back. Nothing else in the pipeline changed: `MessagePreparer` receives a file.

### 2. One screen, two modes, one state in the view model

`MediaEditorUi` in `ChatUiState` is only *which file has focus* (and a revision, so focusing the
same file again still scrolls to it). Everything else — the pager page, the editing mode, the
tool, the text being typed — is screen state, as the sticker editor's is. The view model owns the
list (`OpenMediaEditor`, `CloseMediaEditor`, `RemoveAttachment`, `MoveAttachment`,
`ApplyImageEdits`, `ClearImageEdits`, `SetAttachmentQuality`); sending clears the editor with the
files, and removing the last photo or video closes it. Files picked while the editor is open are
focused in it.

`MediaEditorScreen` hosts `MediaEditorPreview` (the pager, the strip and the caption) and, per
photo, `ImageEditScreen` (the canvas and the tool card) in an `AnimatedContent`. The preview reuses
the media viewer's pages — `ZoomablePhoto` and `VideoPage` — so what is about to be sent looks
like what was sent, and the chrome is the `FloatingTopBar` / `FloatingCard` glass of the
map and sticker screens over a black backdrop. Pages keep clear of the chrome: a whole photo is
always in view, unlike the viewer where the chrome fades.

### 3. The caption is the composer's text

The caption field is `MetoMessageField` fed with the composer's `TextFieldState`. What was typed
in the chat before picking is already the caption; a caption typed in the editor and left by
closing it waits in the composer. There is no second draft to reconcile, and sending from the
editor is `SendMessage(text)` — the same action, the same `buildDrafts`, the same album.

### 4. The strip is the pager's indicator, its remote and its order

Thumbnails of 56 dp sit in a `LazyRow`: the current one wears the primary ring and a bin, a tap on any
other scrolls the pager, and a tap on the current removes it (the user's brief). A long press lifts it
to be dragged into a new place (`StripDragState`: the lifted tile's translation is worked out
against where the list currently lays it out, so a move needs no catching up and the other tiles
`animateItem`). The leading "+" tile opens the media picker. A move from the strip is a move among
all staged files: the view model's list may also hold documents, so the screen translates the
strip's index into the index of that media file in the full list.

### 5. Quality is a per-photo choice carried in the draft

`ImageQuality` (`core:model`) is `Standard` (2048 px, q82 — the previous behavior) or `High`
(4096 px, q92). It is chosen per photo with the HD button in the top bar and travels as
`MessageDraft.Images.qualities` (uri → quality, standard omitted) to `MessagePreparer`, which
picks the size and quality per file. An edited photo is rendered at 2048 px before it is
compressed, so HD on an edited photo keeps the lighter compression but not the larger size — a
documented limit, not a bug.

### 6. Rendering is platform-thin

Compose draws the render (`ImageBitmap` + `CanvasDrawScope`, density 1); only encoding is
`expect`/`actual`: `Bitmap.compress` on Android, Skia's `Image.encodeToData` on JVM and iOS. Android
asks Coil for a software bitmap (`allowHardware(false)`) for the render only; the on-screen painter
stays hardware-backed. No new library.

## Alternatives considered

- **Editing destructively, file to file** — rejected: no undo across sessions of the editor, and
  every reopen would recompress the JPEG.
- **Keeping edits in screen coordinates** — rejected: a crop after a stroke, or a rotation after a
  text, would have to re-project everything; source coordinates make the turns free.
- **A separate caption state for the editor** — rejected (decision 3): two drafts of one message.
- **`coil-video` for video thumbnails** — not added: a video picked from the recent strip already
  has the library's thumbnail (`DeviceMediaThumbnail`); one from the file picker shows a video glyph
  on a dark tile. The dependency and the image-loader wiring in `shared` were not worth a thumbnail.
- **A reorderable-list library** — rejected: the strip holds at most ten tiles of one size, and
  the drag is sixty lines.
- **Editing videos (trim, mute)** — out of scope by agreement; the video pages are the viewer's.

## Consequences

- `feature:chat:impl` gains `ui/attachment/editor/` (geometry, state, drawing, crop, gestures,
  canvas, chrome, panels, text entry, renderer, the preview, the strip, the caption bar and the
  host). It also adds `RenderedImageEncoding` actuals in `androidMain` and `skikoMain`, plus five icons in
  `core:designsystem` (`Title`, `Draw`, `Hd`, `AddPhoto`, `ArrowForward`).
- `StagedAttachmentUi` carries `original`, `edits` and `quality`; its `key` is the picked file's
  uri whatever is done to it, so tiles, the pager and the strip keep their identity through an edit.
- The media editor has a toast host of its own (`mediaToastState`), like the sticker editor: a
  failure about the staged files while it is open is shown on it, never under it.
- Telephoto's `zoomable` is now used by the media viewer *and* the media editor's preview, through
  the viewer's `ZoomablePhoto` (PROJECT_RULES §4 updated).
- Rendered copies live in `cacheDir/edited/` next to `cacheDir/picked/`; the OS may clear both.
