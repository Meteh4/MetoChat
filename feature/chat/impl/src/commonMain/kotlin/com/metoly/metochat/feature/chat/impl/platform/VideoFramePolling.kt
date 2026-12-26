@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * While playing, pace the frame pump with the display. A paused native player's item and clock
 * are not necessarily Compose state, so poll them at a bounded rate instead of waiting solely
 * for a snapshot event; resume immediately when observable playback starts again.
 */
internal suspend fun awaitVideoFrameOpportunity(
    isPlaying: () -> Boolean,
    awaitDisplayFrame: suspend () -> Unit,
) {
    if (isPlaying()) {
        awaitDisplayFrame()
    } else {
        withTimeoutOrNull(PAUSED_FRAME_POLL_MS) {
            snapshotFlow { isPlaying() }.first { it }
        }
    }
}

internal const val PAUSED_FRAME_POLL_MS = 100L
