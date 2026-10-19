@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/**
 * What is done to a video before it is sent, chosen in the media editor (ADR 0028) and applied
 * by the data layer when the message is prepared: the part that is kept, whether the sound goes
 * with it and how much it is reduced.
 *
 * @property trimStartMillis where the outgoing video starts in the picked one.
 * @property trimEndMillis where it ends; `null` keeps it to the end.
 * @property muted the sound is left out.
 * @property quality how much the picture is reduced ([MediaQuality.Standard] fits a phone
 *   screen, [MediaQuality.High] keeps more); a video already smaller than the level is not
 *   re-encoded for it.
 */
@Serializable
public data class VideoEdits(
    val trimStartMillis: Long = 0L,
    val trimEndMillis: Long? = null,
    val muted: Boolean = false,
    val quality: MediaQuality = MediaQuality.Standard,
) {
    /** Part of the video is cut away. */
    val isTrimmed: Boolean get() = trimStartMillis > 0L || trimEndMillis != null

    /** Nothing but the quality level: the video is sent whole, with its sound. */
    val isIdentity: Boolean get() = !isTrimmed && !muted

    /** The length of the outgoing video when the picked one is [sourceDurationMillis] long. */
    public fun keptDurationMillis(sourceDurationMillis: Long): Long =
        ((trimEndMillis ?: sourceDurationMillis).coerceAtMost(sourceDurationMillis) - trimStartMillis).coerceAtLeast(0L)

    public companion object {
        /** The video as picked. */
        public val None: VideoEdits = VideoEdits()
    }
}
