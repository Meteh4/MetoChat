@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.databasesDir
import io.github.vinceglb.filekit.filesDir
import io.github.vinceglb.filekit.path
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey

/**
 * Keeps MetoChat's own data out of the iCloud/iTunes backup (ADR 0048 §2.5).
 *
 * Two directories matter, and both hold what E2EE promises stays on this device: [databasesDir]
 * holds the Room database, the no-backup device installation ID and the native MLS/SQLCipher vault
 * (whose OS key lives in this-device-only Keychain). It also holds the legacy `crypto:` identity
 * key. [filesDir] holds decrypted sealed-media copies, the outbox and the sticker library. An
 * app container is in the device backup by default, so without this the key travels to iCloud and a
 * restore on another device can read history that the backup password was supposed to guard.
 *
 * The directories hold nothing the user would miss in a restore: history comes back from the server
 * as ciphertext (and is readable again after the password-sealed key restore), and the settings that
 * should follow the user live in `NSUserDefaults`.
 *
 * Called once from the iOS entry point, before anything touches the database.
 */
// NSURL.setResourceValue is a cinterop binding with an NSError** out-parameter; Kotlin 2.4 marks
// those declarations @ExperimentalForeignApi (ERROR-level opt-in), so the call site must opt in.
@OptIn(ExperimentalForeignApi::class)
public fun excludeAppDataFromBackup() {
    val log = Logger.withTag("BackupExclusions")
    listOf(
        // The identity key and the whole local cache.
        FileKit.databasesDir.path,
        // Decrypted media, the outbox and the sticker library.
        FileKit.filesDir.path,
    ).forEach { path ->
        runCatching {
            NSURL.fileURLWithPath(path).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
        }.onFailure { error -> log.w(error) { "Excluding $path from the device backup failed" } }
    }
}
