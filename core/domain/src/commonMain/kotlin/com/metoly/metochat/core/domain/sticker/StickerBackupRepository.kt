@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import kotlinx.coroutines.flow.Flow

/**
 * The private, asynchronous backup of the signed-in user's sticker library
 * (`docs/adr/0012-sticker-library-backup.md`, `docs/adr/0041-sticker-backup-sync-visibility.md`).
 *
 * It is a port of its own rather than more methods on [StickerLibraryRepository]: the library is
 * local-first and always available, while the backup is a background detail with its own status
 * and its own triggers. Screens that only report the status (the sign-out guard) therefore do not
 * depend on the whole library.
 */
public interface StickerBackupRepository {

    /**
     * Reports how far the backup is. The value starts as [StickerBackupStatus.UpToDate] while the
     * stored pending markers are still being read, and never hides a pending change afterwards.
     */
    public fun observeBackupStatus(): Flow<StickerBackupStatus>

    /**
     * Asks for a reconcile now instead of waiting for the next trigger (the retry pause, the
     * periodic pull, a reconnection). Does nothing while signed out or offline.
     */
    public fun requestBackup()
}
