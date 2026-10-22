@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.domain.media.video.VideoCompressor
import com.metoly.metochat.core.model.media.VideoEdits

/**
 * Writes a picked video as it is sent (ADR 0028): trimmed and muted as [VideoEdits] say and,
 * when asked, re-encoded to the quality level's picture size and bit rate
 * (`VideoCompressionPolicy`). Platform specific; the output is always MP4 with H.264 video and
 * AAC sound, which every player of the app reads.
 *
 * Also the platform's [VideoCompressor], so the editor learns from the same fact whether a video
 * can be reduced here at all (ADR 0043).
 */
internal interface VideoTranscoder : VideoCompressor {

    /** `false` where videos are sent as picked (Desktop without a local `ffmpeg`, ADR 0043). */
    override val isSupported: Boolean

    /**
     * Writes [uri] to [outputPath] with [edits] applied. With [reencode] the picture is scaled to
     * [edits]' quality level; without it the streams are copied where the platform can (a trim
     * then starts at the nearest keyframe before its start). [onProgress] is told 0..1 as the
     * work goes, from any thread. Throws when the video cannot be read or written; the caller
     * deletes a partial output.
     */
    suspend fun transcode(
        uri: String,
        edits: VideoEdits,
        reencode: Boolean,
        outputPath: String,
        onProgress: (Float) -> Unit,
    )
}

/**
 * The tools are here but cannot write H.264 (a distro build without `libx264`, ADR 0043): the app
 * says the video cannot be reduced instead of failing the send with "unreadable".
 */
internal class EncoderUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** There is not enough room on this device to write the outgoing video (ADR 0043). */
internal class InsufficientSpaceException(
    val neededBytes: Long,
    val availableBytes: Long,
) : Exception("Not enough space: $neededBytes bytes needed, $availableBytes available")

/** Platforms without a video encoder: videos are sent as picked. */
internal object NoVideoTranscoder : VideoTranscoder {
    override val isSupported: Boolean = false

    override suspend fun transcode(
        uri: String,
        edits: VideoEdits,
        reencode: Boolean,
        outputPath: String,
        onProgress: (Float) -> Unit,
    ) {
        error("Videos cannot be transcoded on this platform")
    }
}
