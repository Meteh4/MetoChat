@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

/**
 * Resolves records with one-sided edits by client timestamp. Deletions are monotonic and always
 * beat an active copy, even when devices have different clocks; restoring means creating a new ID.
 */
internal fun shouldPreferLocalStickerBackup(
    localUpdatedAtMillis: Long,
    localIsDeleted: Boolean,
    remoteUpdatedAtMillis: Long,
    remoteIsDeleted: Boolean,
): Boolean =
    if (localIsDeleted != remoteIsDeleted) {
        localIsDeleted
    } else {
        localUpdatedAtMillis >= remoteUpdatedAtMillis
    }
