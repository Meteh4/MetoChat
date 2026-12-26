@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.domain.media.repository.MediaFileRepository

/**
 * Throws away every file this device downloaded, and forgets them all: what played offline needs a
 * connection again, and the storage list starts from nothing.
 *
 * Nothing is lost from the conversations — the files are still in Storage, and a bubble offers each
 * of them again. This is the "free the space" answer, not a deletion of messages.
 */
public class DeleteAllStoredMediaUseCase(private val mediaFiles: MediaFileRepository) {

    public suspend operator fun invoke(): Unit = mediaFiles.deleteAll()
}
