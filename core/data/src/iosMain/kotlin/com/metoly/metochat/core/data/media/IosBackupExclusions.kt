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
 * Keeps MetoChat's own data out of the iCloud/iTunes backup.
 *
 * Two directories matter, and both hold account-local data that must stay on this device:
 * [databasesDir] holds the Room database (the offline cache, drafts and the outbox), and
 * [filesDir] holds downloaded media, the outbox files and the sticker library. An app container
 * is in the device backup by default, so without this a backup would carry one account's private
 * cache to another device.
 *
 * The directories hold nothing the user would miss in a restore: history comes back from the
 * server, and the settings that should follow the user live in `NSUserDefaults`.
 *
 * Called once from the iOS entry point, before anything touches the database.
 */
// NSURL.setResourceValue is a cinterop binding with an NSError** out-parameter; Kotlin 2.4 marks
// those declarations @ExperimentalForeignApi (ERROR-level opt-in), so the call site must opt in.
@OptIn(ExperimentalForeignApi::class)
public fun excludeAppDataFromBackup() {
    val log = Logger.withTag("BackupExclusions")
    listOf(
        // The whole local cache.
        FileKit.databasesDir.path,
        // Downloaded media, the outbox and the sticker library.
        FileKit.filesDir.path,
    ).forEach { path ->
        runCatching {
            NSURL.fileURLWithPath(path).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
        }.onFailure { error -> log.w(error) { "Excluding $path from the device backup failed" } }
    }
}
