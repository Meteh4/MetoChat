@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.StoredMediaFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The device's store of downloaded message files. A successful download is remembered in
 * [localCopies], so a second call for the same file plays it without downloading again, exactly
 * like the real store.
 */
class FakeMediaFileRepository : MediaFileRepository {
    var downloadResult: AppResult<String, MediaError> = AppResult.Success("/files/media/c_u_1_0.pdf/file.pdf")

    /** Legacy copies by path; MLS cache references must include their exact bound key/length. */
    val localCopies = mutableMapOf<String, String>()
    val cachedMls = mutableMapOf<MediaSource.Remote, String>()

    /**
     * What the storage list shows; a test pushes the records it wants to see. Deletions and a
     * gallery save keep it truthful, exactly as the store they stand for does.
     */
    val stored = MutableStateFlow<List<StoredMediaFile>>(emptyList())

    val downloads = mutableListOf<String>()
    val downloadNames = mutableListOf<String>()
    val downloadKinds = mutableListOf<MediaFileKind>()
    val deleted = mutableListOf<String>()
    val savedToDevice = mutableListOf<String>()
    var deleteAllCount = 0

    override suspend fun localFileFor(path: String): String? = localCopies[path]

    override suspend fun cachedMlsCopy(source: MediaSource.Remote): String? = cachedMls[source]

    override fun storedFiles(): Flow<List<StoredMediaFile>> = stored

    override suspend fun ensureDownloaded(
        path: String,
        fileName: String,
        kind: MediaFileKind,
        mimeType: String?,
        sizeBytes: Long?,
        key: FileKey?,
        onProgress: (Float?) -> Unit,
    ): AppResult<String, MediaError> {
        localCopies[path]?.let { return AppResult.Success(it) }
        downloads += path
        downloadNames += fileName
        downloadKinds += kind
        onProgress(if (sizeBytes == null || sizeBytes <= 0) null else 0f)
        val result = downloadResult
        if (result is AppResult.Success) {
            localCopies[path] = result.data
            // The real download also writes a database row; gallery saves update that same row.
            stored.value = listOf(
                StoredMediaFile(
                    path = path,
                    localPath = result.data,
                    fileName = fileName,
                    kind = kind,
                    mimeType = mimeType,
                    sizeBytes = sizeBytes ?: 0L,
                    downloadedAtMicros = 0L,
                    savedToDevice = false,
                ),
            ) + stored.value.filterNot { it.path == path }
            onProgress(1f)
        }
        return result
    }

    override suspend fun delete(path: String) {
        deleted += path
        localCopies -= path
        cachedMls.keys.removeAll { it.path == path }
        stored.value = stored.value.filterNot { it.path == path }
    }

    override suspend fun deleteAll() {
        deleteAllCount++
        localCopies.clear()
        cachedMls.clear()
        stored.value = emptyList()
    }

    override suspend fun markSavedToDevice(path: String) {
        savedToDevice += path
        stored.value = stored.value.map { if (it.path == path) it.copy(savedToDevice = true) else it }
    }
}
