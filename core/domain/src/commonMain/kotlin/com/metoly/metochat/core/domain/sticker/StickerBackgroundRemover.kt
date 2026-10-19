@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.sticker.StickerLibraryError

/** On-device platform implementation for foreground segmentation of a single photo. */
public interface StickerBackgroundRemover {
    /** `false` on platforms where no native on-device segmentation API is available. */
    public val isSupported: Boolean

    public suspend fun removeBackground(imageBytes: ByteArray): AppResult<ByteArray, StickerLibraryError>
}
