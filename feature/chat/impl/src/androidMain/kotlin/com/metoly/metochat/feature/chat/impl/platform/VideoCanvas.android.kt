@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import io.github.kdroidfilter.composemediaplayer.VideoPlayerSurface

/**
 * `null`: this platform's player turns the frames itself and reports the size it shows them at,
 * so [liveVideoAspectRatio] and [videoZoomContentSize] fall back to the metadata (ADR 0066 §7).
 */
@Suppress("UNUSED_PARAMETER") // The parameter is the platform seam; only iOS reads it.
internal actual fun videoDisplaySize(playerState: VideoPlayerState): Size? = null

/**
 * The library's own surface: it sizes its canvas from the video's aspect ratio, which
 * [VideoPlayerState.aspectRatio] reports live on Android and desktop (ADR 0031).
 */
@Composable
internal actual fun VideoCanvas(
    playerState: VideoPlayerState,
    modifier: Modifier,
    contentScale: ContentScale,
) {
    VideoPlayerSurface(playerState = playerState, modifier = modifier, contentScale = contentScale)
}
