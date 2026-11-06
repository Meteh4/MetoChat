@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState

/**
 * The platform's video canvas: the player's frames inside [modifier], aspect-fitted and centered
 * like a gallery's full-screen player — the video's own box, black around it (ADR 0031).
 * [contentScale] picks the fit; the viewer passes [ContentScale.Fit].
 */
@Composable
internal expect fun VideoCanvas(
    playerState: VideoPlayerState,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
)

/**
 * The video's size **as it is shown** — its stored size with the track's own rotation applied —
 * or `null` where the platform's player turns the frames itself. Android's and the desktop's
 * surfaces do (their players report the displayed size and draw upright); iOS's does not, because
 * this module draws the frames (ADR 0031) and `AVPlayerItemVideoOutput` vends them as they are
 * *stored*: a phone's portrait video is a landscape frame plus a quarter turn on the track
 * (ADR 0066 §7). The canvas and the zoom bounds read this, so the box, the turned frame and the
 * zoom cap all come from the same size.
 */
internal expect fun videoDisplaySize(playerState: VideoPlayerState): Size?

/**
 * The video's live width/height ratio: the size it is shown at first, then `metadata`, since
 * `VideoPlayerState.aspectRatio` is the 16:9 default forever on iOS (the state reads the video's
 * size into a `val` once, at construction — ADR 0031). Metadata lands on every platform.
 * [displaySize] is a parameter so a caller that already read the track does not read it again,
 * and so the rule can be tested.
 */
internal fun liveVideoAspectRatio(
    playerState: VideoPlayerState,
    displaySize: Size? = videoDisplaySize(playerState),
): Float {
    displaySize.usable()?.let { return it.width / it.height }
    val width = playerState.metadata.width
    val height = playerState.metadata.height
    if (width != null && height != null && width > 0 && height > 0) return width.toFloat() / height.toFloat()
    return playerState.aspectRatio.takeIf { it > 0f && it.isFinite() } ?: DEFAULT_ASPECT_RATIO
}

/**
 * The video's own size for the zoom bounds (`rememberMediaZoom`): the size it is shown at when
 * known, so Telephoto's zoom cap (3x) means what it means for photos — three times the pixels. A
 * video whose size is not known yet gets a 1080-line stand-in of the same shape, which keeps the
 * cap at three times its on-screen size either way.
 */
internal fun videoZoomContentSize(
    playerState: VideoPlayerState,
    displaySize: Size? = videoDisplaySize(playerState),
): Size {
    displaySize.usable()?.let { return it }
    val width = playerState.metadata.width
    val height = playerState.metadata.height
    if (width != null && height != null && width > 0 && height > 0) return Size(width.toFloat(), height.toFloat())
    return Size(liveVideoAspectRatio(playerState, displaySize) * ZOOM_REFERENCE_HEIGHT, ZOOM_REFERENCE_HEIGHT)
}

/** The size when it can be drawn and measured against, `null` for a placeholder (0, NaN, ∞). */
private fun Size?.usable(): Size? =
    this?.takeIf { it.width > 0f && it.height > 0f && it.width.isFinite() && it.height.isFinite() }

private const val DEFAULT_ASPECT_RATIO = 16f / 9f
private const val ZOOM_REFERENCE_HEIGHT = 1080f
