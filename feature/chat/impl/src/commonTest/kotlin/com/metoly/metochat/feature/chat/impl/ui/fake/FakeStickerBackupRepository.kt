@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.fake

import com.metoly.metochat.core.domain.sticker.StickerBackupRepository
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** A backup whose status tests set directly, and which counts the retries it was asked for. */
internal class FakeStickerBackupRepository : StickerBackupRepository {

    val status = MutableStateFlow<StickerBackupStatus>(StickerBackupStatus.UpToDate)

    var requestCount: Int = 0
        private set

    override fun observeBackupStatus(): Flow<StickerBackupStatus> = status

    override fun requestBackup() {
        requestCount += 1
    }
}
