@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.domain.media.repository.MediaFileRepository

/**
 * Throws away this device's copy of one message file, and forgets it: the space is the user's again
 * and the message's bubble offers the download once more.
 *
 * The message itself is untouched — this deletes what was downloaded, never what was sent, and the
 * file is still in the conversation for anyone with a connection.
 */
public class DeleteStoredMediaUseCase(private val mediaFiles: MediaFileRepository) {

    /** @param path the file's object path, which identifies it across messages. */
    public suspend operator fun invoke(path: String): Unit = mediaFiles.delete(path)
}
