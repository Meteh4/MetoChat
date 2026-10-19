@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.sticker.StickerLibraryError

/** Saves a processed transparent PNG/WebP in a local pack. */
public class SaveStickerUseCase(private val repository: StickerLibraryRepository) {
    public suspend operator fun invoke(
        packId: String,
        name: String,
        mimeType: String,
        bytes: ByteArray,
    ): AppResult<Unit, StickerLibraryError> = repository.saveSticker(packId, name, mimeType, bytes)
}
