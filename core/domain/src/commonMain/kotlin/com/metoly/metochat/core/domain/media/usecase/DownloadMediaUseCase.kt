@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.MlsMediaPath

/**
 * The file on this device that a player, a viewer or another app needs: the copy this device
 * already holds, or a download into the app's private file space when it holds none. MLS copies
 * are opened only in OS-evictable cache; confirmed downloads retain the sealed Storage bytes in
 * persistent media storage, while legacy manual downloads remain persistent plaintext copies.
 *
 * Downloading before playing avoids a streaming URL that stops when the network does.
 * [GetPlayableUrlUseCase] prefers a copy that is already here when it is safely bound to its key.
 *
 * A file the user picked on this device ([MediaSource.Local]) is local already: it is returned as
 * it is and nothing is copied.
 */
public class DownloadMediaUseCase(private val mediaFiles: MediaFileRepository) {

    /** Rehydrate an MLS bubble after reopening a chat without fetching media or trusting a path-only Room row. */
    public suspend fun cachedMlsCopy(source: MediaSource.Remote): String? = mediaFiles.cachedMlsCopy(source)

    public suspend operator fun invoke(
        source: MediaSource,
        fileName: String,
        kind: MediaFileKind,
        mimeType: String? = null,
        sizeBytes: Long? = null,
        onProgress: (Float?) -> Unit = {},
    ): AppResult<String, MediaError> = when (source) {
        is MediaSource.Local -> AppResult.Success(source.uri)
        is MediaSource.Remote -> {
            val localName = if (source.path.startsWith(MlsMediaPath.PREFIX)) {
                source.fileExtension?.let { "0.$it" } // No original filename in the MLS cache.
            } else fileName
            if (localName == null) AppResult.Failure(MediaError.Unknown) else mediaFiles.ensureDownloaded(
                path = source.path,
                fileName = localName,
                kind = kind,
                mimeType = mimeType,
                // A sealed object is larger than the file it holds: the size that counts is the one
                // the message declares, never the stored object's (ADR 0048 §2.6).
                sizeBytes = if (source.isSealed) source.sizeBytes else sizeBytes,
                key = source.key,
                onProgress = onProgress,
            )
        }
    }
}
