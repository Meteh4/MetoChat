@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.databasesDir
import io.github.vinceglb.filekit.path
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileProtectionCompleteUntilFirstUserAuthentication
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeDirectory
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey

/** Private files only, never the App Group. A failed backup exclusion blocks key/identity writes. */
@OptIn(ExperimentalForeignApi::class)
internal object IosProtectedLocalStorage {
    val manager: NSFileManager get() = NSFileManager.defaultManager
    val base: String get() = FileKit.databasesDir.path

    fun ensureDirectory(path: String) {
        check(manager.createDirectoryAtPath(path, true,
            mapOf(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication), null) &&
            isDirectory(path)) { "Protected iOS directory unavailable" }
        excludeFromBackup(path)
    }

    fun excludeFromBackup(path: String) {
        check(NSURL.fileURLWithPath(path).setResourceValue(
            true, forKey = NSURLIsExcludedFromBackupKey, error = null,
        )) { "iOS backup exclusion failed" }
    }

    fun isDirectory(path: String): Boolean =
        manager.attributesOfItemAtPath(path, null)?.get(NSFileType) == NSFileTypeDirectory

    fun isRegularFile(path: String): Boolean =
        manager.attributesOfItemAtPath(path, null)?.get(NSFileType) == NSFileTypeRegular

    fun contents(path: String): List<String> =
        (manager.contentsOfDirectoryAtPath(path, null) ?: error("Protected directory unreadable"))
            .map { it.toString() }
}
