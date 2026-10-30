<!--suppress SpellCheckingInspection -->
# Filter Chip Selection Lens — Four-Perspective Review

- **Date:** 2026-10-29
- **Scope:** Restyle the shared `MetoFilterChip` so inactive chips keep the current neutral pill
  and the active chip uses the bottom navigation bar's selection-lens language, without changing
  chip behavior.
- **Decision:** [ADR 0053](../adr/0053-filter-chip-selection-lens.md)
- **Review lenses:** Senior UI Designer, Senior UX Designer, Senior Compose Multiplatform
  Developer, Senior Kotlin Developer.
- **Status:** Implementation and static checks complete; Gradle compile/tests and device visual
  verification are outstanding because this sandbox has no Java/JDK.

## Reuse search (R-COMP-55)

The design system was searched before authoring. `MetoFilterChip` already owns the filter-strip
contract, so it was updated in place rather than duplicated. `MetoGlassNavigationBar` and
`MetoGlassNavigationBarItem` supply the visual reference but are not substitutes: the bar owns a
single draggable gesture surface and equal-width tab cells, while chips are independent,
variable-width controls in horizontally scrolling strips. `MetoPressLens` was also considered;
it is transient, swelling press feedback for circular controls, not a persistent selected state.
The implementation reuses the existing internal `glassLens`, `glassPressScale`,
`rememberMetoBackdropState` and `metoBackdropSource` helpers. No new public component, Material
widget, Haze dependency or feature-local pill was added.

## 1. Senior UI Designer

**Assessment:** The active state should belong to the bottom bar's family without turning the
filter strip into a second navigation bar. Keeping the neutral pill as the body preserves the
strip's rhythm; the primary tint, primary content and clear edge refraction provide the selected
accent. Inactive chips remain exactly the previous `surfaceContainerHigh` / `onSurfaceVariant`
pill.

**Implementation review:** The shared lens optics are reused unchanged. The tint is 10% rather
than the bar's 15% because chip labels are small text on a neutral pill. With the brand theme,
computed sRGB contrast is:

| State | Light | Dark |
| --- | ---: | ---: |
| Inactive content on neutral pill | 7.64:1 | 8.46:1 |
| Selected primary content on 10% tinted pill | 4.62:1 | 6.75:1 |

The selected state is also distinguished by heavier label weight and the existing accessibility
selection state, not by color alone. Horizontal padding is 16dp so the label starts outside the
shared lens' 16dp edge-refraction band. Light/dark previews cover text-only, icon, count, disabled
and disabled-selected states, plus an interactive strip.

**Remaining visual check:** Render the previews and the real Chats strip on Android 13+, older
Android, iOS and Desktop; inspect the lens rim at 34dp height, with large text, long localized
labels and the Archive count. Confirm dynamic-color themes still meet contrast.

## 2. Senior UX Designer

**Assessment:** This is a visual-state change, not a new navigation model. Users must still tap a
filter once, scroll the strip sideways, see the Archive unread count, and hear one complete
control name. Adding bar-style dragging or haptics would change behavior the owner asked to keep.

**Implementation review:** `selected`, `onClick`, `enabled`, `icon`, `semanticsLabel` and the
content slot are unchanged. The 34dp visual pill still sits inside the 48dp interactive target.
The press remains the familiar 0.96 shrink with no ripple and no selection haptic. Disabled chips
stay visible but muted and do not show an active lens. The fallback tinted pill keeps selection
understandable where clear glass cannot render.

**Remaining interaction check:** Verify TalkBack/VoiceOver announces the Archive count once,
keyboard/switch access selects and activates chips, rapid selection changes do not leave a stale
lens, and horizontal scrolling still wins over a tap when the finger moves past touch slop.

## 3. Senior Compose Multiplatform Developer

**Assessment:** Glass must remain encapsulated in `core:designsystem`, work from common code, and
avoid consuming the page backdrop from inside a chip. The lens source must be a sibling of the
effect, not an enclosing parent, or Haze can exclude it.

**Implementation review:** `FilterChipPill` draws the content first as the private source and the
lens after it as a sibling. The source is attached only while the lens is composed. The fade is
read in `graphicsLayer`; composition reads only a derived visibility boolean. The tint is read in
`drawBehind`. The component uses the existing platform `isGlassRenderingSupported` gate and the
shared `glassLens` fallback contract, with no new expect/actual code or dependency.

**Remaining platform check:** Run `:core:designsystem:jvmTest`, Android host tests and iOS
simulator tests; inspect Compose compiler reports for skippability/stability; profile a scrolling
Chats strip on a low-end Android 13 device. A selected chip intentionally keeps one small clear
lens at rest, so measure that cost rather than assuming it is free.

## 4. Senior Kotlin Developer

**Assessment:** Preserve source compatibility and hoisted state. Appearance resolution should be
pure enough to test without a UI harness, and disabled state must dominate selected state.

**Implementation review:** The public composable signature is unchanged. `MetoFilterChipColors`
remains `@Immutable`; internal resolvers choose body/content/tint for enabled and disabled states.
`MetoFilterChipColorsTest` covers inactive, selected, disabled-unselected and disabled-selected
resolution, including that disabled selected chips receive neither active content nor tint. The
content is rendered once, so no duplicate semantics node is introduced. No ViewModel,
repository, navigation or feature dependency enters the design system.

**Remaining code check:** Execute the new common tests and existing caller tests on JVM/Android/
iOS. Review the compiler report after the signature-preserving refactor. Confirm custom
`MetoFilterChipColors` overrides, if any are added later, treat `selectedContainerColor` as a tint
over the neutral body and preserve contrast.

## Verification performed here

- `python3 tools/design-system-reuse-check.py` — passed; no new Material-widget debt.
- `git diff --check` — passed.
- Tree-sitter Kotlin syntax parse of the changed Kotlin files — passed.
- Brand-theme sRGB contrast calculation — selected light 4.62:1, selected dark 6.75:1.
- `./gradlew :core:designsystem:jvmTest --no-daemon` was attempted but could not start: the
  sandbox has no `java` executable/JDK. Compile, unit/UI tests, Spotless/Detekt and compiler
  reports therefore remain unverified here.

## Verdict

The implementation satisfies the requested visual direction while keeping the chip contract and
the design-system boundary intact. It is ready for the outstanding cross-platform build and
device checks; it should not be described as visually verified on devices until those pass.
