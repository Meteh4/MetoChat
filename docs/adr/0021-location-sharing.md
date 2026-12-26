<!--suppress SpellCheckingInspection -->
# ADR 0021: Location sharing — the map as a backdrop, a pin that drops, and a quiet attribution

- **Status:** Accepted
- **Date:** 2026-10-15

## Context

Locations arrived with the OpenStreetMap engine of [ADR 0003 §6](0003-media-messages.md) and a
first-pass UI around it. The engine held up; the UI did not belong to the app:

- **The picker was a form.** A Material `TopAppBar`, an outlined search field, the map in the
  middle, a `Surface` with a bare `Button` under it — none of the floating glass chrome the chat,
  the media viewer and the sheets ([ADR 0017](0017-profile-editing.md) to
  [ADR 0020](0020-polls.md)) had settled. Its three buttons were tinted glass over a map that
  offered no backdrop, so they were flat discs in a container color.
- **The bubble was a map with a line of text under it**, no icon, no hierarchy, the full address
  on two lines.
- **The attribution shouted.** "© OpenStreetMap contributors" sat in a 75 % surface-colored
  `Surface` of `labelSmall` text, the largest thing on a 280×150 bubble map, and the same size on
  the full screen. The tile policy requires the credit; it does not require it to be loud.
- **The map ignored the theme.** Day tiles in a dark chat glared.

## Decisions

### 1. The map is the backdrop; everything over it is the app's glass

Both map screens (`LocationPickerScreen`, `LocationViewerScreen`) are a full-bleed `OsmMap` inside
a `Modifier.metoBackdropSource` box, and every control is a *sibling* of that box under
`LocalMetoBackdropState` — never part of the map's content, because Haze cannot sample an ancestor
of the glass. The chrome is the media viewer's: a round glass back button and a pill at the top
(`MapTopBar`, `MapTitlePill`), round glass buttons at the bottom-end (`MapControls`, the chat's
scroll-to-bottom button; the locate button tinted `primaryContainer` as the map's main action),
and a glass card at the bottom (`MapCard`: the sheet's `extraLarge` shape, `chromeTint`, fully
blurred, `formMaxWidth`). *Since [ADR 0022](0022-stickers.md) the top bar, the pill and the card
are `FloatingTopBar`, `FloatingTitlePill` and `FloatingCard` in `ui/component/FloatingChrome.kt`,
shared with the sticker editor; the map screens keep `MapControls`.* The card measures itself and lifts the attribution above it
(`OsmMap(attributionInsets)`), and the screen's toasts are hosted above the card (R-COMP-43).

In the picker the search is the chat search bar's glass pill (`PlaceSearchField`). Focusing it or
having results opens an opaque `Surface` panel under the top row (`PlaceSearchPanel`) with the
results as `MetoSettingTile`s under a `MetoSectionCaption`, a hint before the first search,
shimmer tiles while it runs and "No places found." after an empty one. The panel is opaque, so it
provides `LocalMetoBackdropState = null` and its tiles are the flat ones of a sheet. The card and
the map buttons leave while the panel is up; the back button and the system back gesture
(`NavigationBackHandler`) close the panel before they close the screen. Search still runs only on
submit (Nominatim forbids autocomplete); the keyboard hides when it does, so the results are seen.

### 2. A place is introduced like every subject in the app

The card, the bubble and the result tiles all say a place the same way: `MetoIconDisc`
(new, R-COMP-49 — the lit disc extracted from `MetoSettingTile`) in `MetoAttachmentColors.Location`
with `LocationOn`, the place's **name** as the title and the **rest of its address** under it.
A location is sent with the address the sender saw (`place.address ?: place.name`); the receiving
side splits that label at its first comma into name and rest, falling back to the coordinates
("41.286700, 36.330000", six decimals, the same text that is copied). While the picker is looking
the pin's address up, two shimmer lines stand in for the texts (`PlaceHeading(isLoading)`), and
when nothing is named there the title is "Pinned location" over the coordinates.

When the pin stands on the device — `isAtDeviceLocation`, within 25 m by the new
`GeoPoint.distanceTo` (haversine, `core:model`) — the disc turns the device's blue with
`MyLocation` and a "Your location" caption sits over the name, so sending where you are and
sending a spot next to it read differently.

### 3. The pin lifts and drops; the device is a blue dot

`MapPin` is drawn, not an icon: a teardrop with a white dot, a fixed saturated pin red (map
iconography, not a theme semantic, so it reads the same on every tile) and a soft elliptical
shadow at the tip. Its tip is at the center of its own box, so a box centered on the map or an
`OsmMapMarker` points exactly at the spot. `OsmMapState.isMoving` (set by `OsmMap` from the
camera, cleared 160 ms after it rests) lifts the picker's pin 10 dp and shrinks its shadow; the
drop plays a selection tick. Only the small `CenterPin` composable reads `isMoving`, so the
screen never recomposes for it (R-MOT-4). `DeviceLocationDot` is the blue dot of every map
(white ring, faint halo that swells once on arrival), placed with `OsmMapMarker` at
`LocationPickerUiState.deviceLocation`, which `LocateDevice` now records.

### 4. The camera flies when it is near, jumps when it is far

`OsmMapState.animateTo` glides to a point within 1.5 screens and one zoom level — a re-center on
the device, "Back to the location" in the viewer — and jumps otherwise: a long flight would
stream the tiles of every level and place on the way, which the tile policy frowns on. The flight
is a child job; a finger on the map or a newer flight cancels it where it is. `MoveCamera` carries
`fly`, true only for the device location; a picked search result still jumps, so the ViewModel's
"keep the picked name when the camera arrives" rule is untouched.

### 5. The attribution is a watermark, in full

`OsmAttribution` is small light text in a translucent black pill at the bottom-start corner,
legible over light and dark tiles alike: 10 sp on the full map, where it links to the copyright
page; 8 sp (`compact`) on the still map of a bubble, where it is not a link of its own because the
whole card is a button that opens the full map, which carries the link. The text is always the
complete "© OpenStreetMap contributors" (PROJECT_RULES §8.7).

### 6. Night tiles from day tiles

In a dark theme `OsmTileLayer` draws the standard tiles through one `ColorFilter.colorMatrix`:
invert, hue-rotate 180° (so water stays blue and parks green), brightness 0.95 and contrast 0.9
folded into a single 5×4 matrix. Paper becomes near-black (≈13) and ink near-white (≈231),
nothing is pure black or blinding, and no second tile set is requested. Tiles arriving from the
network also fade in (`crossfade`); cached ones show at once.

### 7. The bubble

`LocationPreview` is the still map (280×150, zoom 15, compact attribution, the same pin) over a
`surfaceContainerLow` row with the disc, the name, the rest of the address or the coordinates and
a chevron, inside the bubble's media shape as before. One tap anywhere opens the viewer.

## Consequences

- New public API in `core:ui`: `OsmMap(attributionInsets)`, `OsmAttribution(compact)`,
  `OsmMapState.isMoving` and `animateTo`. New in `core:model`: `GeoPoint.distanceTo`. New in the
  design system: `MetoIconDisc` (R-COMP-49); `MetoSettingTile` draws its disc with it, unchanged
  in look.
- `LocationPickerUiState` gains `deviceLocation` and `isAtDeviceLocation`; `MoveCamera` gains
  `fly`. No schema or RPC change; no migration.
- `DeviceLocationProvider` still returns a bare `GeoPoint`, so there is no accuracy ring around
  the blue dot; adding one means the provider returning accuracy on Android (`Location.accuracy`)
  and iOS (`horizontalAccuracy`, through the Swift bridge).
- Not done, proposed for later:
  - **Live location** (a message kind that updates for a chosen duration — a schema and a
    background-location story).
  - **Distance to the place** in the viewer (`distanceTo` is ready; it needs the device location on
    that screen and its permission).
  - **Nearby places** in the picker (Nominatim has no nearby endpoint; Overpass would be a second
    OpenStreetMap service with its own policy).
  - **Recent places** (a small local table).
