@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import kotlinx.cinterop.ExperimentalForeignApi
// Wildcards: Objective-C category members are Kotlin extensions.
import platform.AVFoundation.*
import platform.CoreMedia.*
import platform.Foundation.NSURL

/** Audio length from AVFoundation. */
@OptIn(ExperimentalForeignApi::class)
internal class IosAudioInspector : AudioInspector {

    private val log = Logger.withTag("AudioInspector")

    override suspend fun durationMillis(uri: String): Long? = try {
        val url = if (uri.startsWith("file:")) NSURL.URLWithString(uri) else NSURL.fileURLWithPath(uri)
        url?.let { AVURLAsset(uRL = it, options = null) }
            ?.let { CMTimeGetSeconds(it.duration) }
            ?.takeIf { it.isFinite() && it > 0 }
            ?.let { (it * MILLIS_PER_SECOND).toLong() }
    } catch (error: Exception) {
        log.w(error) { "Reading an audio file failed" }
        null
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1000.0
    }
}
