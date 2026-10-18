@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * A labelled icon action: an icon in a circular disc lit from the centre outward, with a neutral
 * caption under it. One colour serves the whole button — [tint] paints the icon and lights the
 * disc — while the ring and the caption stay neutral, so a row of these reads as one family with a
 * colour per action (the composer's attach menu is such a row).
 *
 * The light is the shared radial falloff (`MetoAmbientGlow.kt`, the same one the glass floating
 * action button wears), clipped to the disc, so it never spills onto the content around it
 * (R-COMP-21); it brightens under the finger. The ring is the shared [MetoBorder]: the same faint
 * 2dp grey as the glass FAB and the selection controls.
 *
 * There is deliberately no Material ripple: a rectangular ripple around a circular disc reads as a
 * different shape than the control has. Pressing shrinks the disc and releasing pops it back past
 * its size, as on the selection controls; the caption does not scale, so a row of labels stays
 * steady while one of them is pressed.
 *
 * @param icon The action's icon, drawn in [tint]; decorative, because [label] names the button.
 * @param label The caption under the disc, and the button's accessibility label.
 * @param tint The icon colour and the colour the disc is lit in, e.g. one of `MetoAttachmentColors`.
 * @param enabled A disabled button does not respond and is drawn muted.
 * @param selected `null` for a plain action. A boolean makes the button one of a set of tools or
 *   modes (an editor's tool row): the selected one keeps its disc fully lit, wears a ring in its
 *   own colour instead of the neutral one and names itself in that colour, so the active tool is
 *   found at a glance; accessibility reads it as selected.
 * @param interactionSource Hoist this to observe or drive the press state from outside; a private
 *   one is created when omitted.
 */
@Composable
public fun MetoLabeledIconButton(
    icon: DrawableResource,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean? = null,
    interactionSource: MutableInteractionSource? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val motion = MaterialTheme.motionScheme
    val isPressed by source.collectIsPressedAsState()
    val isSelected = selected == true
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && enabled) PRESSED_SCALE else 1f,
        animationSpec = motion.fastSpatialSpec(),
        label = "metoLabeledIconButtonPress",
    )
    val lightIntensity by animateFloatAsState(
        targetValue = if ((isPressed && enabled) || isSelected) LIGHT_PRESSED_INTENSITY else LIGHT_IDLE_INTENSITY,
        animationSpec = motion.fastEffectsSpec(),
        label = "metoLabeledIconButtonLight",
    )
    val ringColor by animateColorAsState(
        targetValue = if (isSelected) tint.copy(alpha = SELECTED_RING_ALPHA) else MetoBorder.color,
        animationSpec = motion.fastEffectsSpec(),
        label = "metoLabeledIconButtonRing",
    )
    // One-shot pop on activation (grow past size, then settle), started from the click itself, so
    // keyboard and accessibility activations bounce too, not only touches.
    val clickScope = rememberCoroutineScope()
    val clickPop = remember { Animatable(1f) }

    Column(
        modifier = modifier
            .clickable(
                interactionSource = source,
                // No Material indication: the disc answers a press by shrinking and lighting up.
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    clickScope.launch {
                        clickPop.animateTo(CLICK_POP_SCALE, motion.fastSpatialSpec())
                        clickPop.animateTo(1f, motion.fastSpatialSpec())
                    }
                    onClick()
                },
            )
            .padding(vertical = MetoSpacing.xs)
            .semantics { if (selected != null) this.selected = selected },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        Box(
            modifier = Modifier
                .size(MetoSpacing.touchTarget)
                .graphicsLayer {
                    // Animated values are read in the layer phase only (R-PERF-5, R-COMP-26).
                    val scale = pressScale * clickPop.value
                    scaleX = scale
                    scaleY = scale
                    if (!enabled) alpha = DISABLED_ALPHA
                }
                .clip(CircleShape)
                // The falloff reaches exactly the ring, so the light dies out at the edge instead
                // of being cut off there by the clip: centre outward, as the disc is lit.
                .drawBehind {
                    drawRadialLight(color = tint, radius = size.minDimension / 2f, intensity = lightIntensity)
                }
                .border(width = MetoBorder.width, color = ringColor, shape = CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painter = painterResource(icon), contentDescription = null, tint = tint)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            // The disc dims in its own layer; the caption dims here, so a disabled button is muted
            // as a whole and still legible (R-COMP-20). The selected tool is named in its colour.
            color = (if (isSelected) tint else MaterialTheme.colorScheme.onSurfaceVariant).let {
                if (enabled) it else it.copy(alpha = DISABLED_ALPHA)
            },
            textAlign = TextAlign.Center,
            maxLines = LABEL_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A 48dp disc shrinks less than the 24dp selection controls (0.84 there): the same few dp of
 * travel reads as a press on both, while the same ratio here would move twice as far.
 */
private const val PRESSED_SCALE = 0.9f

/** Grows past its size on activation, then settles — the selection controls' pop. */
private const val CLICK_POP_SCALE = 1.12f

private const val DISABLED_ALPHA = 0.38f
private const val LABEL_MAX_LINES = 2

/** The selected tool's ring: its own colour, softened so it reads as a ring and not a fill. */
private const val SELECTED_RING_ALPHA = 0.7f
