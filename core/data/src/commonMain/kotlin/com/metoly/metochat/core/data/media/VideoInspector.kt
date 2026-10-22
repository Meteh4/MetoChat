@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import kotlinx.serialization.Serializable

/** Reads what a video bubble needs before the video is uploaded. Platform specific. */
internal interface VideoInspector {

    /** Never throws: unknown values are `null` (the bubble then shows a placeholder). */
    @Suppress("unused") // Used by platform implementations in androidMain and iosMain.
    suspend fun inspect(uri: String): VideoDetails
}

/**
 * Facts about a local video. [thumbnailJpeg] is a JPEG of an early frame, already downscaled.
 *
 * @property isHdr the picture is 10 bits or more, or has an HDR transfer: an 8-bit encode would
 *   flatten it, so it is never re-encoded (ADR 0043 §3).
 */
@Serializable
internal data class VideoDetails(
    val width: Int? = null,
    val height: Int? = null,
    val durationMillis: Long? = null,
    val thumbnailJpeg: ByteArray? = null,
    val isHdr: Boolean = false,
) {
    /** The shorter side of the picture; `null` when the size is unknown. */
    val shortSide: Int? get() = if (width != null && height != null) minOf(width, height) else null

    override fun equals(other: Any?): Boolean =
        other is VideoDetails && width == other.width && height == other.height &&
            durationMillis == other.durationMillis && isHdr == other.isHdr &&
            thumbnailJpeg contentEquals other.thumbnailJpeg

    override fun hashCode(): Int {
        var result = width ?: 0
        result = 31 * result + (height ?: 0)
        result = 31 * result + (durationMillis?.hashCode() ?: 0)
        result = 31 * result + thumbnailJpeg.contentHashCode()
        result = 31 * result + isHdr.hashCode()
        return result
    }

    companion object {
        /** Longest side of a video thumbnail. */
        const val THUMBNAIL_MAX_DIMENSION: Int = 480
        const val THUMBNAIL_QUALITY: Int = 75
    }
}
