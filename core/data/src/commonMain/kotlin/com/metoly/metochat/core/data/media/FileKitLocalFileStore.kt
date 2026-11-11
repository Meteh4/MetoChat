@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.atomicMove
import io.github.vinceglb.filekit.cacheDir
import io.github.vinceglb.filekit.copyTo
import io.github.vinceglb.filekit.createDirectories
import io.github.vinceglb.filekit.delete
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.exists
import io.github.vinceglb.filekit.filesDir
import io.github.vinceglb.filekit.isDirectory
import io.github.vinceglb.filekit.lastModified
import io.github.vinceglb.filekit.list
import io.github.vinceglb.filekit.parent
import io.github.vinceglb.filekit.path
import io.github.vinceglb.filekit.readBytes
import io.github.vinceglb.filekit.sink
import io.github.vinceglb.filekit.size
import io.github.vinceglb.filekit.source
import io.github.vinceglb.filekit.write
import kotlinx.io.RawSink
import kotlinx.io.RawSource

/** [LocalFileStore] on FileKit (Android, iOS and Desktop; `content://` URIs included). */
internal class FileKitLocalFileStore : LocalFileStore {

    override suspend fun readBytes(uri: String): ByteArray = PlatformFile(uri).readBytes()

    override fun open(uri: String): RawSource = PlatformFile(uri).source()

    override fun size(uri: String): Long = PlatformFile(uri).size()

    override fun exists(uri: String): Boolean = PlatformFile(uri).exists()

    override fun child(directory: String, name: String): String = (PlatformFile(directory) / name).path

    override suspend fun write(directory: String, name: String, bytes: ByteArray): String {
        val folder = PlatformFile(directory)
        folder.createDirectories()
        val file = folder / name
        file.write(bytes)
        return file.path
    }

    override fun createDirectory(path: String) {
        PlatformFile(path).createDirectories()
    }

    override fun create(path: String): RawSink {
        val file = PlatformFile(path)
        file.parent()?.createDirectories()
        return file.sink()
    }

    override suspend fun move(from: String, to: String) {
        PlatformFile(from).atomicMove(PlatformFile(to))
    }

    override suspend fun copy(from: String, to: String) {
        val destination = PlatformFile(to)
        destination.parent()?.createDirectories()
        PlatformFile(from) copyTo destination
    }

    override suspend fun entries(directory: String, recursive: Boolean): List<LocalFileEntry> {
        val root = PlatformFile(directory)
        if (!root.exists()) return emptyList()
        val entries = mutableListOf<LocalFileEntry>()
        val pending = ArrayDeque(listOf(root))
        while (pending.isNotEmpty()) {
            val folder = pending.removeFirst()
            for (child in runCatching { folder.list() }.getOrNull().orEmpty()) {
                if (child.isDirectory()) {
                    if (recursive) pending.addLast(child)
                } else {
                    // An entry can vanish between the listing and the read, and a file whose time cannot be read is not
                    // offered at all: what is offered may be deleted.
                    val entry = runCatching {
                        LocalFileEntry(child.path, child.lastModified().toEpochMilliseconds())
                    }.getOrNull() ?: continue
                    entries += entry
                }
            }
        }
        return entries
    }

    override suspend fun delete(path: String) {
        val file = PlatformFile(path)
        if (file.exists()) file.delete(mustExist = false, recursively = true)
    }

    override fun outboxDirectory(clientId: String): String = (PlatformFile(outboxRoot()) / clientId).path

    override fun outboxRoot(): String = (FileKit.filesDir / OUTBOX).path

    override fun downloadsDirectory(): String = (FileKit.cacheDir / DOWNLOADS).path

    override fun mediaDirectory(): String = (FileKit.filesDir / MEDIA).path

    override fun recordingsDirectory(): String = (FileKit.cacheDir / RECORDINGS).path

    override fun stickerLibraryDirectory(): String = (FileKit.filesDir / STICKER_LIBRARY).path

    override fun exportsDirectory(): String = (FileKit.cacheDir / EXPORTS).path

    private companion object {
        const val OUTBOX = "outbox"
        const val DOWNLOADS = "downloads"
        const val MEDIA = "media"
        const val RECORDINGS = "recordings"
        const val STICKER_LIBRARY = "sticker_library"
        const val EXPORTS = "exports"
    }
}
