@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource

/**
 * A file a media player can open for a video, a voice message or an audio file: the copy this
 * device already holds, or a streaming URL of the stored file when it holds none.
 *
 * Preferring the copy is what makes playback work offline and stops a replay from costing data and
 * a signed URL every time; the URL is the fallback that keeps media playing when the user never
 * downloaded it.
 */
public class GetPlayableUrlUseCase(
    private val repository: MediaRepository,
    private val mediaFiles: MediaFileRepository,
) {
    public suspend operator fun invoke(source: MediaSource, forceRefresh: Boolean = false): AppResult<String, MediaError> = when (source) {
        is MediaSource.Local -> AppResult.Success(source.uri)
        is MediaSource.Remote -> {
            val localCopy = mediaFiles.localFileFor(source.path)
            when {
                localCopy != null -> AppResult.Success(localCopy)
                else -> repository.playbackUrl(source.path, forceRefresh = forceRefresh)
            }
        }
    }
}
