@file:Suppress("RedundantSuppression", "SpellCheckingInspection", "CAST_NEVER_SUCCEEDS", "UNCHECKED_CAST")

package com.metoly.metochat.core.data.widget

import com.metoly.metochat.core.model.widget.WidgetContract
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
// Wildcard: Foundation exposes Objective-C instance methods (e.g. NSString.writeToFile) through
// this package in Kotlin/Native, alongside the class and constant declarations.
import platform.Foundation.*

/**
 * iOS side of the widget snapshot (ADR 0049 §2). The JSON snapshot and the Base64 avatar files are
 * written into the App Group container (`group.com.metoly.metochat`) that the app and the
 * WidgetKit extension share — the same container the Share Extension already uses. WidgetKit cannot
 * be imported from Kotlin/Native, so the Swift app asks `WidgetCenter` to reload the timelines when
 * it enters the foreground or goes to the background (see `iOSApp.swift`); the widget itself also
 * refreshes on its timeline schedule.
 *
 * All writes are `NSString.writeToFile(..., atomically = true)`, so a widget never reads a
 * half-written snapshot and no Kotlin/Native binary-file (`NSData`) interop is needed.
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosWidgetSnapshotSink : WidgetSnapshotSink {

    private val fileManager = NSFileManager.defaultManager

    override suspend fun publish(snapshotJson: String, avatars: Map<String, String>) =
        withContext(Dispatchers.IO) {
            val root = containerRoot() ?: return@withContext
            val avatarsDir = "$root/${WidgetContract.AVATARS_DIR}"
            // Replace the whole directory: avatars no longer referenced never linger (R-OFF-6).
            fileManager.removeItemAtPath(avatarsDir, null)
            fileManager.createDirectoryAtPath(root, true, null, null)
            fileManager.createDirectoryAtPath(avatarsDir, true, null, null)
            avatars.forEach { (fileName, base64) ->
                writeText("$avatarsDir/$fileName", base64)
            }
            writeText("$root/${WidgetContract.SNAPSHOT_FILE}", snapshotJson)
        }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        val root = containerRoot() ?: return@withContext
        fileManager.removeItemAtPath(root, null)
    }

    private fun containerRoot(): String? {
        val container: NSURL = fileManager
            .containerURLForSecurityApplicationGroupIdentifier(WidgetContract.APP_GROUP_ID)
            ?: return null
        val containerPath = container.path ?: return null
        return "$containerPath/${WidgetContract.WIDGETS_DIR}"
    }

    private fun writeText(path: String, text: String) {
        // Kotlin/Native strings are bridged to NSString on Darwin; the cast is the standard
        // Foundation interop idiom. `atomically = true` keeps the write all-or-nothing.
        (text as NSString).writeToFile(path, true, NSUTF8StringEncoding, null)
    }
}
