package com.metoly.metochat

import java.io.File
import com.metoly.metochat.core.model.media.LocalFile

internal actual fun discardNativeShare(id: String, files: List<LocalFile>, deleteFiles: Boolean) {
    if (id.any { !it.isLetterOrDigit() && it != '-' }) return
    val base = File(System.getProperty("java.io.tmpdir"), "metochat-incoming").canonicalFile
    File(base, "pending-$id.json").delete()
    if (deleteFiles) files.forEach { file ->
        val target = File(file.uri).canonicalFile
        if (target.path.startsWith(base.path + File.separator)) {
            target.delete()
            target.parentFile?.delete()
        }
    }
}

internal actual fun wasNativeShareHandled(id: String): Boolean = false

internal actual fun persistNativeShare(share: IncomingShare) = Unit
internal actual fun readNativeShares(): List<String> = emptyList()

internal actual fun canReadNativeFile(file: LocalFile): Boolean =
    File(file.uri).let { it.isFile && it.length() > 0 }
