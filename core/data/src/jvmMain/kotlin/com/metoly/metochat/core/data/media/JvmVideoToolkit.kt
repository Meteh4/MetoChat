@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.domain.media.video.VideoPreview
import com.metoly.metochat.core.domain.media.video.VideoToolkit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The facts and frames the media editor's video tools need, read with the machine's `ffprobe` and
 * `ffmpeg` (ADR 0028, ADR 0043). Each frame is one short ffmpeg run that seeks before it reads,
 * so a long video costs a keyframe jump rather than a decode from its start. Where the tools are
 * missing videos cannot be edited at all and [isSupported] is `false`.
 *
 * Never throws: a video that cannot be read comes back with whatever could be read.
 */
internal class JvmVideoToolkit(private val ioDispatcher: CoroutineDispatcher) : VideoToolkit {

    private val log = Logger.withTag("VideoToolkit")

    override val isSupported: Boolean get() = Ffmpeg.isAvailable

    override suspend fun preview(uri: String, frameCount: Int, frameMaxDimension: Int): VideoPreview =
        withContext(ioDispatcher) {
            if (!isSupported) return@withContext VideoPreview.Empty
            suspendRunCatching { read(uri, frameCount, frameMaxDimension) }
                .onFailure { log.w(it) { "The video could not be read for the editor" } }
                .getOrDefault(VideoPreview.Empty)
        }

    private suspend fun read(uri: String, frameCount: Int, frameMaxDimension: Int): VideoPreview {
        val input = Ffmpeg.inputFile(uri).absolutePath
        val probed = Ffmpeg.probe(input)
        val frames = FfmpegCommands.frameTimes(probed.durationMillis, frameCount).mapNotNull { atMillis ->
            Ffmpeg.runFfmpeg(FfmpegCommands.frame(input, atMillis, frameMaxDimension))
                .takeIf { it.isSuccess }
                ?.stdout
                ?.takeIf { it.isNotEmpty() }
        }
        return VideoPreview(
            durationMillis = probed.durationMillis,
            width = probed.width,
            height = probed.height,
            frames = frames,
            isHdr = probed.isHdr,
        )
    }
}
