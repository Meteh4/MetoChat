@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.sticker.StickerLibraryError

/** Copies selected transparent WebP/PNG stickers from Files or Photos into a local pack. */
public class ImportStickerFilesUseCase(private val repository: StickerLibraryRepository) {
    public suspend operator fun invoke(packId: String, files: List<LocalFile>): EmptyResult<StickerLibraryError> =
        repository.importStickers(packId, files)
}
