@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.metoly.metochat.core.designsystem.motion.metoSharedElement
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_photo
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_photo_error
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin
import me.saket.telephoto.zoomable.zoomable
import org.jetbrains.compose.resources.stringResource

internal const val QUARTER_TURN_DEGREES = 90f

/**
 * A photo with Telephoto zoom ([rememberMediaZoom], R-VIEW-3): pinch, double tap (cycles fit /
 * zoomed), one-finger zoom (double tap and drag), flings with rubber banding, mouse wheel on
 * desktop. A horizontal swipe pans while zoomed in and moves the pager once the photo's edge is
 * reached.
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
    /** The media viewer's page key: the photo grows out of the bubble that carried it (P5). */
    sharedKey: Any? = null,
) {
    // Known up front for sent photos; otherwise read from the decoded image.
    var photoSize by remember(photo.source) {
        mutableStateOf(if (photo.width != null && photo.height != null) Size(photo.width.toFloat(), photo.height.toFloat()) else null)
    }
    var loadFailed by remember(photo.source) { mutableStateOf(false) }
    val zoomState = rememberMediaZoom(photoSize, quarterTurns)
    val rotation by animateFloatAsState(
        targetValue = quarterTurns * QUARTER_TURN_DEGREES,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "photoRotation",
    )

    val context = LocalPlatformContext.current
    val request = remember(context, photo.source) {
        // Sharp when zoomed in, yet bounded: a photo still being sent may be a large original.
        ImageRequest.Builder(context).data(photo.source).size(MessageLimits.MAX_IMAGE_DIMENSION).build()
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize().zoomable(state = zoomState, onClick = { onTap() })) {
        val viewport = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val fitted = fittedPhotoSize(viewport, photoSize)
        val density = LocalDensity.current
        AsyncImage(
            model = request,
            contentDescription = stringResource(Res.string.chat_media_photo),
            contentScale = ContentScale.Fit,
            onLoading = { loadFailed = false },
            onError = { loadFailed = true },
            onSuccess = { success ->
                loadFailed = false
                if (photoSize == null) photoSize = success.painter.intrinsicSize.takeIf { it.isUsable() }
            },
            modifier = Modifier
                .align(Alignment.Center)
                .size(with(density) { fitted.width.toDp() }, with(density) { fitted.height.toDp() })
                // Share the *visible photo*, not its full-screen (often letterboxed) zoom viewport.
                // On return the bubble's Crop then starts at the photo's own aspect ratio rather
                // than briefly painting a fullscreen crop before the bounds shrink.
                .metoSharedElement(sharedKey)
                .graphicsLayer {
                    rotationZ = rotation
                    val scale = sidewaysScale(viewport, photoSize, rotation)
                    scaleX = scale
                    scaleY = scale
                },
        )
        if (loadFailed) {
            Text(
                text = stringResource(Res.string.media_viewer_photo_error),
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).padding(MetoSpacing.md),
            )
        }
    }
}

/** The visible Fit rectangle inside a viewer viewport, used as the shared element's resting bounds. */
internal fun fittedPhotoSize(viewport: Size, content: Size?): Size {
    if (!viewport.width.isFinite() || !viewport.height.isFinite() || viewport.width <= 0f || viewport.height <= 0f) {
        return Size.Zero
    }
    if (content == null || !content.isUsable()) {
        // Unknown dimensions must not make the first frame a full-screen shared rectangle.
        val edge = min(viewport.width, viewport.height)
        return Size(edge, edge)
    }
    val scale = min(viewport.width / content.width, viewport.height / content.height)
    return Size(content.width * scale, content.height * scale)
}

private fun Size.isUsable(): Boolean = width.isFinite() && height.isFinite() && width > 0f && height > 0f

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
