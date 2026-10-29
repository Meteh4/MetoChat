<!--suppress SpellCheckingInspection -->
# ADR 0053: The bottom bar's selection lens on filter chips

- **Status:** Accepted
- **Date:** 2026-10-29
- **Supersedes:** The opaque selected-fill portion of R-COMP-54 and the "chips are never glass" wording in R-COMP-53 / PROJECT_RULES §11.2. The rest of the chip contract is unchanged.
- **Review:** [Four-perspective filter-chip review](../reviews/2026-10-29-filter-chip-selection-lens-review.md)

## Context

The Chats tab's filter strip used `MetoFilterChip` with a solid `primary` / `onPrimary` selected
pill. The owner asked for the inactive chips to keep today's neutral pill background, while the
active chip looks like the bottom navigation bar's active selection. The chip's existing behavior
must survive: filtering, optional icons, the Archive unread count, disabled states, horizontal
scrolling, compact visual height, 48dp touch target, and one merged accessibility node.

The bottom bar already owns the app's selection-lens language (`glassLens`, ADR 0011). Copying a
feature-local glass pill would violate R-COMP-55 and fork the design system. The change therefore
belongs in the shared component, not only in `ConversationsTopChrome`.

## Decision

1. **One shared component.** `MetoFilterChip` keeps its public signature and every caller receives
   the same state design: Chats filters, starred-message filters, emoji-picker categories and the
   share chooser. No feature-local chip or Material `FilterChip` is introduced.
2. **Inactive pill.** The body remains the solid, opaque `surfaceContainerHigh` `CircleShape`
   pill with `onSurfaceVariant` content. It composes no glass and captures no backdrop.
3. **Active pill.** The body remains neutral. A `primary` tint at 10% is drawn over it, content
   takes `primary`, and the shared clear `glassLens` is drawn after the content. The tint is
   thinned from the bar's 15% so the brand theme's small `labelMedium` text keeps WCAG AA contrast
   on the light pill (4.62:1; dark is 6.75:1). The optics are the bar's unchanged clear lens.
4. **Private backdrop.** The chip captures only its own pill/content as the lens source. The
   source is a sibling of the lens, never a parent enclosing it, because Haze excludes an
   enclosing source. The chip never reads `LocalMetoBackdropState` and imposes no backdrop
   requirement on its screen (R-COMP-42).
5. **Fallback.** Where `glassLens` cannot render (Android below API 33), the neutral body, 10%
   primary tint and primary content remain. Selection is therefore readable without a shader;
   the lens is an enhancement, not the only state signal.
6. **Motion and touch.** The tint animates in the draw phase; the lens fades in a graphics layer.
   Composition reads only a derived "is the lens visible" boolean, so idle unselected chips do no
   glass work. The existing 0.96 press shrink, single `MutableInteractionSource`, no Material
   indication and no selection haptic remain. The lens shares that interaction source and deepens
   under the finger. The chip does not become a draggable tab bar: dense horizontal strips keep
   their scroll and independent tap targets.
7. **Accessibility and disabled.** `Role.RadioButton`, `selected`, merged semantics and
   `semanticsLabel` remain. The content is drawn once, so the lens adds no duplicate screen-reader
   node. A disabled chip uses the disabled body/content colors even when selected, shows no tint
   or lens, and does not respond.

## Consequences

- The selected chip is no longer a solid brand block; it reads as the same selection family as
  the bottom bar while inactive chips stay visually quiet.
- A selected chip costs one small private captured layer and one clear lens. Unselected and
  disabled chips cost none. The lens is persistent while selected, unlike the bar's transient
  press/travel lens, because here it marks the state itself; measure scrolling on a low-end
  Android 13 device before release.
- The public `MetoFilterChipColors` shape is unchanged. `selectedContainerColor` now means the
  tint laid over the neutral body, and the default is a translucent primary rather than opaque
  primary. Custom color overrides must preserve readable contrast.
- R-COMP-53, R-COMP-54, their Definition-of-Done entry and PROJECT_RULES §11.2 are updated in the
  same change so the binding rules no longer forbid the approved selected lens.
- Compile, UI-test and device verification are recorded in the linked review. The sandbox used
  for this change has no Java/JDK, so Gradle checks could not be executed here.
