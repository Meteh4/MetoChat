@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.model.sticker.StickerPack
import kotlinx.coroutines.flow.Flow

/** Observes the current device's custom sticker library. */
public class ObserveStickerPacksUseCase(private val repository: StickerLibraryRepository) {
    public operator fun invoke(): Flow<List<StickerPack>> = repository.observePacks()
}
