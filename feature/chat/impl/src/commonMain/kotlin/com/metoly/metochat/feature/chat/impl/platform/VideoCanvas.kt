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
 * [contentScale] picks the fit; the viewer passes [ContentScale.Fit]. [onFrameState] reports
 * readiness and, when available, the frame's displayed size. On iOS readiness reflects a frame;
 * the library surfaces on Android and desktop currently approximate it with playback state.
 */
@Composable
internal expect fun VideoCanvas(
    playerState: VideoPlayerState,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    onFrameState: (Boolean, Size?) -> Unit = { _, _ -> },
)

/**
 * The video's live width/height ratio: its metadata first, since `VideoPlayerState.aspectRatio`
 * is the 16:9 default forever on iOS (the state reads the video's size into a `val` once, at
 * construction — ADR 0031). Metadata lands with the video's size on every platform.
 */
internal fun liveVideoAspectRatio(playerState: VideoPlayerState): Float {
    val width = playerState.metadata.width
    val height = playerState.metadata.height
    if (width != null && height != null && width > 0 && height > 0) return width.toFloat() / height.toFloat()
    return playerState.aspectRatio.takeIf { it > 0f && it.isFinite() } ?: DEFAULT_ASPECT_RATIO
}

/**
 * The video's own size for the zoom bounds (`rememberMediaZoom`): its pixel size when known, so
 * Telephoto's zoom cap (3x) means what it means for photos — three times the pixels. A video
 * whose size is not known yet gets a 1080-line stand-in of the same shape, which keeps the cap
 * at three times its on-screen size either way.
 */
internal fun videoZoomContentSize(playerState: VideoPlayerState): Size {
    val width = playerState.metadata.width
    val height = playerState.metadata.height
    if (width != null && height != null && width > 0 && height > 0) return Size(width.toFloat(), height.toFloat())
    return Size(liveVideoAspectRatio(playerState) * ZOOM_REFERENCE_HEIGHT, ZOOM_REFERENCE_HEIGHT)
}

private const val DEFAULT_ASPECT_RATIO = 16f / 9f
private const val ZOOM_REFERENCE_HEIGHT = 1080f
