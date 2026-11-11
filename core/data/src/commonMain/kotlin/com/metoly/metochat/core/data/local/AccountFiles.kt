@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.media.LocalFileStore

private val log = Logger.withTag("AccountFiles")

/**
 * Deletes every file this device holds **for the account it is about to stop holding**: the outbox, the sticker library, the downloaded
 * media, the exported archives, and the cache of decrypted copies an image loader needed in order to draw a sealed photo or poster frame.
 *
 * It is a function rather than five lines inside the sign-out flow because it is the whole of one promise — nothing of that account stays on
 * the device — and a promise that cannot be called directly cannot be proved directly. `SessionLocalDataOwner` calls it; the tests call it too,
 * with no coroutine scheduling in between.
 *
 * Every directory is attempted even when an earlier one fails: a device that cannot delete its outbox should still lose the plaintext of
 * protected photos in its cache. Each failure is logged with the directory it belongs to, and the caller is not interrupted.
 */
internal suspend fun wipeAccountFiles(files: LocalFileStore) {
    suspendRunCatching { files.delete(files.outboxRoot()) }
        .onFailure { log.w(it) { "Deleting the outbox files failed" } }
    suspendRunCatching { files.delete(files.stickerLibraryDirectory()) }
        .onFailure { log.w(it) { "Deleting the local sticker library files failed" } }
    // Media another account downloaded is that account's, not this device's to keep.
    suspendRunCatching { files.delete(files.mediaDirectory()) }
        .onFailure { log.w(it) { "Deleting the downloaded media files failed" } }
    suspendRunCatching { files.delete(files.exportsDirectory()) }
        .onFailure { log.w(it) { "Deleting the exported data archives failed" } }
    // P06-017: the same account's **decrypted** copies live in the cache, not in the media directory, and no record names them. Signing out
    // is the one moment the device promises to hold nothing of that account, so the cache goes with everything else; leaving it would keep
    // the plaintext of protected photos after the account it belonged to is gone.
    suspendRunCatching { files.delete(files.downloadsDirectory()) }
        .onFailure { log.w(it) { "Deleting the decrypted media cache failed" } }
}
