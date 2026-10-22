@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.video

import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.media.MediaQuality

/**
 * What a video's quality level means (ADR 0028), in one place for the editor's estimate and the
 * data layer's transcoding: the short side and bit rate of each level, when a video is
 * re-encoded for it, and about how large it comes out.
 */
public object VideoCompressionPolicy {

    /** The short side a video re-encoded in [quality] is scaled to. */
    public fun shortSide(quality: MediaQuality): Int = when (quality) {
        MediaQuality.Standard -> MessageLimits.VIDEO_STANDARD_SHORT_SIDE
        MediaQuality.High -> MessageLimits.VIDEO_HD_SHORT_SIDE
    }

    /** The bit rate a video re-encoded in [quality] aims for, in bits per second. */
    public fun bitrate(quality: MediaQuality): Int = when (quality) {
        MediaQuality.Standard -> MessageLimits.VIDEO_STANDARD_BITRATE
        MediaQuality.High -> MessageLimits.VIDEO_HD_BITRATE
    }

    /**
     * Whether a video of [shortSide] px streaming at [bitsPerSecond] is re-encoded for [quality]:
     * when its picture is larger than the level's or its rate clearly above it. A video already
     * within the level is sent as it is (its streams copied when it is trimmed or muted), as no
     * re-encoding makes a video better. Unknown facts count as within the level.
     */
    public fun needsReencoding(shortSide: Int?, bitsPerSecond: Long?, quality: MediaQuality): Boolean =
        (shortSide != null && shortSide > shortSide(quality)) ||
            (bitsPerSecond != null && bitsPerSecond > bitrate(quality) * BITRATE_HEADROOM)

    /**
     * About how many bytes [durationMillis] of a video come to when sent in [quality]: at the
     * level's rate when it is re-encoded, at its own rate otherwise, less the sound when [muted].
     * [sourceBytes] and [sourceDurationMillis] are the picked file's; [shortSide] its picture's.
     * With [allowsReencoding] `false` the video is not re-encoded whatever its size (a picture the
     * tools must not flatten, ADR 0043 §3), and the estimate stays at the source's own rate.
     */
    public fun estimateSentBytes(
        sourceBytes: Long,
        sourceDurationMillis: Long?,
        shortSide: Int?,
        durationMillis: Long,
        quality: MediaQuality,
        muted: Boolean,
        allowsReencoding: Boolean = true,
    ): Long {
        val sourceRate = bitsPerSecond(sourceBytes, sourceDurationMillis)
        val reencoded = allowsReencoding && needsReencoding(shortSide, sourceRate, quality)
        val videoRate = if (reencoded) bitrate(quality).toLong() else sourceRate ?: 0L
        val audioRate = if (muted) 0L else AUDIO_BITRATE
        return (videoRate + audioRate) * durationMillis / MILLIS_PER_SECOND / BITS_PER_BYTE
    }

    /** The overall rate of a file, in bits per second; `null` when its length is unknown. */
    public fun bitsPerSecond(sizeBytes: Long, durationMillis: Long?): Long? =
        durationMillis?.takeIf { it > 0 }?.let { sizeBytes * BITS_PER_BYTE * MILLIS_PER_SECOND / it }

    /** A rate this far above the level's still passes as the level: re-encoding would gain little. */
    private const val BITRATE_HEADROOM = 1.25

    /**
     * AAC as the transcoders write it, in bits per second: one constant, read by the estimate here
     * and by the encoders' own argument lists, so the promise and the file cannot drift apart.
     */
    public const val AUDIO_BITRATE: Long = 128_000L
    private const val BITS_PER_BYTE = 8L
    private const val MILLIS_PER_SECOND = 1000L
}
