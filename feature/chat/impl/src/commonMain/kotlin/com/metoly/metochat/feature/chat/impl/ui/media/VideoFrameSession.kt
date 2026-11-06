@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size

/** A fresh surface and readiness state for every resolved source or explicit reopen. */
internal data class VideoFrameSessionKey(val uri: String?, val revision: Long, val localRetry: Long)

/** Kept separately for each session so a late callback cannot mark its replacement ready. */
internal class VideoFrameSession {
    var hasFrame: Boolean by mutableStateOf(false)
        private set
    var size: Size? by mutableStateOf(null)
        private set

    fun report(ready: Boolean, frameSize: Size?) {
        hasFrame = ready
        size = frameSize
    }

    fun reset() = report(false, null)
}
