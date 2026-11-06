@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import io.github.kdroidfilter.composemediaplayer.VideoPlayerSurface
import kotlinx.coroutines.flow.first

/**
 * The library's own surface: it sizes its canvas from the video's aspect ratio, which
 * [VideoPlayerState.aspectRatio] reports live on Android and desktop (ADR 0031).
 */
@Composable
internal actual fun VideoCanvas(
    playerState: VideoPlayerState,
    modifier: Modifier,
    contentScale: ContentScale,
    onFrameState: (Boolean, Size?) -> Unit,
) {
    // The library does not expose first-frame readiness on this platform. Keep its existing
    // playback-based handoff; iOS supplies the actual frame state from its own renderer.
    val callback = rememberUpdatedState(onFrameState)
    LaunchedEffect(playerState) {
        callback.value(false, null)
        snapshotFlow { playerState.isPlaying }.first { it }
        callback.value(true, null)
    }
    VideoPlayerSurface(playerState = playerState, modifier = modifier, contentScale = contentScale)
}
