# MetoChat — Component Authoring Rules

> Binding rules for creating, changing and reviewing reusable Compose components.
> They supplement [PROJECT_RULES.md](../../PROJECT_RULES.md); where the two disagree,
> `PROJECT_RULES.md` wins and the conflict is fixed here, or justified in an ADR
> under `docs/adr/`. The keywords **MUST**, **MUST NOT** and **SHOULD** are to be
> interpreted as in RFC 2119 (see PROJECT_RULES.md §0 for the language policy:
> everything in this file, and in every component, is English).
>
> **Reference implementations:** `component/MetoCheckbox.kt` and
> `component/MetoRadioButton.kt` (with their `…Previews.kt` files and the
> `MetoCheckboxProgressTest` / `MetoRadioButtonProgressTest` unit tests). The two
> circular selection controls share the ambient light (`component/MetoAmbientGlow.kt`),
> the circular press feedback with the tab bar's lens over it (`component/MetoPressLens.kt`)
> and the API shape; they differ only in what forms inside the ring. When in doubt, copy
> their shape, not their pixels.

---

## Table of Contents

1. [Placement & ownership](#1-placement--ownership)
2. [Naming & files](#2-naming--files)
3. [API design](#3-api-design)
4. [State & data flow](#4-state--data-flow)
5. [Theming, tokens & visual construction](#5-theming-tokens--visual-construction)
6. [Motion](#6-motion)
7. [Accessibility](#7-accessibility)
8. [Performance & stability](#8-performance--stability)
9. [Previews](#9-previews)
10. [Documentation](#10-documentation)
11. [Testing](#11-testing)
12. [Component Definition of Done](#12-component-definition-of-done)

---

## 1. Placement & ownership

| Rule | Description |
|---|---|
| **R-COMP-1** | A component used (or intended to be used) by more than one feature lives in `core:designsystem` (`component/`), named with the `Meto` prefix. Feature modules MUST NOT copy it or re-implement it locally (PROJECT_RULES.md §11.2, R-IMG-8 is the same rule for avatars). |
| **R-COMP-2** | A component used by exactly one screen lives in that feature's `component/` folder (PROJECT_RULES.md §4.2) with no `Meto` prefix obligation. When a second feature needs it, it is **promoted** to `core:designsystem` in the same PR that introduces the second use; the promoted version is the only one left. |
| **R-COMP-3** | A design-system component MUST NOT depend on feature code, ViewModels, repositories, navigation, Coil models or Haze types leaking into its API. Platform/glass effects stay encapsulated behind the existing design-system wrappers (`MetoGlass*`, `glassFill()`, ADR 0010). |
| **R-COMP-4** | Variants are parameters or state, not new components: one `MetoCheckbox`, not `MetoRoundCheckbox` + `MetoSquareCheckbox`. A genuinely different control (radio ring vs. checkbox) stays a different component. |

## 2. Naming & files

| Rule | Description |
|---|---|
| **R-COMP-5** | One file = one primary public component, and the file is named after it (`MetoCheckbox.kt` → `MetoCheckbox`). Supporting public types of that component (`MetoCheckboxColors`, `MetoCheckboxDefaults`) live in the same file, or in a sibling file named after the type when the component file would otherwise break R-COMP-8 (`MetoCheckboxColors.kt`). Private geometry/animation constants live at the bottom of the component file. |
| **R-COMP-6** | Public components are `Meto`-prefixed nouns (`MetoCheckbox`, `MetoPrimaryButton`); state holders are `…State` with a `remember…()` factory (`MetoToastState` / `rememberMetoToastState`); colour/configuration sets are `…Colors` created only through a `…Defaults.colors()` factory. |
| **R-COMP-7** | Visibility is explicit (`explicitApi()` in `core:designsystem`): public API is marked `public`, everything else is `private`/`internal`. No public type is added "just in case"; a type becomes public when a second call site needs it. |
| **R-COMP-8** | Files stay within the project limits (PROJECT_RULES.md §4.2: SHOULD be ≤ 300 lines per file, ≤ 60 lines per composable). A component that outgrows them is split into private helper composables / draw functions in the same file, or into an internal file — never into feature code. |

## 3. API design

| Rule | Description |
|---|---|
| **R-COMP-9** | The **first optional parameter** of every public composable is `modifier: Modifier = Modifier`, applied only to the root element, exactly once (PROJECT_RULES.md §11.3). Callers must be able to size, pad and align the component from outside without the component fighting them. |
| **R-COMP-10** | Parameters are ordered: required state first (`checked`), events next (`onCheckedChange`), then `modifier`, then optional behaviour (`enabled`), then appearance (`colors`, `interactionSource`). A trailing content lambda, if any, is last. Default values exist for everything optional so the common call site is one or two arguments. |
| **R-COMP-11** | Event parameters mirror the Material 3 component being replaced (`checked` / `onCheckedChange`, `selected` / `onClick`) so migration is a rename. A nullable event (`onCheckedChange: ((Boolean) -> Unit)? = null`-style) is the supported way to ask for a **display-only** indicator whose parent owns the click and the semantics; a separate `ReadOnly` boolean for the same job is forbidden. |
| **R-COMP-12** | Appearance is customized through an immutable `…Colors` value from a `…Defaults` factory themed from `MaterialTheme`, never through a loose list of `Color`/`Dp` parameters at every call site. New visual states (disabled, error, pressed) are colours in that set, not new parameters. |
| **R-COMP-13** | Parameters are stable types only: primitives, `String`, `@Immutable` models, `ImmutableList`, lambdas (PROJECT_RULES.md §11.3, §12.1). `List`/`Map`/`Set`, `Flow`, `MutableState` and ViewModels MUST NOT appear in a component signature. Lambdas are non-composable unless the parameter is a documented content slot. |
| **R-COMP-14** | No parameter exists without a real call site. Every parameter is exercised by at least one preview (§9) or one production call site; speculative parameters are removed instead of kept "for later". |

## 4. State & data flow

| Rule | Description |
|---|---|
| **R-COMP-15** | Components are **stateless**; state is hoisted to the caller (PROJECT_RULES.md §11.3). Internal state is allowed only for purely visual, self-contained concerns (interaction sources, in-flight animations, text-field state objects) and is created with `remember`; anything a caller could need to observe is a parameter. |
| **R-COMP-16** | A component never mutates caller state, never launches side effects on tap beyond invoking its event lambda, and never reports results through anything but its parameters. Side effects inside the component use `LaunchedEffect`/`DisposableEffect` with correct keys (PROJECT_RULES.md §11.3). |
| **R-COMP-17** | Interaction state comes from one `MutableInteractionSource` (created with `remember` when not hoisted) shared by the indication, the press animation and any glass/light effect, so every reaction describes the same touch (see `MetoGlassIconButton`). |
| **R-COMP-18** | Feedback follows PROJECT_RULES.md §11.7: no haptics on plain taps, selection or navigation; a component adds a haptic only when its event is in the `MetoHaptics` vocabulary, and then through `rememberMetoHaptics()`, never `LocalHapticFeedback` directly. |

## 5. Theming, tokens & visual construction

| Rule | Description |
|---|---|
| **R-COMP-19** | Colours, dimensions, radii and durations MUST NOT be hard-coded (PROJECT_RULES.md §11.2). Colours come from `MaterialTheme.colorScheme` (or an existing token object such as `MetoPresenceColors` when a colour is intentionally theme-independent); sizes and spacing from `MetoSpacing`; typography from `MaterialTheme.typography`; corners from `MaterialTheme.shapes` or the component's documented shape. A value with no token yet gets a named token in `MetoSpacing`/the theme, or a clearly named private constant at the bottom of the file when it is meaningful only inside that component (geometry fractions, alphas). Raw numbers in drawing code are geometry (fractions of the component's own size), never dp/colour literals. |
| **R-COMP-20** | Every state the user can be in has a designed appearance before merge: default, pressed/focused (where applicable), selected/checked, disabled for each of those, and error where the component can show one. Disabled never means "invisible": it is the enabled appearance at the theme's disabled alpha, and it still does not respond. |
| **R-COMP-21** | Custom drawing (light, rings, marks) is done with `drawBehind`/`drawWithCache`/Canvas in the draw phase, clipped to the component's shape. Layers are ordered light/background → fill → border → content/icon, and nothing is painted over a fill except the border and the content — over a glass fill least of all (R-COMP-22); a glass component's content may be an opaque object it draws itself (the toggle's unlit disc, R-COMP-44), but never a light, which goes behind the glass. Light stays inside the shape, with one capped exception: the selection controls cast a short reflection hugging their ring (at most half a radius out, `REFLECTION_RADIUS_FRACTION` in `MetoAmbientGlow.kt`) — never a wide halo, so lists do not jump and neighbouring content is barely tinted when it appears. |
| **R-COMP-22** | Glass looks live only in the design system's encapsulated glass (`glassFill()`, the `MetoGlass*` components). Other lighting is not glass — the selection controls' light, for example, is a **solid, opaque** lit fill inside the ring, drawn from theme colours through the shared helpers (`MetoAmbientGlow.kt`); no backdrop blur, no translucent fill, no specular highlight. **Light (almost) never leaves the component**: no wide halo behind or around a control and nothing washing over surrounding content — at most the selection controls' short, capped reflection around their ring; the glass floating action button (`MetoGlassFab`) wears the same radial falloff clipped to its own shape, but **behind** its glass — nothing is painted over a glass surface, or it stops reading as glass (the button's glass is the message field's: untinted `surface`, fully blurred) — and the labelled icon button (`MetoLabeledIconButton`) wears it inside its disc, in the icon's own colour. Every one of these controls is ringed by **one shared ring token**, `MetoBorder` (`outlineVariant` at 80/255, `MetoSpacing.xxs`): no component defines its own grey or its own border alpha. Lighting is drawn once, in the shared helpers, and reused — never re-implemented per component. A component MUST NOT add a Haze dependency or a backdrop requirement of its own. Any new third-party visual dependency needs an ADR. |
| **R-COMP-23** | Icons come from `MetoIcons` (`painterResource(MetoIcons.X)`) and strings from `composeResources` (`Res.string.…`, English only). A component never embeds a raw vector path, a hard-coded user-facing string, or a platform asset. Decorative icons get `contentDescription = null` (§7). |
| **R-COMP-42** | A design-system component never owns a backdrop of the page (R-COMP-22): it reads `LocalMetoBackdropState` and falls back to its opaque fill when there is none. The screen that wants glass **over content it draws** — a control above a photo in a message bubble, chrome above the viewer's pager — owns one for that content: the content is drawn first and marked as the source (`metoBackdropSource`), the glass after it as a **sibling**, never as a layer painted over it, and the source exists only while the glass does. Inside a lazy list this stays per item, so one item's glass blurs its own photo and not the whole list — a screen-level backdrop does not reach into an item that draws its own. The same ownership applies to a **light a component draws itself and shows through its own glass** (`MetoGlassToggle`'s indicator, R-COMP-44): the component owns a backdrop that holds that light and nothing else, arranged the same way — light first as the source, glass after it as a sibling — so the light is refracted instead of hidden, while the component still requires nothing from its screen and never blurs the page. Glass over a component's own light passes `glassFill(litContent = true)`, which keeps the light's body (a shallow blur) and colour (no white-point shift); no component tunes Haze optics on its own. |
| **R-COMP-43** | Transient feedback floats above what it reports: a toast is the **last** child of the layer that hosts it, so no sibling — a FAB, a scroll-to-bottom button, a banner — is ever composed over it, and every host gets its backdrop from the layer that owns it (R-COMP-42), captured from the content the toast floats over: the screen's list, page, map or pager is marked as the source first and the host is drawn after it as a sibling, inside a `LocalMetoBackdropState` provider of that source — the app-wide host owns the capture of the whole app the same way. Its glass reads **`LocalMetoBackdropState` first**; the overlay backdrop (`LocalMetoOverlayBackdropState`, the capture of the whole graph) is only the fallback of a host in its **own window** (a modal sheet), because glass drawn *inside* a capture cannot blur it — the blur engine excludes a source that encloses the effect — and a toast inside a screen that reached for it would draw nothing but its text. Where there is no backdrop at all the pill is opaque; a screen whose source may not exist yet (a viewer still loading) provides `null` until it does rather than an empty source. The pill is one internal composable apart from the host, so a preview can show it still — a host draws one only while a message is queued, which a static preview never reaches. A modal sheet is **another window** over the layer, so a toast of that layer would be hidden under it: the layer's state is in `LocalMetoToastState` (the app's toast layer provides the app-wide one; a screen that owns a state provides it around its content *and* its sheets), and `MetoGlassModalBottomSheet` hosts that state itself over its bottom edge, with its own content captured as the pill's backdrop (R-COMP-42) and its content one `LocalMetoToastLayer` deeper. One state hosted on several layers is shown — and felt, once — by the **topmost** host only (the deepest layer; on one layer the host composed last): the covered host stays empty while the sheet is open and takes the toast back when it closes. Nothing routes a toast into a sheet by hand. |
| **R-COMP-44** | A state toggle (`MetoGlassToggle`) is a glass track with a travelling indicator, not a Material switch, and the indicator is two things that cross-fade along the travel: unchecked, a small, solid pill-shaped **disc** (the track's shape in small) in the theme's `outline` drawn **over** the glass as its content, crisp, so an unchecked toggle shows no glass effect at all; checked, a **lamp** drawn **behind** the glass — a torch held at the track's end, its source at the rim of the pill's end cap, its beam a soft oval light shone along the track and fading into its glow colour towards the middle, with its soft glow and the shared ambient wash leaning the same way, its outer edge cut by the track — so the glass refracts and diffuses the light rather than painting over it or hiding it (R-COMP-22). The lamp is drawn first, clipped to the pill, and captured as the toggle's own backdrop (R-COMP-42, holding nothing else); the track's glass (`glassFill`, untinted surface, `litContent`, no rim) is drawn over it as a sibling and ringed by `MetoBorder`; the disc after the glass. As the indicator travels the disc brightens, takes the lamp's colour and dissolves while the lamp comes on behind the glass — ahead of the travel (`litAt`, a quadratic ease-out), so the change reads as light early and the glass effect grows with it. There are no captions. A tap toggles and so does a drag: the indicator follows the finger, lighting up or going out with it, and springs onto the end it was let go towards (a flick decides by direction, a slow release by the nearer rest), which is reported as the new state while the state itself stays the caller's; crossing the midpoint is felt once (R-FB-2). Either way **one** travel fraction — 0 unchecked, 1 checked, a single `Animatable` on the motion scheme's spatial spring that a finger takes over and hands back — drives the indicator's place, how lit it is, the disc's colour and opacity, the beam's spread at rest and velocity-driven stretch (R-COMP-25), so rapid taps retarget one animation; brushes are rebuilt only while it moves (`drawWithCache`), a lit lamp's breath is an ambient loop on an explicit duration (R-COMP-26) and an unchecked toggle never reads it. The lamp is the theme's `primary`, its beam fading into `primaryContainer`, and the disc a theme neutral, all through `MetoGlassToggleDefaults.colors`; the rest places are the conventional switch's — the lamp shines from the end when checked, the disc rests in the start's end cap when unchecked — and mirror in right-to-left layouts, documented in the KDoc. |
| **R-COMP-45** | A pressed selection control (`MetoCheckbox`, `MetoRadioButton`) wears the tab bar's lens: on touch a disc of the tab bar's clear glass (`glassLens`, the same optics, the motion scheme's fast spatial spring) grows out of the control's centre past its ring and stays while the finger holds it; when the finger lifts it shrinks back into the centre while the control plays its own pop, and a quick tap still sees the whole motion — the lens grows all the way, then shrinks — so the glass is part of every tap, not only of a hold. One `Animatable` (the lens' size, 0 at rest, read in layout) is the choreography (R-COMP-25). It is one internal composable (`MetoPressLens`), never re-implemented per control. The lens refracts the **control alone**: the control's drawing is captured as a backdrop the control owns (R-COMP-42 — the page is not a source a control may consume, since the control is drawn inside it), and the lens is laid out at its swollen size rather than scaled with a layer, so the control under it is bent at the rim but not magnified and shown twice. It is tinted with the control's lit colour at the opacity the tab bar's lens has at rest, because a 24dp control gives it little else to refract; where liquid glass cannot be drawn it is that tinted disc alone. A display-only or disabled control shows none, and nothing of it is composed while it is clear, so an idle control costs no glass. The control's own solid light stays what it is (R-COMP-22): the lens is press feedback, not a lit state. |
| **R-COMP-46** | A photo the user can change (`MetoEditableAvatar`) is the photo and, over its bottom-end rim, a round glass button with a pencil (`MetoGlassIconButton` at `avatarEditButtonSize`, chrome-tinted, its touch target still `touchTarget`, placed by its *centre* on the rim's bottom-end diagonal so the touch-target padding cannot push a small button inside a small photo); the photo is the only thing that glass refracts — the component owns a backdrop holding the photo alone (R-COMP-42), the button is its sibling, and the page is never its source. The photo is a content slot given the diameter to draw at, so the image loader stays in `core:ui` (R-COMP-3). While a change is in flight the pencil swaps for a progress ring and the button does not respond; the photo stays as it was until the change is confirmed. |
| **R-COMP-47** | A settings list is made of **tiles** (`MetoSettingTile`): each its **own** rounded surface (`MetoGlassSurface`, the app's list tile), stacked by the caller `MetoSpacing.sm` apart — never rows inside one card divided by lines, which is not how any list of the app reads. Inside it: the subject's icon in a round disc **lit in the subject's own colour** (`MetoSettingColors`, the same falloff and faint ring as the attach menu's `MetoLabeledIconButton`, R-COMP-21), the title, an optional quieter second line (what the tile holds, or its current value) and what the tile ends in — a chevron that mirrors in right-to-left layouts for a tile that opens more (`MetoDisclosureRow`), a `MetoGlassToggle` for a setting that switches, nothing for a plain action. A destructive action (leave, remove) is lit and titled in `error`. A tile with an action is one button named by its title (icon and chevron decorative) and answers a press itself (R-COMP-24): it shrinks a little and the disc brightens, no Material ripple; a tile without one only informs. A list of **people** (a group's members, friends to pick) is the same tile with an avatar in the disc's place (`leading`; `core:ui`'s `UserTile` wraps it with `MetoAvatar`), so members and settings read as one list language. A tile that is **one choice of a list** (`selected` not `null`) carries selection semantics (`Role.RadioButton` or `Role.Checkbox`) instead of a button's, the tile answers the tap and the control at its end only shows the choice (`onClick = null`), and the chosen tile is lit faintly in `primary` under its content — the choice reads from the tile, not only from its control (R-COMP-29). |
| **R-COMP-48** | The caption over a group of tiles is **`MetoSectionCaption`**: a `titleSmall` line in `onSurfaceVariant`, inset `MetoSpacing.xs` like the tiles' content, with an optional badge in a small `surfaceContainerHigh` pill at its end (a count, a `3/10`). Every captioned list — settings, people, the answers of a poll — uses it rather than drawing its own label, so grouped lists read the same everywhere. |
| **R-COMP-49** | The lit subject disc is one component, **`MetoIconDisc`**: an icon in a round disc lit from the centre outward in the subject's colour (the icon's colour too), inside the shared faint ring (`MetoBorder`). `MetoSettingTile` draws its disc with it, and anything that introduces a subject without being a tile — a place card over a map, a message bubble naming a place, an empty state — uses the same disc instead of its own circle-with-an-icon, so every subject in the app is introduced the same way. The light intensity is a lambda read in the draw phase, so a caller may brighten it under a finger without recomposing (R-MOT-4). |
| **R-COMP-50** | A row of **tools or modes** — things of which exactly one is active, an editor's tools — is made of `MetoLabeledIconButton`s with `selected` set (never `null`): the active one keeps its disc fully lit (the pressed intensity, held), wears the ring in its **own** colour instead of the neutral `MetoBorder` and names itself in that colour, and carries `selected` semantics, so the active tool is found at a glance and is announced; the others stay as they are. A plain action in the same row (rotate, flip, an automatic step) leaves `selected` `null`. The tool colours come from the attachment palette (`MetoAttachmentColors`), so a tool row reads like the attach menu. |

## 6. Motion

| Rule | Description |
|---|---|
| **R-COMP-24** | Every visible state change is animated (PROJECT_RULES.md §11.4): specs come from `MaterialTheme.motionScheme` (`fastSpatialSpec` for selection feedback per R-MOT-5, effects specs for colour/alpha), never from ad-hoc `tween()`/`spring()` unless the exception in R-MOT-1 is documented in a comment. Swapped icons/states use `AnimatedContent`, appearing content `AnimatedVisibility`, colour `animateColorAsState`. Press feedback belongs to the component, not to a Material ripple (R-COMP-28): a press shrinks the control and glass swells — a glass control swells itself, a selection control grows the tab bar's lens out of its centre on every tap and holds it while the finger does (R-COMP-45) — and an activation pops it past its size and back, both from `motionScheme`, both read in the layer phase, and only the control itself scales — a caption or a neighbouring item never does. |
| **R-COMP-25** | One state change = one choreography: a single animated progress value drives the coupled properties (glow, border colour, drawn mark) instead of several independently timed animations that can disagree. Sequencing inside the choreography (glow first, then the check mark) is a pure, clamped mapping of that progress, kept internal and unit-testable (§11). |
| **R-COMP-26** | Animated values are read only in the layer/draw phases (`graphicsLayer {}`, `drawBehind {}`, `offset {}`), never during composition (R-MOT-4, R-PERF-5). The first composition does not animate (`animate*AsState`/`AnimatedVisibility` initial state is the target state), so an item scrolling into view in a lazy list never replays its entrance (R-MOT-3). An **ambient loop** — a loading indicator's morph — is not a state change: it runs on explicit durations (the documented R-MOT-1 exception, commented where it is declared), its values are read in the draw/layer phase like any other animation, and the geometry it animates is pure and unit-tested (§11) so the shapes can be reasoned about without rendering them. |

## 7. Accessibility

| Rule | Description |
|---|---|
| **R-COMP-27** | Every interactive component has a touch target of at least `MetoSpacing.touchTarget` (48dp) even when its visual is smaller (PROJECT_RULES.md §11.2); a display-only indicator adds no target of its own because its parent row owns the target. |
| **R-COMP-28** | Semantics are declared, not inherited by accident: interactive controls use the foundation modifiers that carry them (`toggleable`/`selectable`/`clickable` with the correct `Role`), so checked/selected/disabled are announced by screen readers without extra code. Extra meaning a role cannot express is added with `semantics { stateDescription / contentDescription }` and an English string resource. A component whose parent owns the semantics (display-only mode, R-COMP-11) adds none, so the same control is never announced twice. |
| **R-COMP-29** | Colour is never the only signal: state is also shape, icon, text or motion (a checked box has a check mark, not only a coloured fill), and text/icon contrast follows the theme's `on*` colours for the surface they sit on. |

## 8. Performance & stability

| Rule | Description |
|---|---|
| **R-COMP-30** | Public composables are `restartable skippable` and their parameters stable (R-PERF-1–4); this is checked in the Compose Compiler report (`-Pmetochat.composeReports=true`) when a public component is added or its signature changes. Configuration classes are `@Immutable`; lambdas the caller passes repeatedly are method references at the call site (R-PERF-9). |
| **R-COMP-31** | No allocation-heavy work in composition or per draw frame beyond what the draw itself needs: brushes/paths that depend only on size or colour are built in `drawWithCache` or `remember`, expensive formatting/grouping is the caller's (ViewModel/mapper) job (R-PERF-8), and state is read as late as possible (R-PERF-5/6). Drawing geometry derived from the animated progress (a partially drawn stroke) may be rebuilt per frame — for the length of one short animation only. |
| **R-COMP-32** | Components are safe in lazy lists: stable `key`/`contentType` remain the caller's duty, but a component MUST NOT keep per-instance state that replays, restarts or leaks when its item is recycled (R-MOT-3, PROJECT_RULES.md §12.3 recomposition targets). |

## 9. Previews

| Rule | Description |
|---|---|
| **R-COMP-33** | Every public design-system component has `@Preview`s — light **and** dark theme — in a sibling `…Previews.kt` file when the component file would otherwise exceed §2 limits (see `MetoGlassNavigationBarPreviews.kt`, `MetoCheckboxPreviews.kt`). Previews wrap content in `MetoChatTheme(darkTheme = …)` on a `Surface`. |
| **R-COMP-34** | Previews show **every** state from R-COMP-20 that a reviewer needs to judge (checked/unchecked, disabled, display-only, loading) and include one interactive preview whose state is held with `remember`, so the animation can be exercised in Android Studio. Preview labels are the only strings allowed to be hard-coded, and they are still English. |
| **R-COMP-35** | A preview must render without network, database, Koin or a ViewModel. A component that cannot be previewed this way is designed wrong (see R-COMP-3) and is fixed before merge. |

## 10. Documentation

| Rule | Description |
|---|---|
| **R-COMP-36** | Every public type and function has KDoc: what the component is, what each state looks like, and an `@param` entry for every parameter whose meaning is not obvious from its name (nullable events, hoisted interaction sources, display-only mode). Non-obvious drawing/animation constants say what they tune. Comments explain *why*, and are English (R-LANG-2). |
| **R-COMP-37** | A new public component is listed where a developer would look for it: this file's reference section if it becomes a canonical example, the design-system tokens it adds (`MetoSpacing`, colours) in their own KDoc, and the PR description names the call sites migrated to it. Behaviour that deviates from the Material 3 component it replaces is called out in the KDoc. |
| **R-COMP-38** | Material 3 Expressive / experimental APIs are opted into only inside `core:designsystem` and wrapped by the component (PROJECT_RULES.md §11.2); feature modules use the wrapper and never repeat the `@OptIn`. |

## 11. Testing

| Rule | Description |
|---|---|
| **R-COMP-39** | Pure logic a component depends on (progress mappings, geometry, formatting) is extracted into internal, side-effect-free functions and covered by `kotlin-test` unit tests in `commonTest` (state boundaries, clamping, both directions of a toggle). Test names are backticked English sentences (PROJECT_RULES.md §14). |
| **R-COMP-40** | Interactive behaviour that a JVM test cannot see (semantics, toggling, animation) is verified through the previews in §9 until a Compose UI Test harness (`runComposeUiTest`) exists in the project; when that harness lands, the canonical components (starting with the reference implementation) gain semantics tests (`onNodeWithRole(Role.Checkbox).assertIsOn()` and friends) in the same PR. No mocking library is introduced for components (fakes over mocks, §14). |
| **R-COMP-41** | Call sites migrated to a new component keep their existing tests green unchanged; a migration that needs test changes to behaviour (not just imports) is called out in the PR as a behaviour change, not a refactor. |

## 12. Component Definition of Done

A component (new or materially changed) is done when every applicable box is ticked in the PR:

**Placement & API**
- [ ] Lives in the right module (R-COMP-1/2), one public component per file (R-COMP-5), explicit visibility (R-COMP-7)
- [ ] `modifier` first optional parameter, applied to the root only (R-COMP-9); parameter order and Material-mirroring names respected (R-COMP-10/11); appearance via `…Defaults.colors()` (R-COMP-12); no unused parameters (R-COMP-14)
- [ ] Stateless / state hoisted; single shared `InteractionSource` (R-COMP-15/17)

**Look & motion**
- [ ] No hard-coded colour/dimension/radius; tokens added where missing (R-COMP-19)
- [ ] Every state designed: default, pressed, checked/selected, disabled, error if applicable (R-COMP-20)
- [ ] State changes animated with `MaterialTheme.motionScheme` specs from one choreography; animated values read in draw/layer phases; no replay on scroll (R-COMP-24–26)
- [ ] Glass over content the caller draws owns a backdrop for it, drawn content-first and only while the glass is there (R-COMP-42)
- [ ] A transient feedback layer is drawn last in its host, above every sibling it reports on (R-COMP-43)
- [ ] A pressed selection control wears the tab bar's lens over it (`MetoPressLens`): grown out of the centre on every tap and held while the finger is, the control's own drawing as its backdrop, laid out to its size rather than scaled, tinted with the control's colour, composed only while it is seen (R-COMP-45)
- [ ] An editable photo's glass pencil refracts the photo alone, through a backdrop the component owns, and shows a progress ring while a change is in flight (R-COMP-46)
- [ ] Settings are tiles (`MetoSettingTile` / `MetoDisclosureRow`): each its own surface, lit disc in its subject's colour, chevron or switch or nothing at the end, one button named by its title, shrinking under the finger instead of rippling; people are the same tile with an avatar (`UserTile`), and a tile that is a choice is lit when chosen with its radio/check box only showing it (R-COMP-47)
- [ ] A group of tiles is captioned with `MetoSectionCaption` (badge for a count), never a feature-local label (R-COMP-48)
- [ ] An icon that introduces a subject sits in `MetoIconDisc`, lit in the subject's colour, never in a feature-local circle (R-COMP-49)
- [ ] A row of tools or modes is `MetoLabeledIconButton`s with `selected` set: the active one held lit, ringed and named in its own colour, announced as selected (R-COMP-50)
- [ ] A glass toggle's lamp is the backdrop its glass refracts (lamp first as the source, glass after it as a sibling, `litContent`), its unlit disc is the glass's content over it, the lamp shines from the rim of the checked end, a tap and a drag both toggle it, there are no captions, and one travel fraction drives place, light, the disc's dissolve, spread and stretch (R-COMP-44)

**Accessibility & performance**
- [ ] ≥ 48dp touch target when interactive; correct `Role` and semantics, announced once (R-COMP-27/28); state not conveyed by colour alone (R-COMP-29)
- [ ] Stable parameters; composable is restartable/skippable in the compiler report (R-COMP-30)

**Proof**
- [ ] Light + dark previews covering all states, one of them interactive (R-COMP-33/34)
- [ ] KDoc on the public API; migrated call sites named in the PR (R-COMP-36/37)
- [ ] Unit tests for extracted logic; existing call-site tests green (R-COMP-39/41)
- [ ] `spotlessCheck` / `detekt` clean, builds on Android, iOS and Desktop (PROJECT_RULES.md §18)
