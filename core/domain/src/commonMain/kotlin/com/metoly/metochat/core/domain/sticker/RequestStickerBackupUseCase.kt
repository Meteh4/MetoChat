@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

/** Starts a sticker-library backup attempt without waiting for the next automatic trigger. */
public class RequestStickerBackupUseCase(private val repository: StickerBackupRepository) {
    public operator fun invoke() {
        repository.requestBackup()
    }
}
