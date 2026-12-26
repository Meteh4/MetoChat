@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import com.metoly.metochat.core.model.sticker.StickerBackupDelayReason
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class StickerBackupStatusPolicyTest {

    @Test
    fun `no pending changes is up to date even while a pull is running`() {
        assertEquals(
            StickerBackupStatus.UpToDate,
            stickerBackupStatusOf(pendingChanges = 0, isOnline = true, lastAttemptFailed = true),
        )
    }

    @Test
    fun `pending while online and healthy is backing up`() {
        assertEquals(
            StickerBackupStatus.BackingUp(pendingChanges = 3),
            stickerBackupStatusOf(pendingChanges = 3, isOnline = true, lastAttemptFailed = false),
        )
    }

    @Test
    fun `pending while offline is delayed and says why`() {
        assertEquals(
            StickerBackupStatus.Delayed(pendingChanges = 2, reason = StickerBackupDelayReason.Offline),
            stickerBackupStatusOf(pendingChanges = 2, isOnline = false, lastAttemptFailed = false),
        )
    }

    @Test
    fun `pending after a failed attempt is delayed even while online`() {
        assertEquals(
            StickerBackupStatus.Delayed(pendingChanges = 1, reason = StickerBackupDelayReason.Retrying),
            stickerBackupStatusOf(pendingChanges = 1, isOnline = true, lastAttemptFailed = true),
        )
    }

    @Test
    fun `offline wins over a failed attempt because it explains the delay best`() {
        assertEquals(
            StickerBackupStatus.Delayed(pendingChanges = 4, reason = StickerBackupDelayReason.Offline),
            stickerBackupStatusOf(pendingChanges = 4, isOnline = false, lastAttemptFailed = true),
        )
    }

    @Test
    fun `pending change count counts only what is still waiting`() {
        assertEquals(0, StickerBackupStatus.UpToDate.pendingChangeCount)
        assertEquals(5, StickerBackupStatus.BackingUp(pendingChanges = 5).pendingChangeCount)
        assertEquals(
            6,
            StickerBackupStatus.Delayed(pendingChanges = 6, reason = StickerBackupDelayReason.Offline)
                .pendingChangeCount,
        )
    }
}
