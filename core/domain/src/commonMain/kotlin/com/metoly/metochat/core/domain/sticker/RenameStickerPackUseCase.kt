@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.sticker.StickerLibraryError

/** Renames one of the user's sticker packs; the name follows the pack into its backup. */
public class RenameStickerPackUseCase(private val repository: StickerLibraryRepository) {
    public suspend operator fun invoke(packId: String, name: String): EmptyResult<StickerLibraryError> =
        repository.renamePack(packId, name)
}
