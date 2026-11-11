@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource

/**
 * The file on this device that a player, a viewer or another app needs: the copy this device
 * already holds, or a download into the app's media directory when it holds none.
 *
 * Downloading before playing is what makes media survive a lost connection: a player pointed at a
 * streaming URL stops when the network does, a local copy always plays. [GetPlayableUrlUseCase]
 * prefers a copy that is already here, so anything that plays media plays offline once it was
 * downloaded.
 *
 * A file the user picked on this device ([MediaSource.Local]) is local already: it is returned as
 * it is and nothing is copied.
 */
public class DownloadMediaUseCase(private val mediaFiles: MediaFileRepository) {

    public suspend operator fun invoke(
        source: MediaSource,
        fileName: String,
        kind: MediaFileKind,
        mimeType: String? = null,
        sizeBytes: Long? = null,
        onProgress: (Float?) -> Unit = {},
    ): AppResult<String, MediaError> = when (source) {
        is MediaSource.Local -> AppResult.Success(source.uri)
        is MediaSource.Remote -> mediaFiles.ensureDownloaded(
            path = source.path,
            fileName = fileName,
            kind = kind,
            mimeType = mimeType,
            // A sealed object is larger than the file it holds: the size that counts is the one the
            // message declares, never the stored object's (ADR 0048 §2.6).
            sizeBytes = if (source.isSealed) source.sizeBytes else sizeBytes,
            key = source.key,
            // P06-012: what the sender committed to, verified by the store before it reads a byte.
            manifest = source.manifest,
            onProgress = onProgress,
        )
    }
}
