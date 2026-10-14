package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * One tile of a settings list: the app's rounded list tile ([MetoGlassSurface]: glass over a
 * backdrop, the low container otherwise), stacked by the caller [MetoSpacing.sm] apart, never
 * rows inside one card divided by lines. Inside: the subject's [icon] in a round disc lit in the
 * subject's own colour ([tint], one of [MetoSettingColors]) with the shared faint ring — the
 * attach menu's disc, so the two read as one family — the [title], an optional quieter second
 * line ([supportingText]: what the tile holds, or its current value) and whatever the tile ends
 * in ([trailing]: a chevron for a tile that opens more, see [MetoDisclosureRow]; a switch; nothing
 * for a plain action such as "Leave group").
 *
 * With an [onClick] the whole tile is the target (at least [MetoSpacing.touchTarget] tall) and it
 * answers a press itself (R-COMP-24): it shrinks a little and the disc brightens under the
 * finger, and both spring back; there is no Material ripple. Without one it only informs. A
 * disabled tile is muted and does not respond.
 *
 * A list of people is the same tile with a person in the disc's place: [leading] replaces the
 * icon disc (an avatar, say), so members and settings read as one list language.
 *
 * A tile can also be one choice of a list ([selected] not `null`): it then carries selection
 * semantics (a radio button or a check box, by [role]) instead of a button's, and a chosen tile is
 * lit faintly in the brand colour under its content, so the choice reads from across the room and
 * not only from the control at its end.
 *
 * @param titleColor The title's colour: the theme's content colour, or `error` for a destructive
 *   action (with [tint] in the same colour, so the disc says it too).
 * @param leading What stands where the icon disc would, instead of it; `null` for the disc.
 * @param selected Whether this tile is the (or a) chosen one; `null` for a tile that is not a
 *   choice at all.
 * @param role What the tile is to accessibility services: [Role.Button] for an action,
 *   [Role.RadioButton] for one choice of many, [Role.Checkbox] for a choice that can be combined.
 */
@Composable
public fun MetoSettingTile(
    title: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    icon: DrawableResource? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    supportingText: String? = null,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    selected: Boolean? = null,
    role: Role = Role.Button,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val selection by animateFloatAsState(
        targetValue = if (selected == true) 1f else 0f,
        animationSpec = motion.fastEffectsSpec<Float>(),
        label = "metoSettingTileSelection",
    )
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && enabled) PRESSED_SCALE else 1f,
        animationSpec = motion.fastSpatialSpec<Float>(),
        label = "metoSettingTilePress",
    )
    val lightIntensity by animateFloatAsState(
        targetValue = if (isPressed && enabled) LIGHT_PRESSED_INTENSITY else LIGHT_IDLE_INTENSITY,
        animationSpec = motion.fastEffectsSpec<Float>(),
        label = "metoSettingTileLight",
    )

    MetoGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                // Animated values are read in the layer phase only (R-MOT-4).
                scaleX = pressScale
                scaleY = pressScale
                if (!enabled) alpha = DISABLED_ALPHA
            },
        shape = MaterialTheme.shapes.large,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = MetoSpacing.touchTarget + MetoSpacing.md)
                .then(tileInteraction(onClick, selected, role, enabled, interactionSource))
                // The chosen tile glows faintly under its content; read in draw only (R-MOT-4).
                .drawBehind {
                    if (selection > 0f) drawRect(colors.primary.copy(alpha = SELECTED_LIGHT_ALPHA * selection))
                }
                .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            if (leading != null) {
                leading()
            } else if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(DiscSize)
                        .clip(CircleShape)
                        // Lit from the centre outward, dying out exactly at the ring (R-COMP-21).
                        .drawBehind {
                            drawRadialLight(color = tint, radius = size.minDimension / 2f, intensity = lightIntensity)
                        }
                        .border(width = MetoBorder.width, color = MetoBorder.color, shape = CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(icon),
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(MetoSpacing.xl),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (supportingText != null) {
                    Text(
                        text = supportingText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailing?.invoke()
        }
    }
}

/**
 * How the tile answers the finger: nothing without an action; a button, a radio button or a check
 * box otherwise — always without Material indication, the tile shrinks and lights up instead.
 */
private fun tileInteraction(
    onClick: (() -> Unit)?,
    selected: Boolean?,
    role: Role,
    enabled: Boolean,
    interactionSource: MutableInteractionSource,
): Modifier = when {
    onClick == null -> Modifier
    selected != null && role == Role.Checkbox -> Modifier.toggleable(
        value = selected,
        interactionSource = interactionSource,
        indication = null,
        enabled = enabled,
        role = role,
        onValueChange = { onClick() },
    )
    selected != null -> Modifier.selectable(
        selected = selected,
        interactionSource = interactionSource,
        indication = null,
        enabled = enabled,
        role = role,
        onClick = onClick,
    )
    else -> Modifier.clickable(
        interactionSource = interactionSource,
        indication = null,
        enabled = enabled,
        role = role,
        onClick = onClick,
    )
}

/** A whole tile travels far at a small ratio: a few dp is enough to read as a press. */
private const val PRESSED_SCALE = 0.97f

/** The chosen tile's light: faint enough for the text, clear enough to find at a glance. */
private const val SELECTED_LIGHT_ALPHA = 0.12f

/** The theme's disabled content alpha. */
private const val DISABLED_ALPHA = 0.38f
private val DiscSize = MetoSpacing.touchTarget - MetoSpacing.xs
