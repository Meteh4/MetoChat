@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import com.metoly.metochat.core.designsystem.decoration.glassPressScale
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

private val ChipMinHeight = 34.dp
private val ChipIconSize = 14.dp

/** How far the chip shrinks under the finger (R-COMP-24). */
private const val PRESSED_SCALE = 0.96f

/**
 * A filter chip: the small pill a list's filter strip is made of (R-COMP-54) — the starred
 * messages' content filters, the Chats tab's All / Unread / Muted. A chosen chip **is** the
 * theme's `primary` (`onPrimary` on it), unchosen chips rest in `surfaceContainerHigh` — the fill
 * is solid and opaque, never glass and never a tint painted over glass (R-COMP-21). The fill is
 * animated in the draw phase only (R-MOT-4) and the label comes along in `labelMedium`, heavier
 * while chosen, through [LocalTextStyle] and [LocalContentColor]; a chip is one row of label and
 * optional [icon], and its press is the family's: a small shrink on the spatial spring, no
 * Material indication (R-COMP-24, R-COMP-25). Selection is not felt with a haptic (R-FB-2).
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
    val motion = MaterialTheme.motionScheme
    val interactionSource = remember { MutableInteractionSource() }
    val pressScale by glassPressScale(interactionSource, pressedScale = PRESSED_SCALE)
    // The fill is animated in the draw phase only (R-MOT-4).
    val container by animateColorAsState(
        targetValue = if (selected) colors.selectedContainerColor else colors.containerColor,
        animationSpec = motion.defaultEffectsSpec(),
        label = "filterChipContainer",
    )
    val contentColor = when {
        !enabled -> colors.disabledContentColor
        selected -> colors.selectedContentColor
        else -> colors.contentColor
    }
    val textStyle = MaterialTheme.typography.labelMedium.copy(
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
    )
    CompositionLocalProvider(
        LocalContentColor provides contentColor,
        LocalTextStyle provides textStyle,
    ) {
        // The chip is 34dp tall, but a finger gets [MetoSpacing.touchTarget]: the touch target is
        // the outer box, the visible pill is the row inside it, so the strip keeps its quiet look
        // and the chip still meets the family's minimum (R-COMP-20, as the icon buttons do).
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
                // The chip is one node to a screen reader (R-COMP-29: the count is not only color
                // and not only a number); a caller that has more to say replaces its text.
                .semantics(mergeDescendants = true) {
                    if (semanticsLabel != null) contentDescription = semanticsLabel
                },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .drawBehind { drawRect(if (enabled) container else colors.disabledContainerColor) }
                    .heightIn(min = ChipMinHeight)
                    .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs),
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
    }
}

/** The chip's colors in each of its states (R-COMP-12, R-COMP-20). */
@Immutable
public class MetoFilterChipColors(
    public val containerColor: Color,
    public val contentColor: Color,
    public val selectedContainerColor: Color,
    public val selectedContentColor: Color,
    public val disabledContainerColor: Color,
    public val disabledContentColor: Color,
)

public object MetoFilterChipDefaults {

    /**
     * The theme's chip: a chosen chip is the brand (`primary` on `onPrimary`), the rest rest in
     * `surfaceContainerHigh`; disabled chips fade in place, they do not hide (R-COMP-20).
     */
    @Composable
    @ReadOnlyComposable
    public fun colors(): MetoFilterChipColors {
        val colors = MaterialTheme.colorScheme
        return MetoFilterChipColors(
            containerColor = colors.surfaceContainerHigh,
            contentColor = colors.onSurfaceVariant,
            selectedContainerColor = colors.primary,
            selectedContentColor = colors.onPrimary,
            disabledContainerColor = colors.surfaceContainerHigh.copy(alpha = DISABLED_ALPHA),
            disabledContentColor = colors.onSurfaceVariant.copy(alpha = DISABLED_ALPHA),
        )
    }
}

/** The theme's disabled alpha, shared by the menu's pills. */
private const val DISABLED_ALPHA = 0.38f
