@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import kotlinx.coroutines.flow.Flow

/** Observes whether the sticker library still waits for its private backup. */
public class ObserveStickerBackupStatusUseCase(private val repository: StickerBackupRepository) {
    public operator fun invoke(): Flow<StickerBackupStatus> = repository.observeBackupStatus()
}
