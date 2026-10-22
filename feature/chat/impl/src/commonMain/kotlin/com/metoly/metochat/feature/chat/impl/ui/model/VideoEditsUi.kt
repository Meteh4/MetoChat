@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.model.media.VideoEdits
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * What the user did to a staged video in the media editor (ADR 0028): the part that is kept and
 * whether the sound goes with it. The quality level is the attachment's own ([StagedAttachmentUi.quality]).
 * Nothing is rendered on the device until the message is sent: the edits travel in the draft and
 * the data layer applies them.
 *
 * @property trimStartMillis where the outgoing video starts in the picked one.
 * @property trimEndMillis where it ends; `null` keeps it to the end.
 * @property muted the sound is left out.
 */
@Immutable
@Serializable
internal data class VideoEditsUi(
    val trimStartMillis: Long = 0L,
    val trimEndMillis: Long? = null,
    val muted: Boolean = false,
) {
    val isTrimmed: Boolean get() = trimStartMillis > 0L || trimEndMillis != null

    /** Nothing was changed: the video goes out whole, with its sound. */
    val isIdentity: Boolean get() = !isTrimmed && !muted

    /** The length of the outgoing video when the picked one is [sourceDurationMillis] long. */
    fun keptDurationMillis(sourceDurationMillis: Long): Long =
        ((trimEndMillis ?: sourceDurationMillis).coerceAtMost(sourceDurationMillis) - trimStartMillis).coerceAtLeast(0L)

    fun toVideoEdits(quality: MediaQuality): VideoEdits =
        VideoEdits(trimStartMillis = trimStartMillis, trimEndMillis = trimEndMillis, muted = muted, quality = quality)
}

/**
 * What the platform read of a staged video for the editor's video tools: its length and
 * picture size, and a row of small frames across it for the trim strip and the tiles.
 *
 * @property key the staged file's key ([StagedAttachmentUi.key]).
 * @property isLoading the platform is still reading the video.
 * @property frames JPEG frames from the start to the end, oldest first; empty while loading, or
 *   when the video could not be read.
 * @property isHdr the picture is 10 bits or more, or has an HDR transfer: it is sent as recorded
 *   rather than flattened, so the estimate is the picked file's (ADR 0043 §3).
 */
@Immutable
@Serializable
internal data class VideoPreviewUi(
    val key: String,
    val isLoading: Boolean = false,
    val durationMillis: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    @Transient val frames: ImmutableList<VideoFrameUi> = persistentListOf(),
    val isHdr: Boolean = false,
) {
    /** The shorter side of the picture; `null` when unknown. */
    val shortSide: Int? get() = if (width != null && height != null) minOf(width, height) else null

    /** The frame nearest to [millis] into the video; `null` while there are none. */
    fun frameAt(millis: Long): VideoFrameUi? {
        val duration = durationMillis?.takeIf { it > 0 } ?: return frames.firstOrNull()
        if (frames.isEmpty()) return null
        val index = (millis.coerceIn(0L, duration) * frames.size / duration).toInt().coerceIn(0, frames.lastIndex)
        return frames[index]
    }

    companion object {
        /** Frames read per video: enough to fill the trim strip with slivers of each. */
        const val FRAME_COUNT = 10

        /** Longest side of a frame in pixels: a strip cell is a few dozen dp. */
        const val FRAME_MAX_DIMENSION = 160
    }
}

/** One small JPEG frame of a staged video. Compared by identity: a frame never changes. */
@Immutable
internal class VideoFrameUi(val jpeg: ByteArray)
