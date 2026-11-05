@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import android.content.Context
import com.metoly.metochat.core.model.widget.WidgetContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Android side of the widget snapshot (ADR 0049 §2). The Glance receivers run in this app's own
 * process, so `filesDir` is readable by them. Every signed-in JSON is additionally protected
 * with a device-only Android Keystore AES-GCM key, and the directory is excluded from Auto Backup
 * and device-to-device transfer by `backup_rules.xml` / `data_extraction_rules.xml` (ADR 0048 §2.5).
 *
 * Every file is written through a temporary file and a single rename, so a widget can never read a
 * half-written snapshot or avatar while the app publishes in the background.
 */
internal class AndroidWidgetSnapshotSink(
    private val context: Context,
) : WidgetSnapshotSink {

    private val root: File get() = File(context.filesDir, WidgetContract.WIDGETS_DIR)
    private val avatarsDir: File get() = File(root, WidgetContract.AVATARS_DIR)
    private val snapshotFile: File get() = File(root, WidgetContract.SNAPSHOT_FILE)

    override suspend fun publish(snapshotJson: String, avatars: Map<String, String>) =
        withContext(Dispatchers.IO) {
            // The file may contain opened E2EE: Keystore encryption is mandatory, not best-effort.
            val protected = AndroidWidgetSnapshotProtection.protect(snapshotJson)
            writeAvatars(avatars)
            writeAtomically(snapshotFile, protected)
        }

    override suspend fun publishSignedOut(signedOutJson: String) = withContext(Dispatchers.IO) {
        // Keep the snapshot file: an absent file means "never published", not "signed out" (K2).
        writeAvatars(emptyMap())
        writeAtomically(snapshotFile, signedOutJson)
        AndroidWidgetSnapshotProtection.forget()
    }

    /**
     * Only writes a file when it is new (or its content length changed) and prunes the rest.
     * Recreating every avatar on each publish makes the widget flicker while it re-reads them (Y4).
     */
    private fun writeAvatars(avatars: Map<String, String>) {
        avatarsDir.mkdirs()
        avatarsDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name !in avatars) file.delete()
        }
        avatars.forEach { (fileName, base64) ->
            val target = File(avatarsDir, fileName)
            if (!target.isFile || target.length() != base64.length.toLong()) {
                writeAtomically(target, base64)
            }
        }
    }

    /** A single rename: the widget never reads a half-written file. */
    private fun writeAtomically(target: File, text: String) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(text)
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }
}
