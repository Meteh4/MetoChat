@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.toSize
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_photo
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.ZoomableContentLocation
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import org.jetbrains.compose.resources.stringResource

/** How far a photo zooms in, relative to its own pixel size (Telephoto raises it for small photos). */
private const val MAX_ZOOM = 3f

internal const val QUARTER_TURN_DEGREES = 90f

/**
 * A photo with Telephoto zoom (ADR 0008): pinch, double tap (cycles fit / zoomed), one-finger
 * zoom (double tap and drag), flings with rubber banding, mouse wheel on desktop. A horizontal
 * swipe pans while zoomed in and moves the pager once the photo's edge is reached.
 *
 * [quarterTurns] rotates the photo for viewing only (the file is unchanged), animated; the zoom
 * resets and its bounds follow the rotated photo.
 */
@Composable
internal fun ZoomablePhoto(
    photo: MediaContentUi.Photo,
    quarterTurns: Int,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zoomState = rememberZoomableState(zoomSpec = ZoomSpec(maxZoomFactor = MAX_ZOOM))
    // Known up front for sent photos; otherwise read from the decoded image.
    var photoSize by remember(photo.source) {
        mutableStateOf(if (photo.width != null && photo.height != null) Size(photo.width.toFloat(), photo.height.toFloat()) else null)
    }
    var viewport by remember { mutableStateOf(Size.Zero) }
    val sideways = quarterTurns % 2 != 0
    val rotation by animateFloatAsState(
        targetValue = quarterTurns * QUARTER_TURN_DEGREES,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "photoRotation",
    )

    LaunchedEffect(zoomState, photoSize, sideways) {
        val size = photoSize?.let { if (sideways) Size(it.height, it.width) else it }
        zoomState.setContentLocation(ZoomableContentLocation.scaledInsideAndCenterAligned(size))
    }
    LaunchedEffect(zoomState, quarterTurns) {
        if (zoomState.zoomFraction?.let { it > 0f } == true) zoomState.resetZoom()
    }

    val context = LocalPlatformContext.current
    val request = remember(context, photo.source) {
        // Sharp when zoomed in, yet bounded: a photo still being sent may be a large original.
        ImageRequest.Builder(context).data(photo.source).size(MessageLimits.MAX_IMAGE_DIMENSION).build()
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { viewport = it.toSize() }
            .zoomable(state = zoomState, onClick = { onTap() }),
    ) {
        AsyncImage(
            model = request,
            contentDescription = stringResource(Res.string.chat_media_photo),
            contentScale = ContentScale.Fit,
            onSuccess = { success -> if (photoSize == null) photoSize = success.painter.intrinsicSize.takeIf { it.isUsable() } },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    rotationZ = rotation
                    val scale = sidewaysScale(viewport, photoSize, rotation)
                    scaleX = scale
                    scaleY = scale
                },
        )
    }
}

private fun Size.isUsable(): Boolean = this != Size.Unspecified && width > 0f && height > 0f

/**
 * The extra scale that keeps content of [content] size fitting the [viewport] while it is rotated
 * by [degrees]. It is 1 upright, the ratio of the sideways fit to the upright fit at a quarter
 * turn, and smoothly in between during the animation.
 */
internal fun sidewaysScale(viewport: Size, content: Size?, degrees: Float): Float {
    if (content == null || viewport.width <= 0f || viewport.height <= 0f || content.width <= 0f || content.height <= 0f) return 1f
    val upright = min(viewport.width / content.width, viewport.height / content.height)
    val turned = min(viewport.width / content.height, viewport.height / content.width)
    val turnedness = abs(sin(degrees * PI / HALF_TURN_DEGREES)).toFloat()
    return 1f + (turned / upright - 1f) * turnedness
}

private const val HALF_TURN_DEGREES = 180.0
