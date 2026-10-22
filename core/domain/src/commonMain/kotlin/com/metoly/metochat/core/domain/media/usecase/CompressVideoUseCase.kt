@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.domain.media.video.VideoCompressor
import com.metoly.metochat.core.domain.validation.MessageLimits

/**
 * What this device can do to a video before it is sent (ADR 0028, ADR 0043): whether it can be
 * trimmed and reduced at all, and how large a picked video may therefore be.
 *
 * The editor asks [isSupported] to decide between its video tools and an honest "sent as picked"
 * line with the size, and the chat asks [maxSourceBytes] before a file is even staged.
 */
public class CompressVideoUseCase(private val compressor: VideoCompressor) {

    /** `false` where a video goes out exactly as picked: it cannot be trimmed, muted or reduced. */
    public val isSupported: Boolean get() = compressor.isSupported

    /**
     * The largest picked video that can be sent from this device: [MessageLimits.MAX_VIDEO_SOURCE_BYTES]
     * where it is reduced to fit the upload limit, [MessageLimits.MAX_FILE_BYTES] where it is
     * uploaded as picked and must fit it already.
     */
    public val maxSourceBytes: Long
        get() = if (isSupported) MessageLimits.MAX_VIDEO_SOURCE_BYTES else MessageLimits.MAX_FILE_BYTES
}
