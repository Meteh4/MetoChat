@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.decoration.MetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassLens
import com.metoly.metochat.core.designsystem.decoration.glassPressScale
import com.metoly.metochat.core.designsystem.decoration.isGlassRenderingSupported
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

private val ChipMinHeight = 34.dp
private val ChipIconSize = 14.dp

/** How far the chip shrinks under the finger (R-COMP-24). */
private const val PRESSED_SCALE = 0.96f

/**
 * A filter chip: the small pill a list's filter strip is made of (R-COMP-54, ADR 0053) — the
 * Chats tab's All / Unread / Muted / Archive, the starred messages' content filters, the emoji
 * picker's categories. An unchosen chip rests in the solid `surfaceContainerHigh` pill with
 * `onSurfaceVariant` content. A chosen chip keeps that pill as its body, wears a light primary
 * tint and draws its content in `primary`, under the bottom bar's clear selection lens
 * ([glassLens]). The lens refracts only this chip's own drawing through a private backdrop; it
 * never consumes the page and requires no backdrop from its caller (R-COMP-42). Where the clear
 * lens cannot render, the tinted pill remains, so selection never depends on a shader.
 *
 * The tint is animated in the draw phase and the lens fades in the layer phase (R-MOT-4). The
 * label comes along in `labelMedium`, heavier while chosen, through [LocalTextStyle] and
 * [LocalContentColor]; a chip is one row of label and optional [icon]. Its press is unchanged:
 * a small shrink on the spatial spring, no Material indication (R-COMP-24, R-COMP-25), and the
 * lens deepens under the same interaction source. Selection is not felt with a haptic (R-FB-2).
 *
 * @param selected Whether this chip is the chosen one of its strip.
 * @param icon An optional leading icon (a content kind), drawn in the content color.
 * @param colors The colors of every state, from [MetoFilterChipDefaults.colors] (R-COMP-12).
 * @param semanticsLabel what a screen reader announces for the whole chip, when the visible label
 *   alone does not say enough — a count beside a name reads as "Archive 3", which needs the unit
 *   ("3 unread messages"). `null` keeps the label's own text.
 * @param label The chip's name.
 */
@Composable
public fun MetoFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: DrawableResource? = null,
    enabled: Boolean = true,
    colors: MetoFilterChipColors = MetoFilterChipDefaults.colors(),
    semanticsLabel: String? = null,
    label: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressScale by glassPressScale(interactionSource, pressedScale = PRESSED_SCALE)
    val textStyle = MaterialTheme.typography.labelMedium.copy(
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
    )
    CompositionLocalProvider(
        LocalContentColor provides colors.contentColorFor(selected = selected, enabled = enabled),
        LocalTextStyle provides textStyle,
    ) {
        // The visible pill keeps its compact height; the outer box owns the family's 48dp target.
        Box(
            modifier = modifier
                .minimumInteractiveComponentSize()
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .selectable(
                    selected = selected,
                    interactionSource = interactionSource,
                    indication = null,
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = onClick,
                )
                // One node for the label, icon and count; the caller can replace an incomplete name.
                .semantics(mergeDescendants = true) {
                    if (semanticsLabel != null) contentDescription = semanticsLabel
                },
            contentAlignment = Alignment.Center,
        ) {
            FilterChipPill(selected, enabled, colors, interactionSource, icon, label)
        }
    }
}

/** The pill is the lens' private source; the glass is a sibling drawn after its content. */
@Composable
private fun FilterChipPill(
    selected: Boolean,
    enabled: Boolean,
    colors: MetoFilterChipColors,
    interactionSource: MutableInteractionSource,
    icon: DrawableResource?,
    label: @Composable () -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val backdrop = rememberMetoBackdropState()
    val tint by animateColorAsState(
        targetValue = colors.selectionTintFor(selected = selected, enabled = enabled),
        animationSpec = motion.defaultEffectsSpec(),
        label = "filterChipSelectionTint",
    )
    val lensFade = animateFloatAsState(
        targetValue = if (selected && enabled && isGlassRenderingSupported) 1f else 0f,
        animationSpec = motion.defaultEffectsSpec(),
        label = "filterChipLens",
    )
    // Only this boolean is read in composition: an idle or disabled chip composes no glass and
    // captures no layer. The fade itself is read in the graphics layer, not per frame here.
    val lensComposed by remember(lensFade, enabled) { derivedStateOf { enabled && lensFade.value > 0f } }
    val source = if (lensComposed) Modifier.metoBackdropSource(backdrop) else Modifier
    // The source belongs to the content sibling, never to a parent enclosing the lens: Haze
    // excludes an enclosing source, which would leave this lens with nothing to refract.
    Box {
        FilterChipContent(
            modifier = source
                .clip(CircleShape)
                .drawBehind {
                    drawRect(colors.containerColorFor(enabled))
                    if (enabled) drawRect(tint)
                }
                .heightIn(min = ChipMinHeight)
                // 16dp keeps the label outside the shared lens' 16dp edge-refraction band.
                .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xs),
            icon = icon,
            label = label,
        )
        if (lensComposed) FilterChipLens(backdrop, interactionSource, lensFade)
    }
}

/** The chip's content is drawn once, below its lens; there is no duplicate accessibility node. */
@Composable
private fun FilterChipContent(modifier: Modifier, icon: DrawableResource?, label: @Composable () -> Unit) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(ChipIconSize),
            )
        }
        label()
    }
}

/** The same clear optics as the bottom bar's lens, faded as a layer over this pill alone. */
@Composable
private fun BoxScope.FilterChipLens(
    backdrop: MetoBackdropState,
    interactionSource: MutableInteractionSource,
    fade: State<Float>,
) {
    val lens = glassLens(backdrop, interactionSource) ?: return
    Box(
        modifier = Modifier
            .matchParentSize()
            .graphicsLayer { alpha = fade.value }
            .then(lens),
    )
}

/** The chip's colors in each of its states (R-COMP-12, R-COMP-20). */
@Immutable
public class MetoFilterChipColors(
    public val containerColor: Color,
    public val contentColor: Color,
    /** The selected tint laid over [containerColor], not an opaque replacement for it. */
    public val selectedContainerColor: Color,
    public val selectedContentColor: Color,
    public val disabledContainerColor: Color,
    public val disabledContentColor: Color,
) {
    internal fun containerColorFor(enabled: Boolean): Color =
        if (enabled) containerColor else disabledContainerColor

    internal fun contentColorFor(selected: Boolean, enabled: Boolean): Color = when {
        !enabled -> disabledContentColor
        selected -> selectedContentColor
        else -> contentColor
    }

    internal fun selectionTintFor(selected: Boolean, enabled: Boolean): Color =
        if (selected && enabled) selectedContainerColor else Color.Transparent
}

public object MetoFilterChipDefaults {

    /**
     * Every chip keeps the neutral `surfaceContainerHigh` body; selection adds the bottom-bar
     * lens tint and a readable foreground. Both default to `primary`, preserving the navigation
     * chips. For a section with its own accent, pass [selectedColor] and a [selectedContentColor]
     * with text contrast on the tinted pill. Disabled chips stay neutral and never show a lens.
     */
    @Composable
    @ReadOnlyComposable
    public fun colors(
        selectedColor: Color = MaterialTheme.colorScheme.primary,
        selectedContentColor: Color = selectedColor,
    ): MetoFilterChipColors {
        val colors = MaterialTheme.colorScheme
        return filterChipColors(
            container = colors.surfaceContainerHigh,
            content = colors.onSurfaceVariant,
            selectedColor = selectedColor,
            selectedContent = selectedContentColor,
        )
    }
}

/** Pure state palette shared by the theme factory and its section-accent regression tests. */
internal fun filterChipColors(
    container: Color,
    content: Color,
    selectedColor: Color,
    selectedContent: Color,
): MetoFilterChipColors = MetoFilterChipColors(
    containerColor = container,
    contentColor = content,
    selectedContainerColor = selectedColor.copy(alpha = SELECTION_TINT_ALPHA),
    selectedContentColor = selectedContent,
    disabledContainerColor = container.copy(alpha = DISABLED_ALPHA),
    disabledContentColor = content.copy(alpha = DISABLED_ALPHA),
)

/** The theme's disabled alpha, shared by the menu's pills. */
private const val DISABLED_ALPHA = 0.38f

/**
 * The bottom bar's lens tint, thinned from 15% to 10% so `labelMedium` primary text keeps WCAG AA
 * contrast on the light neutral pill (4.62:1 with the brand theme). The clear optics are unchanged.
 */
private const val SELECTION_TINT_ALPHA = 0.10f
