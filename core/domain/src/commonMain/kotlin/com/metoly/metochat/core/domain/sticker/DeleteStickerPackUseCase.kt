@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.sticker.StickerLibraryError

/** Deletes a local pack and its files. */
public class DeleteStickerPackUseCase(private val repository: StickerLibraryRepository) {
    public suspend operator fun invoke(packId: String): EmptyResult<StickerLibraryError> = repository.deletePack(packId)
}
