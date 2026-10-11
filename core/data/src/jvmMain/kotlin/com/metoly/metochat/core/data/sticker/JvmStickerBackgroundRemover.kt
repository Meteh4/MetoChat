package com.metoly.metochat.core.data.sticker

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.sticker.StickerBackgroundRemover
import com.metoly.metochat.core.model.sticker.StickerLibraryError

/** Desktop supports transparent PNG/WebP import and basic cropping, not automatic cutout. */
internal object JvmStickerBackgroundRemover : StickerBackgroundRemover {
    override val isSupported: Boolean = false

    override suspend fun removeBackground(imageBytes: ByteArray): AppResult<ByteArray, StickerLibraryError> =
        AppResult.Failure(StickerLibraryError.BackgroundRemovalUnavailable)
}
