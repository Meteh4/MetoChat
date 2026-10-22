@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.model.media.VideoEdits
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Videos through the machine's own `ffmpeg` (ADR 0043): trimmed by seeking, muted by leaving the
 * audio track out, and re-encoded to H.264 and AAC at the quality level's short side and bit rate
 * where the policy asks for it. A video that needs no new picture has its streams copied; when
 * MP4 cannot hold them, it is encoded as recorded. Metadata of the original (time, camera,
 * location) is dropped, the colour of the picture is written back explicitly, and the file is
 * written with its index first so playback can start while it downloads.
 *
 * Two pictures are never re-encoded: one this build cannot encode (no `libx264`) and an HDR or
 * 10-bit one, which an 8-bit encode would flatten. Both are said out loud rather than degraded
 * silently.
 *
 * Nothing is bundled: where no `ffmpeg` is found, [isSupported] is `false` and the video goes out
 * as picked. Progress comes from ffmpeg's own report of what it has written.
 */
internal class JvmVideoTranscoder(private val ioDispatcher: CoroutineDispatcher) : VideoTranscoder {

    private val log = Logger.withTag("VideoTranscoder")

    /** One machine, one encode: two videos sent at once wait for each other (ADR 0043 §3). */
    private val permits = Semaphore(MAX_CONCURRENT_ENCODES)

    override val isSupported: Boolean get() = Ffmpeg.isAvailable

    override suspend fun transcode(
        uri: String,
        edits: VideoEdits,
        reencode: Boolean,
        outputPath: String,
        onProgress: (Float) -> Unit,
    ): Unit = permits.withPermit {
        withContext(ioDispatcher) {
            if (!isSupported) throw FfmpegException("Videos are sent as picked without ffmpeg")
            val input = Ffmpeg.inputFile(uri)
            val probed = Ffmpeg.probe(input.absolutePath)
            ensureRoom(input, outputPath)
            val encoding = encodingOf(reencode, probed)
            val durationMillis = probed.durationMillis
            val totalMillis = durationMillis?.let(edits::keptDurationMillis)
                ?: FfmpegCommands.trimDurationMillis(edits)
                ?: 0L
            val report: (String) -> Unit = { line -> FfmpegCommands.progress(line, totalMillis)?.let(onProgress) }
            val preset = FfmpegCommands.presetFor(durationMillis, input.length())
            onProgress(0f)
            var result = Ffmpeg.runFfmpeg(
                FfmpegCommands.transcode(
                    input = input.absolutePath,
                    output = outputPath,
                    edits = edits,
                    encoding = encoding,
                    withProgress = totalMillis > 0L,
                    preset = preset,
                    source = probed,
                ),
                report,
            )
            if (!result.isSuccess && encoding == VideoEncoding.Copy && !probed.isHdr) {
                // MP4 cannot hold every codec (VP9, Opus, an MPEG-TS stream): encode it as recorded.
                log.i { "Copying the streams of a video failed, encoding it instead: ${result.reason}" }
                result = Ffmpeg.runFfmpeg(
                    FfmpegCommands.transcode(
                        input = input.absolutePath,
                        output = outputPath,
                        edits = edits,
                        encoding = VideoEncoding.Original,
                        withProgress = totalMillis > 0L,
                        preset = preset,
                        source = probed,
                    ),
                    report,
                )
            }
            if (!result.isSuccess) throw FfmpegException("ffmpeg could not write the video: ${result.reason}")
            onProgress(1f)
        }
    }

    /**
     * How the picture is written: a copy where nothing about it changes; H.264 at the level where
     * a reduction was asked for; a copy again for an HDR picture, which must not be flattened
     * (ADR 0043 §3); and a refusal where the build cannot write H.264 at all — before a single
     * byte is written, instead of a failure halfway through a file.
     */
    private fun encodingOf(reencode: Boolean, probed: ProbedVideo): VideoEncoding = when {
        !reencode -> VideoEncoding.Copy
        probed.isHdr -> {
            log.i { "An HDR video is copied as recorded (${probed.pixelFormat}): the tools have no tone map" }
            VideoEncoding.Copy
        }
        Ffmpeg.canEncode() -> VideoEncoding.Level
        else -> throw EncoderUnavailableException(
            "This ffmpeg cannot write H.264: the video is sent as picked",
        )
    }

    /**
     * Refuses to start where the outgoing file cannot fit: the source is the upper bound of a copy,
     * and a half-written file the user has to delete is worse than a sentence.
     */
    private fun ensureRoom(input: File, outputPath: String) {
        val needed = input.length()
        // `usableSpace` answers 0 when the volume cannot be queried, which is not a refusal.
        val available = File(outputPath).parentFile?.usableSpace ?: return
        if (needed > 0L && available in 1 until needed) {
            log.w { "Not enough space to write a video: $needed bytes needed, $available available" }
            throw InsufficientSpaceException(neededBytes = needed, availableBytes = available)
        }
    }

    private companion object {
        /** How many videos may be encoded at the same time on one machine. */
        const val MAX_CONCURRENT_ENCODES = 2
    }
}
