@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.model.sticker.StickerRef

/** Moves a sticker that was just sent to the front of the recent stickers. */
public class RecordStickerUseUseCase(private val repository: StickerLibraryRepository) {
    public suspend operator fun invoke(ref: StickerRef): Unit = repository.recordStickerUse(ref)
}
