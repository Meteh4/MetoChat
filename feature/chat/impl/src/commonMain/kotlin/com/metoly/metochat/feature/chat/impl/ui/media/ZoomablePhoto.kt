@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import co.touchlab.kermit.Logger
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.size.Scale
import coil3.request.ImageRequest
import com.metoly.metochat.core.designsystem.motion.metoSharedElement
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_photo
import com.metoly.metochat.feature.chat.impl.resources.chat_media_photo_with_position
import com.metoly.metochat.feature.chat.impl.resources.media_viewer_photo_error
import com.metoly.metochat.feature.chat.impl.ui.image.rememberThumbnail
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import me.saket.telephoto.zoomable.zoomable
import org.jetbrains.compose.resources.stringResource

internal const val QUARTER_TURN_DEGREES = 90f

/** How long a photo must be loading before its spinner shows: a cached one never flashes it. */
private const val PHOTO_LOADING_INDICATOR_DELAY_MS = 400L

/** How much smaller the stand-in decode is than the photo it stands in for. */
private const val PREVIEW_DIVISOR = 2

/** How long the sharp copy takes to fade in over the stand-in. */
private const val SHARP_REVEAL_MS = 160

/**
 * How much larger than the drawn edge the sharp decode is asked for: room for the 3× zoom cap
 * without asking for pixels the page can never show. Zooming past this stays sharp up to the
 * message's own maximum, and a phone's screen is already past it (see [viewerDecodeEdge]).
 */
private const val DECODE_HEADROOM = 2f

/** The smallest sharp decode: below this a page is a thumbnail pretending to be full screen. */
private const val MIN_DECODE_EDGE = 640

/** The step the decode edge snaps up to, so a resized window reuses one cache entry per step. */
private const val DECODE_EDGE_STEP = 64

/** How far the status pill darkens the photo behind it. */
private const val STATUS_ALPHA = 0.5f

/**
 * A photo with Telephoto zoom ([rememberMediaZoom], R-VIEW-3): pinch, double tap (cycles fit /
 * zoomed), one-finger zoom (double tap and drag), flings with rubber banding, mouse wheel on
 * desktop. A horizontal swipe pans while zoomed in and moves the pager once the photo's edge is
 * reached.
 *
 * [quarterTurns] rotates the photo for viewing only (the file is unchanged), animated; the zoom
 * resets and its bounds follow the rotated photo.
 *
 * A photo that is still arriving shows a spinner once it has taken a moment, and one that never
 * arrives says so: the page sits on the viewer's black canvas, so silence looks like a bug
 * (ADR 0063).
 */
@Composable
internal fun ZoomablePhoto(
    photo: MediaContentUi.Photo,
    quarterTurns: Int,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    /** The media viewer's page key: the photo grows out of the bubble that carried it (P5). */
    sharedKey: Any? = null,
    /** This page's place in the viewer (1-based) and how many pages it has; `0` outside a pager. */
    position: Int = 0,
    positionCount: Int = 0,
) {
    // Known up front for sent photos; otherwise read from the decoded image.
    var photoSize by remember(photo.source) {
        mutableStateOf(if (photo.width != null && photo.height != null) Size(photo.width.toFloat(), photo.height.toFloat()) else null)
    }
    var isLoaded by remember(photo.source) { mutableStateOf(false) }
    // The sharp copy fades in over the stand-in: they are the same picture at two sizes, and a
    // one-frame swap between them is a visible flicker.
    val sharpAlpha = remember(photo.source) { Animatable(0f) }
    LaunchedEffect(isLoaded) {
        if (isLoaded) sharpAlpha.animateTo(1f, tween(durationMillis = SHARP_REVEAL_MS))
    }
    var isFailed by remember(photo.source) { mutableStateOf(false) }
    // A spinner on every cached photo would be a flash, so it waits: by then the black canvas has
    // already been read as a fault (ADR 0063).
    var showsProgress by remember(photo.source) { mutableStateOf(false) }
    LaunchedEffect(photo.source, isLoaded, isFailed) {
        if (isLoaded || isFailed) {
            showsProgress = false
            return@LaunchedEffect
        }
        delay(PHOTO_LOADING_INDICATOR_DELAY_MS)
        showsProgress = true
    }
    val log = remember { Logger.withTag("MediaViewer") }
    val zoomState = rememberMediaZoom(photoSize, quarterTurns)
    val rotation by animateFloatAsState(
        targetValue = quarterTurns * QUARTER_TURN_DEGREES,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "photoRotation",
    )

    val context = LocalPlatformContext.current
    val description = if (positionCount > 0) {
        stringResource(Res.string.chat_media_photo_with_position, position, positionCount)
    } else {
        stringResource(Res.string.chat_media_photo)
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize().zoomable(state = zoomState, onClick = { onTap() })) {
        val viewport = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val fitted = fittedPhotoSize(viewport, photoSize)
        // The sharp decode is sized for the screen, not for the file: this page shows the photo
        // fitted inside the viewport, so that edge — not the file's own — decides how many pixels
        // are worth decoding. It is read from the viewport alone, so the answer does not change
        // when the photo's own size lands: one request, one decode.
        val decodeEdge = viewerDecodeEdge(max(viewport.width, viewport.height))
        val request = remember(context, photo.source, decodeEdge) {
            // Sharp when zoomed in, yet bounded: a photo still being sent may be a large original.
            ImageRequest.Builder(context).data(photo.source).size(decodeEdge).build()
        }
        val density = LocalDensity.current
        val drawnWidth = with(density) { fitted.width.toDp() }
        val drawnHeight = with(density) { fitted.height.toDp() }
        // The same photo at a fraction of the sharp decode's cost, drawn under it: the loader
        // answers it from the memory cache for a photo the chat has shown, so the page has pixels
        // on its first frame instead of black, and the sharp copy crossfades in over them.
        val previewWidth = with(density) { drawnWidth.roundToPx() } / PREVIEW_DIVISOR
        val previewHeight = with(density) { drawnHeight.roundToPx() } / PREVIEW_DIVISOR
        // No size yet means no stand-in: a request without a size would decode the file whole,
        // which is the cost this exists to avoid.
        val preview = if (previewWidth > 0 && previewHeight > 0) {
            rememberThumbnail(model = photo.source, widthPx = previewWidth, heightPx = previewHeight, scale = Scale.FIT)
        } else {
            null
        }
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(drawnWidth, drawnHeight)
                .graphicsLayer {
                    rotationZ = rotation
                    val scale = sidewaysScale(viewport, photoSize, rotation)
                    scaleX = scale
                    scaleY = scale
                },
        ) {
            if (preview != null) {
                AsyncImage(
                    model = preview,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            AsyncImage(
                model = request,
                contentDescription = description,
                contentScale = ContentScale.Fit,
                onSuccess = { success ->
                    if (photoSize == null) photoSize = success.painter.intrinsicSize.takeIf { it.isUsable() }
                    isLoaded = true
                },
                onError = { error ->
                    // A black page on a device leaves no trace otherwise: say which file failed and why.
                    log.w(error.result.throwable) { "A photo could not be loaded: ${photo.source}" }
                    isFailed = true
                },
                // Share the *visible photo*, not its full-screen (often letterboxed) zoom viewport.
                // On return the bubble's Crop then starts at the photo's own aspect ratio rather
                // than briefly painting a fullscreen crop before the bounds shrink.
                modifier = Modifier
                    .fillMaxSize()
                    .metoSharedElement(sharedKey)
                    .graphicsLayer { alpha = sharpAlpha.value },
            )
        }
        when {
            isFailed -> Text(
                text = stringResource(Res.string.media_viewer_photo_error),
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color.Black.copy(alpha = STATUS_ALPHA), MaterialTheme.shapes.small)
                    .padding(MetoSpacing.md)
                    // A screen reader is told the photo failed, rather than left on a silent canvas.
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
            showsProgress -> CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

/**
 * The long edge, in pixels, a page that draws a photo inside a [viewportLongEdge]-px viewport asks
 * the loader for: [DECODE_HEADROOM]× the edge the page can show, never past the message's own
 * maximum (a photo is at most `MessageLimits.MAX_IMAGE_DIMENSION` px on its long edge, ADR 0063)
 * and never under [MIN_DECODE_EDGE]. The answer is rounded up to [DECODE_EDGE_STEP] so a resized
 * desktop window reuses one cache entry per step instead of decoding again for every pixel.
 *
 * The fixed 2048 it replaces decoded ~12.6 MB for every photo, whatever the screen: a 900-px-tall
 * desktop window now decodes what it shows, and a phone — whose viewport is already taller than
 * the cap once doubled — keeps the cap it needs for its 3× zoom.
 */
internal fun viewerDecodeEdge(viewportLongEdge: Float): Int {
    if (!viewportLongEdge.isFinite() || viewportLongEdge <= 0f) return MIN_DECODE_EDGE
    val wanted = (viewportLongEdge * DECODE_HEADROOM).roundToInt()
        .coerceIn(MIN_DECODE_EDGE, MessageLimits.MAX_IMAGE_DIMENSION)
    val steps = (wanted + DECODE_EDGE_STEP - 1) / DECODE_EDGE_STEP
    return (steps * DECODE_EDGE_STEP).coerceAtMost(MessageLimits.MAX_IMAGE_DIMENSION)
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

internal fun Size.isUsable(): Boolean = width.isFinite() && height.isFinite() && width > 0f && height > 0f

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
