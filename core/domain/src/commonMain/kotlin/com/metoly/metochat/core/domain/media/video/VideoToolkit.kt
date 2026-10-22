@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.video

/**
 * The platform's reading of a picked video for the media editor's video tools (ADR 0028): its
 * facts and a row of frames for the trim strip. A device without a video toolkit sends videos as
 * picked and the editor hides the tools there, saying so with the video's size (ADR 0043).
 */
public interface VideoToolkit {

    /** `false` where videos can be neither trimmed, muted nor compressed. */
    public val isSupported: Boolean

    /**
     * Reads [uri]: its length and displayed size, and [frameCount] JPEG frames at even intervals
     * over it, each at most [frameMaxDimension] px on its longer side. Never throws: a video that
     * cannot be read comes back with what could be read, possibly nothing.
     */
    @Suppress("unused") // Used by platform implementations in androidMain and iosMain.
    public suspend fun preview(uri: String, frameCount: Int, frameMaxDimension: Int): VideoPreview
}

/**
 * What [VideoToolkit.preview] read.
 *
 * @property durationMillis the video's length; `null` when unknown.
 * @property width the displayed width in pixels (turned as recorded); `null` when unknown.
 * @property height the displayed height in pixels; `null` when unknown.
 * @property frames JPEGs from the start to the end of the video, oldest first; empty when none
 *   could be read.
 * @property isHdr the picture is 10 bits or more, or has an HDR transfer: it is sent as recorded
 *   rather than flattened by an 8-bit encode (ADR 0043 §3), and the estimate says so.
 */
public class VideoPreview(
    public val durationMillis: Long?,
    public val width: Int?,
    public val height: Int?,
    public val frames: List<ByteArray>,
    public val isHdr: Boolean = false,
) {
    /** The shorter side of the picture; `null` when the size is unknown. */
    public val shortSide: Int? get() = if (width != null && height != null) minOf(width, height) else null

    public companion object {
        /** A video that could not be read at all. */
        public val Empty: VideoPreview =
            VideoPreview(durationMillis = null, width = null, height = null, frames = emptyList())
    }
}

/** Platforms without a video toolkit. */
public object NoVideoToolkit : VideoToolkit {
    override val isSupported: Boolean = false

    override suspend fun preview(uri: String, frameCount: Int, frameMaxDimension: Int): VideoPreview =
        VideoPreview.Empty
}
