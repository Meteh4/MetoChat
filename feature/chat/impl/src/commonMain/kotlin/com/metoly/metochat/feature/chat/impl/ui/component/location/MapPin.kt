@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.location

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.location_pin_description
import org.jetbrains.compose.resources.stringResource

/** The pin's head radius; the pin is two of these wide and three tall, its tip two below the head's centre. */
private val PinHeadRadius = 12.dp
private val PinWidth = PinHeadRadius * 2
private val PinHeight = PinHeadRadius * 3
private val PinOutline = 1.dp

/** How far the pin lifts off the map while it moves. */
private val PinLift = 10.dp
private val ShadowWidth = 16.dp
private val ShadowHeight = 6.dp
private const val LIFTED_SHADOW_SCALE = 0.55f
private const val LIFTED_SHADOW_ALPHA = 0.5f
private const val PIN_HEAD_SWEEP_START = 150f
private const val PIN_HEAD_SWEEP = 240f
private const val PIN_DOT_FRACTION = 0.42f

/** A fixed, saturated pin red: map iconography, not a theme semantic, so it reads the same on every tile. */
private val PinColor = Color(0xFFE5484D)
private val PinDotColor = Color.White
private val PinOutlineColor = Color.Black.copy(alpha = 0.22f)
private val ShadowColor = Color.Black.copy(alpha = 0.32f)

/**
 * A map pin drawn with its tip at the centre of its own box, so a box centred on the map (or an
 * `OsmMapMarker`) points exactly at the spot. While [lifted] (the map is moving under it) the pin
 * rises and its shadow shrinks, and it drops back when the map rests — the pick-and-drop of every
 * maps app (R-MOT-1). The values are read in the draw phase only (R-MOT-4).
 */
@Composable
internal fun MapPin(modifier: Modifier = Modifier, lifted: Boolean = false) {
    val motion = MaterialTheme.motionScheme
    val liftFraction = animateFloatAsState(
        targetValue = if (lifted) 1f else 0f,
        animationSpec = motion.defaultSpatialSpec(),
        label = "mapPinLift",
    )
    val description = stringResource(Res.string.location_pin_description)
    val head = remember { Path() }
    Canvas(
        modifier = modifier
            .size(width = PinWidth, height = PinHeight * 2)
            .semantics {
                contentDescription = description
                role = Role.Image
            },
    ) {
        drawPinShadow(liftFraction)
        translate(top = -PinLift.toPx() * liftFraction.value) {
            drawPin(head)
        }
    }
}

/** The ellipse the pin stands on, at the tip: it shrinks and fades as the pin lifts. */
private fun DrawScope.drawPinShadow(liftFraction: State<Float>) {
    val tip = Offset(size.width / 2f, size.height / 2f)
    val shadowScale = 1f - (1f - LIFTED_SHADOW_SCALE) * liftFraction.value
    val alpha = 1f - (1f - LIFTED_SHADOW_ALPHA) * liftFraction.value
    val shadow = Size(ShadowWidth.toPx(), ShadowHeight.toPx())
    scale(scaleX = shadowScale, scaleY = shadowScale, pivot = tip) {
        drawOval(
            brush = Brush.radialGradient(
                colors = listOf(ShadowColor, Color.Transparent),
                center = tip,
                radius = shadow.width / 2f,
            ),
            topLeft = Offset(tip.x - shadow.width / 2f, tip.y - shadow.height / 2f),
            size = shadow,
            alpha = alpha,
        )
    }
}

/** The teardrop: a round head whose sides run straight down to the tip, a white dot in the head. */
private fun DrawScope.drawPin(head: Path) {
    val radius = PinHeadRadius.toPx()
    val tip = Offset(size.width / 2f, size.height / 2f)
    val headCenter = Offset(tip.x, tip.y - 2f * radius)
    head.rewind()
    head.arcTo(
        rect = Rect(center = headCenter, radius = radius),
        startAngleDegrees = PIN_HEAD_SWEEP_START,
        sweepAngleDegrees = PIN_HEAD_SWEEP,
        forceMoveTo = true,
    )
    head.lineTo(tip.x, tip.y)
    head.close()
    drawPath(head, color = PinColor)
    drawPath(head, color = PinOutlineColor, style = Stroke(width = PinOutline.toPx()))
    drawCircle(color = PinDotColor, radius = radius * PIN_DOT_FRACTION, center = headCenter)
}
