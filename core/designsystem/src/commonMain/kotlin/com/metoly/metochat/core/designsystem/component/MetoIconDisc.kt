@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * The app's subject disc: an [icon] in a round disc lit from the centre outward in the subject's
 * colour ([tint], which paints the icon too), inside the shared faint ring ([MetoBorder]). It is
 * the disc of [MetoSettingTile] and of the attachment menu's [MetoLabeledIconButton], on its own for
 * cards that name a subject without being a tile — a place in a location card, say — so every
 * subject in the app is introduced the same way.
 *
 * The light is the shared radial falloff (`MetoAmbientGlow.kt`), clipped to the disc
 * (R-COMP-21). [lightIntensity] is read in the draw phase only, so a caller may hand in an
 * animated value (brighter under a finger) without a recomposition per frame (R-MOT-4).
 *
 * @param contentDescription What the disc stands for, when it is the only thing saying it;
 *   `null` when the text beside it already does.
 * @param size The disc's diameter; the icon inside keeps its standard size.
 */
@Composable
public fun MetoIconDisc(
    icon: DrawableResource,
    tint: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    size: Dp = MetoIconDiscDefaults.Size,
    lightIntensity: () -> Float = { MetoIconDiscDefaults.IDLE_LIGHT },
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .drawBehind {
                drawRadialLight(color = tint, radius = this.size.minDimension / 2f, intensity = lightIntensity())
            }
            .border(width = MetoBorder.width, color = MetoBorder.color, shape = CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(MetoIconDiscDefaults.IconSize),
        )
    }
}

public object MetoIconDiscDefaults {
    /** The disc of a list tile: a touch target less the breathing room of its row. */
    public val Size: Dp = MetoSpacing.touchTarget - MetoSpacing.xs

    /** The standard icon size inside the disc. */
    public val IconSize: Dp = MetoSpacing.xl

    /** The light of a disc at rest; a pressed one goes up to [PRESSED_LIGHT]. */
    public const val IDLE_LIGHT: Float = LIGHT_IDLE_INTENSITY
    public const val PRESSED_LIGHT: Float = LIGHT_PRESSED_INTENSITY
}
