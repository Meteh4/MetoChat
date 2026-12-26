@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.location

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.location_device_position
import org.jetbrains.compose.resources.stringResource

private val HaloSize = 44.dp
private val DotRadius = 7.dp
private val RingWidth = 2.5.dp
private const val HALO_ALPHA = 0.18f

/** A fixed location blue, as on every map: the device, not a theme accent. */
internal val DeviceLocationColor = Color(0xFF1E88E5)
private val RingColor = Color.White

/**
 * Where the device is: the blue dot of every maps app, a white ring around it and a faint halo.
 * It is drawn with its center at the center of its box, for an `OsmMapMarker`. On arrival the
 * halo swells out from the dot once (R-MOT-1), then holds still — no pulsing loop on a map that
 * may stay open for a while.
 */
@Composable
internal fun DeviceLocationDot(modifier: Modifier = Modifier) {
    val motion = MaterialTheme.motionScheme
    val haloScale = remember { Animatable(0f) }
    val spec = motion.slowSpatialSpec<Float>()
    LaunchedEffect(haloScale) { haloScale.animateTo(1f, spec) }
    val description = stringResource(Res.string.location_device_position)
    Canvas(
        modifier = modifier
            .size(HaloSize)
            .semantics {
                contentDescription = description
                role = Role.Image
            },
    ) {
        drawCircle(
            color = DeviceLocationColor.copy(alpha = HALO_ALPHA),
            radius = size.minDimension / 2f * haloScale.value,
        )
        drawCircle(color = RingColor, radius = DotRadius.toPx() + RingWidth.toPx())
        drawCircle(color = DeviceLocationColor, radius = DotRadius.toPx())
    }
}
