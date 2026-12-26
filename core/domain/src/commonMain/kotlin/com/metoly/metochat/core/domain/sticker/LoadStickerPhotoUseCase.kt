@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.sticker.StickerLibraryError

/** Reads an image selected for the sticker editor without modifying or uploading the original. */
public class LoadStickerPhotoUseCase(private val repository: StickerLibraryRepository) {
    public suspend operator fun invoke(file: LocalFile): AppResult<ByteArray, StickerLibraryError> =
        repository.loadPhoto(file)
}
