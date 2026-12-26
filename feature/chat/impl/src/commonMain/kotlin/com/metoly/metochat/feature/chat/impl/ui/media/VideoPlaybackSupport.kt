@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState

/**
 * The part of a video that plays ([VideoPlayback.window], ADR 0028), in milliseconds of the
 * whole video.
 *
 * @property endMillis `null` plays to the end.
 */
internal data class PlaybackWindow(val startMillis: Long, val endMillis: Long?)

/** The [VideoPlayback] of [player], following its clock for as long as the player lives. */
@Composable
internal fun rememberVideoPlayback(player: VideoPlayerState): VideoPlayback {
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val playback = remember(player, scope, lifecycle) {
        VideoPlayback(player, scope, isForeground = { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) })
    }
    LaunchedEffect(playback) { playback.follow() }
    return playback
}
