@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.sticker.StickerLibraryError

/** Creates a transparent image with the platform's on-device foreground-segmentation API. */
public class RemoveStickerBackgroundUseCase(private val repository: StickerLibraryRepository) {
    public val isSupported: Boolean get() = repository.canRemoveBackground

    public suspend operator fun invoke(file: LocalFile): AppResult<ByteArray, StickerLibraryError> =
        repository.removeBackground(file)
}
