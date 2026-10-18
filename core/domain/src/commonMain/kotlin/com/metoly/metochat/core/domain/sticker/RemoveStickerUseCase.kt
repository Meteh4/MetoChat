@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.sticker.StickerLibraryError

/** Removes a custom sticker from a local pack. */
public class RemoveStickerUseCase(private val repository: StickerLibraryRepository) {
    public suspend operator fun invoke(packId: String, stickerId: String): EmptyResult<StickerLibraryError> =
        repository.removeSticker(packId, stickerId)
}
