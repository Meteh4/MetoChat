@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import android.content.Context
import android.content.Intent
import com.metoly.metochat.core.model.widget.WidgetContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Android side of the widget snapshot (ADR 0049 §2). The Glance receivers run in this app's own
 * process, so `filesDir` is readable by them; it is also excluded from Auto Backup and
 * device-to-device transfer by `backup_rules.xml` / `data_extraction_rules.xml` (ADR 0048 §2.5), so
 * no message text leaves the device through a backup. A targeted `REFRESH_ACTION` broadcast tells
 * `WidgetRefreshReceiver` in `:androidApp` to redraw both widgets.
 */
internal class AndroidWidgetSnapshotSink(
    private val context: Context,
) : WidgetSnapshotSink {

    private val root: File get() = File(context.filesDir, WidgetContract.WIDGETS_DIR)
    private val avatarsDir: File get() = File(root, WidgetContract.AVATARS_DIR)
    private val snapshotFile: File get() = File(root, WidgetContract.SNAPSHOT_FILE)

    override suspend fun publish(snapshotJson: String, avatars: Map<String, String>) =
        withContext(Dispatchers.IO) {
            avatarsDir.mkdirs()
            // Drop photos no longer referenced so old accounts' avatars never linger (R-OFF-6).
            avatarsDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name !in avatars) file.delete()
            }
            avatars.forEach { (fileName, base64) ->
                File(avatarsDir, fileName).writeText(base64)
            }
            writeAtomically(snapshotFile, snapshotJson)
            refresh()
        }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        root.deleteRecursively()
        refresh()
    }

    /** A single rename: the widget never reads a half-written snapshot. */
    private fun writeAtomically(target: File, text: String) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(text)
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
    }

    /** `setPackage` keeps the broadcast inside this app while still reaching the manifest receiver. */
    private fun refresh() {
        context.sendBroadcast(Intent(WidgetContract.REFRESH_ACTION).setPackage(context.packageName))
    }
}
