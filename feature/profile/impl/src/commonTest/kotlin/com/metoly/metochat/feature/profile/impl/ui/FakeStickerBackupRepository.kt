@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import com.metoly.metochat.core.domain.sticker.StickerBackupRepository
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The private sticker backup as the profile tests see it: a status they can set, and a count of the
 * syncs that were requested (the sign-out guard only reads the status, so it stays `0`).
 */
internal class FakeStickerBackupRepository(
    initial: StickerBackupStatus = StickerBackupStatus.UpToDate,
) : StickerBackupRepository {

    private val mutableStatus = MutableStateFlow(initial)

    val status: StateFlow<StickerBackupStatus> = mutableStatus

    var requestCount: Int = 0
        private set

    /** Replaces the status, as the synchronizer does after reading the pending markers. */
    fun emit(next: StickerBackupStatus) {
        mutableStatus.value = next
    }

    override fun observeBackupStatus(): Flow<StickerBackupStatus> = status

    override fun requestBackup() {
        requestCount += 1
    }
}
