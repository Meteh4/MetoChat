@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.sticker

import kotlinx.serialization.Serializable

/**
 * How far the private backup of this device's sticker library is from the local copy
 * (`docs/adr/0041-sticker-backup-sync-visibility.md`).
 *
 * The library itself is always usable offline; this value only describes the backup. It is
 * derived from rows flagged as not yet accepted by the account's backup, so it is durable: a
 * process death, a restart or a lost connection cannot make unsynced changes look backed up.
 *
 * @property pendingChanges how many local rows (packs and stickers) the backup does not have yet.
 */
@Serializable
public sealed interface StickerBackupStatus {

    /** Nothing on this device is waiting for the backup: the newest change has been accepted. */
    @Serializable
    public data object UpToDate : StickerBackupStatus

    /** [pendingChanges] local changes are on their way to the account's private backup. */
    @Serializable
    public data class BackingUp(public val pendingChanges: Int) : StickerBackupStatus

    /**
     * [pendingChanges] local changes wait: the device is offline, or the last attempt failed and
     * the synchronizer backs off before trying again ([reason]).
     */
    @Serializable
    public data class Delayed(
        public val pendingChanges: Int,
        public val reason: StickerBackupDelayReason,
    ) : StickerBackupStatus

    /** The number of local changes that are not in the backup yet; `0` when up to date. */
    public val pendingChangeCount: Int
        get() = when (this) {
            UpToDate -> 0
            is BackingUp -> pendingChanges
            is Delayed -> pendingChanges
        }
}

/** Why [StickerBackupStatus.Delayed] is not backing up at this moment. */
@Serializable
public enum class StickerBackupDelayReason {
    /** There is no connection; the backup resumes by itself when it returns. */
    Offline,

    /** The last attempt failed while online; it retries automatically with a growing pause. */
    Retrying,
}
