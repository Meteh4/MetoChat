@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.feature.chat.impl.platform.pickedDocumentsNeedCopy
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.cacheDir
import io.github.vinceglb.filekit.createDirectories
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.mimeType
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.path
import io.github.vinceglb.filekit.size
import io.github.vinceglb.filekit.write
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** Files the user picked, ready for the composer. */
internal class PickedFiles(val files: List<LocalFile>, val unreadableCount: Int)

/**
 * Turns picker results into [LocalFile]s off the main thread. Files whose size the platform
 * cannot tell, and files of the file pickers (documents, audio) on platforms that grant access
 * only temporarily, are copied into the app's cache first, so they stay readable until they are
 * uploaded.
 */
internal suspend fun readPickedFiles(files: List<PlatformFile>, fromFilePicker: Boolean): PickedFiles =
    withContext(Dispatchers.IO) {
        var unreadable = 0
        val read = files.mapNotNull { file ->
            val local = try {
                file.toLocalFile(copy = fromFilePicker && pickedDocumentsNeedCopy)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.withTag(TAG).w(e) { "A picked file could not be read" }
                null
            }
            if (local == null) unreadable++
            local
        }
        PickedFiles(files = read, unreadableCount = unreadable)
    }

private suspend fun PlatformFile.toLocalFile(copy: Boolean): LocalFile? {
    val displayName = name
    val source = if (copy || size() < 0) copyIntoCache(displayName) else this
    val sizeBytes = source.size()
    if (sizeBytes <= 0) return null
    return LocalFile(
        uri = source.path,
        name = displayName,
        sizeBytes = sizeBytes,
        mimeType = mimeType()?.toString(),
    )
}

@OptIn(ExperimentalUuidApi::class)
private suspend fun PlatformFile.copyIntoCache(displayName: String): PlatformFile {
    // A folder per file keeps the original name (the receiver sees it) without collisions.
    val folder = FileKit.cacheDir / PICKED_FOLDER / Uuid.random().toString()
    folder.createDirectories()
    val copy = folder / displayName.replace('/', '_').ifBlank { FALLBACK_NAME }
    copy.write(this)
    return copy
}

private const val TAG = "PickedFiles"
private const val PICKED_FOLDER = "picked"
private const val FALLBACK_NAME = "file"
