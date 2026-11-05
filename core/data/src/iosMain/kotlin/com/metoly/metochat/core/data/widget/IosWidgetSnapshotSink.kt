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
 * iOS side of the widget snapshot (ADR 0049 §2). The signed-in JSON is AES-GCM protected
 * with a device-only widget Keychain key before it and the Base64 avatar files are written into the App Group container (`group.com.metoly.metochat.Metochat`) that the app and the WidgetKit
 * extension share — the same container the Share Extension already uses.
 *
 * All writes use `NSString.writeToFile(..., atomically = true)`, so a widget never reads a
 * half-written snapshot and no Kotlin/Native binary-file (`NSData`) interop is needed. Existing
 * avatar files are left in place and only the unreferenced ones are pruned: removing and recreating
 * the directory on every publish made the widget flicker while its timeline reloaded (Y4).
 * WidgetKit reloads are requested by the [com.metoly.metochat.core.domain.widget.WidgetReloader]
 * binding in `IosKoinInitializer` once the publisher finishes writing.
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosWidgetSnapshotSink(
    private val protector: IosWidgetSnapshotProtector,
) : WidgetSnapshotSink {

    private val fileManager = NSFileManager.defaultManager

    override suspend fun publish(snapshotJson: String, avatars: Map<String, String>) =
        withContext(Dispatchers.IO) {
            val root = containerRoot() ?: error("Widget App Group container is unavailable")
            // Fail closed: an App Group file must never contain opened E2EE or chat metadata in
            // clear, even if Keychain is locked or the sharing entitlement is missing.
            val protected = protector.protect(snapshotJson) ?: error("Could not protect the widget snapshot")
            writeAvatars(root, avatars)
            writeText("$root/${WidgetContract.SNAPSHOT_FILE}", protected)
        }

    override suspend fun publishSignedOut(signedOutJson: String) = withContext(Dispatchers.IO) {
        val root = containerRoot() ?: error("Widget App Group container is unavailable")
        // The snapshot file stays: a missing file means "never published", while `signedIn = false`
        // is the real signed-out empty state the widget must show (K2).
        writeAvatars(root, emptyMap())
        writeText("$root/${WidgetContract.SNAPSHOT_FILE}", signedOutJson)
        check(protector.forget()) { "Could not revoke the widget snapshot key" }
    }

    /** Only missing files are written; files no longer referenced are removed (R-OFF-6). */
    private fun writeAvatars(root: String, avatars: Map<String, String>) {
        val avatarsDir = "$root/${WidgetContract.AVATARS_DIR}"
        fileManager.createDirectoryAtPath(root, true, null, null)
        fileManager.createDirectoryAtPath(avatarsDir, true, null, null)
        // Foundation returns NSString objects; `toString()` bridges them regardless of how the
        // Kotlin/Native binding types the NSArray element (List<String> vs List<NSString>).
        val existing = (fileManager.contentsOfDirectoryAtPath(avatarsDir, null) as? List<*>)
            .orEmpty()
            .map { it.toString() }
        existing.filterNot { it in avatars || it.endsWith(".tmp") }.forEach { name ->
            fileManager.removeItemAtPath("$avatarsDir/$name", null)
        }
        avatars.forEach { (fileName, base64) ->
            if (!fileManager.fileExistsAtPath("$avatarsDir/$fileName")) {
                writeText("$avatarsDir/$fileName", base64)
            }
        }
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
        val written = (text as NSString).writeToFile(path, true, NSUTF8StringEncoding, null)
        check(written) { "Could not write a widget file" }
    }
}
