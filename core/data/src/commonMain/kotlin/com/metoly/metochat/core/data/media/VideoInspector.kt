@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import kotlinx.serialization.Serializable

/** Reads what a video bubble needs before the video is uploaded. Platform specific. */
internal interface VideoInspector {

    /** Never throws: unknown values are `null` (the bubble then shows a placeholder). */
    @Suppress("unused") // Used by platform implementations in androidMain and iosMain.
    suspend fun inspect(uri: String): VideoDetails
}

/** Facts about a local video. [thumbnailJpeg] is a JPEG of an early frame, already downscaled. */
@Serializable
internal data class VideoDetails(
    val width: Int? = null,
    val height: Int? = null,
    val durationMillis: Long? = null,
    val thumbnailJpeg: ByteArray? = null,
) {
    /** The shorter side of the picture; `null` when the size is unknown. */
    val shortSide: Int? get() = if (width != null && height != null) minOf(width, height) else null

    override fun equals(other: Any?): Boolean =
        other is VideoDetails && width == other.width && height == other.height &&
            durationMillis == other.durationMillis &&
            thumbnailJpeg contentEquals other.thumbnailJpeg

    override fun hashCode(): Int {
        var result = width ?: 0
        result = 31 * result + (height ?: 0)
        result = 31 * result + (durationMillis?.hashCode() ?: 0)
        result = 31 * result + thumbnailJpeg.contentHashCode()
        return result
    }

    companion object {
        /** Longest side of a video thumbnail. */
        const val THUMBNAIL_MAX_DIMENSION: Int = 480
        const val THUMBNAIL_QUALITY: Int = 75
    }
}

/**
 * Platforms that cannot read a video (the Desktop, ADR 0044): a bubble shows the file's name and
 * size instead of a thumbnail and a length, and the media editor offers no trim strip.
 */
internal object NoVideoInspector : VideoInspector {
    override suspend fun inspect(uri: String): VideoDetails = VideoDetails()
}
