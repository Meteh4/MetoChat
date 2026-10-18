@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.model.sticker.RecentSticker
import kotlinx.coroutines.flow.Flow

/** Observes the stickers sent lately from this device, newest first. */
public class ObserveRecentStickersUseCase(private val repository: StickerLibraryRepository) {
    public operator fun invoke(): Flow<List<RecentSticker>> = repository.observeRecentStickers()
}
