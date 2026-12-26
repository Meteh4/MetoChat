@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import com.metoly.metochat.core.model.sticker.StickerBackupDelayReason
import com.metoly.metochat.core.model.sticker.StickerBackupStatus

/**
 * The status shown for a library with [pendingChanges] rows waiting for the backup.
 *
 * Pending is what matters: with nothing waiting, a running reconcile is only a check for changes
 * made elsewhere and has nothing to report, so it stays [StickerBackupStatus.UpToDate] instead of
 * flashing "backing up" every few minutes. A failed attempt keeps the status delayed until a
 * successful reconcile clears the last pending row — a retry that is running is still a delay a
 * user should know about, rather than a promise that may fail again a second later.
 */
internal fun stickerBackupStatusOf(
    pendingChanges: Int,
    isOnline: Boolean,
    lastAttemptFailed: Boolean,
): StickerBackupStatus = when {
    pendingChanges <= 0 -> StickerBackupStatus.UpToDate
    !isOnline -> StickerBackupStatus.Delayed(pendingChanges, StickerBackupDelayReason.Offline)
    lastAttemptFailed -> StickerBackupStatus.Delayed(pendingChanges, StickerBackupDelayReason.Retrying)
    else -> StickerBackupStatus.BackingUp(pendingChanges)
}
