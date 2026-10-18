@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.model.sticker.StickerPack

/** Creates a named pack in the current device's local sticker library. */
public class CreateStickerPackUseCase(private val repository: StickerLibraryRepository) {
    public suspend operator fun invoke(name: String): AppResult<StickerPack, StickerLibraryError> = repository.createPack(name)
}
