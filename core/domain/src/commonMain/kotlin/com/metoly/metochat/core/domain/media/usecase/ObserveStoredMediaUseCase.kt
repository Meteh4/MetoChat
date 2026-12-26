@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.model.media.StoredMediaFile
import kotlinx.coroutines.flow.Flow

/**
 * The files this device downloaded and kept, newest first — what the storage list shows, and what
 * tells a message bubble that its file is already here and plays offline.
 *
 * The list follows the disk: a file that is gone is not on it, and a download that finishes is.
 */
public class ObserveStoredMediaUseCase(private val mediaFiles: MediaFileRepository) {
    public operator fun invoke(): Flow<List<StoredMediaFile>> = mediaFiles.storedFiles()
}
