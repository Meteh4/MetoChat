@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.metoly.metochat

import platform.Foundation.NSFileManager
import com.metoly.metochat.core.model.media.LocalFile

internal actual fun discardNativeShare(id: String, files: List<LocalFile>, deleteFiles: Boolean) {
    // Only IDs created by our native extension can name files in the shared container.
    if (id.any { !it.isLetterOrDigit() && it != '-' }) return
    val manager = NSFileManager.defaultManager
    val container = manager.containerURLForSecurityApplicationGroupIdentifier("group.com.metoly.metochat.Metochat") ?: return
    val receipt = container.URLByAppendingPathComponent("pending-$id.json") ?: return
    manager.removeItemAtURL(receipt, error = null)
    if (deleteFiles) {
        val folder = container.URLByAppendingPathComponent("incoming-$id") ?: return
        manager.removeItemAtURL(folder, error = null)
    }
}

internal actual fun wasNativeShareHandled(id: String): Boolean = false

internal actual fun persistNativeShare(share: IncomingShare) = Unit
internal actual fun readNativeShares(): List<String> = emptyList()

internal actual fun canReadNativeFile(file: LocalFile): Boolean =
    NSFileManager.defaultManager.fileExistsAtPath(file.uri)
