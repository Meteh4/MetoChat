@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StickerBackupConflictPolicyTest {

    @Test
    fun newerActiveEditWinsOverOlderActiveEdit() {
        assertTrue(
            shouldPreferLocalStickerBackup(
                localUpdatedAtMillis = 20,
                localIsDeleted = false,
                remoteUpdatedAtMillis = 10,
                remoteIsDeleted = false,
            ),
        )
        assertFalse(
            shouldPreferLocalStickerBackup(
                localUpdatedAtMillis = 10,
                localIsDeleted = false,
                remoteUpdatedAtMillis = 20,
                remoteIsDeleted = false,
            ),
        )
    }

    @Test
    fun localTombstoneWinsEvenWhenItsClockIsOlder() {
        assertTrue(
            shouldPreferLocalStickerBackup(
                localUpdatedAtMillis = 1,
                localIsDeleted = true,
                remoteUpdatedAtMillis = 2_000,
                remoteIsDeleted = false,
            ),
        )
    }

    @Test
    fun remoteTombstoneWinsEvenWhenItsClockIsOlder() {
        assertFalse(
            shouldPreferLocalStickerBackup(
                localUpdatedAtMillis = 2_000,
                localIsDeleted = false,
                remoteUpdatedAtMillis = 1,
                remoteIsDeleted = true,
            ),
        )
    }

    @Test
    fun equalTimestampsKeepLocalCopy() {
        assertTrue(
            shouldPreferLocalStickerBackup(
                localUpdatedAtMillis = 1,
                localIsDeleted = false,
                remoteUpdatedAtMillis = 1,
                remoteIsDeleted = false,
            ),
        )
    }
}
