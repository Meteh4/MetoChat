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
 * @param titleColor The title's colour: the theme's content colour, or `error` for a destructive
 *   action (with [tint] in the same colour, so the disc says it too).
 * @param leading What stands where the icon disc would, instead of it; `null` for the disc.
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
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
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
                .then(
                    if (onClick == null) {
                        Modifier
                    } else {
                        Modifier.clickable(
                            interactionSource = interactionSource,
                            // No Material indication: the tile shrinks and the disc lights up.
                            indication = null,
                            enabled = enabled,
                            role = Role.Button,
                            onClick = onClick,
                        )
                    },
                )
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

/** A whole tile travels far at a small ratio: a few dp is enough to read as a press. */
private const val PRESSED_SCALE = 0.97f

/** The theme's disabled content alpha. */
private const val DISABLED_ALPHA = 0.38f
private val DiscSize = MetoSpacing.touchTarget - MetoSpacing.xs
