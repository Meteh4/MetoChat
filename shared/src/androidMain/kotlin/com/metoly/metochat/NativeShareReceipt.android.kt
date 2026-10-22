package com.metoly.metochat

import android.content.Context
import com.metoly.metochat.core.model.media.LocalFile
import java.io.File
import kotlinx.serialization.json.Json
import org.koin.mp.KoinPlatform

private fun receiptsContext() = KoinPlatform.getKoinOrNull()?.getOrNull<Context>()
private fun receipts() = receiptsContext()
    ?.getSharedPreferences("incoming-share-receipts", Context.MODE_PRIVATE)

internal actual fun discardNativeShare(id: String, files: List<LocalFile>, deleteFiles: Boolean) {
    if (deleteFiles) {
        val base = receiptsContext()?.cacheDir?.resolve("incoming")?.canonicalFile
        files.forEach { file ->
            val target = File(file.uri).canonicalFile
            if (base != null && target.path.startsWith(base.path + File.separator)) {
                target.delete()
                target.parentFile?.delete()
            }
        }
    }
    receiptsContext()?.filesDir?.resolve("incoming-pending/pending-$id.json")?.delete()
    val preferences = receipts() ?: return
    val recent = preferences.getStringSet("handled", emptySet()).orEmpty().toMutableList()
    recent.remove(id)
    recent.add(id)
    preferences.edit().putStringSet("handled", recent.takeLast(128).toSet()).apply()
}

internal actual fun wasNativeShareHandled(id: String): Boolean =
    receipts()?.getStringSet("handled", emptySet())?.contains(id) == true

internal actual fun persistNativeShare(share: IncomingShare) {
    val folder = receiptsContext()?.filesDir?.resolve("incoming-pending")?.apply { mkdirs() } ?: return
    if (share.id.any { !it.isLetterOrDigit() && it != '-' }) return
    val target = File(folder, "pending-${share.id}.json")
    if (target.exists()) return
    val temporary = File(folder, "pending-${share.id}.tmp")
    runCatching {
        temporary.writeText(Json.encodeToString(share))
        if (!temporary.renameTo(target)) error("Could not save incoming share")
    }.onFailure { temporary.delete() }
}

internal actual fun readNativeShares(): List<String> =
    receiptsContext()?.filesDir?.resolve("incoming-pending")
        ?.listFiles { file -> file.name.startsWith("pending-") && file.extension == "json" }
        ?.sortedBy { it.lastModified() }?.mapNotNull { runCatching { it.readText() }.getOrNull() }.orEmpty()

internal actual fun canReadNativeFile(file: LocalFile): Boolean =
    File(file.uri).let { it.isFile && it.length() > 0 }
