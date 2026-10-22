@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * What a video bubble needs, read with the machine's `ffprobe` and `ffmpeg` (ADR 0043): the
 * picture size, the length and a JPEG of an early frame. Where the tools are missing the video is
 * still sent, without a thumbnail and without a length — the bubble then shows its name and size.
 */
internal class JvmVideoInspector(private val ioDispatcher: CoroutineDispatcher) : VideoInspector {

    private val log = Logger.withTag("VideoInspector")

    override suspend fun inspect(uri: String): VideoDetails = withContext(ioDispatcher) {
        if (!Ffmpeg.isAvailable) return@withContext VideoDetails()
        suspendRunCatching { read(uri) }
            .onFailure { log.w(it) { "The video could not be inspected" } }
            .getOrDefault(VideoDetails())
    }

    private suspend fun read(uri: String): VideoDetails {
        val input = Ffmpeg.inputFile(uri).absolutePath
        val probed = Ffmpeg.probe(input)
        val durationMillis = probed.durationMillis
        val at = (durationMillis?.div(THUMBNAIL_FRACTION) ?: 0L).coerceIn(0L, THUMBNAIL_LATEST_MILLIS)
        val thumbnail = Ffmpeg.runFfmpeg(
            FfmpegCommands.frame(input = input, atMillis = at, maxDimension = VideoDetails.THUMBNAIL_MAX_DIMENSION),
        ).takeIf { it.isSuccess }?.stdout?.takeIf { it.isNotEmpty() }
        return VideoDetails(
            width = probed.width,
            height = probed.height,
            durationMillis = durationMillis,
            thumbnailJpeg = thumbnail,
            isHdr = probed.isHdr,
        )
    }

    private companion object {
        /** A tenth in, or a second at the latest: an early frame, as the phones take. */
        const val THUMBNAIL_FRACTION = 10
        const val THUMBNAIL_LATEST_MILLIS = 1_000L
    }
}
