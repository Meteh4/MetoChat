package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource

/** A URL or local path a media player can open for a video or voice message. */
public class GetPlayableUrlUseCase(private val repository: MediaRepository) {
    public suspend operator fun invoke(source: MediaSource): AppResult<String, MediaError> = when (source) {
        is MediaSource.Local -> AppResult.Success(source.uri)
        is MediaSource.Remote -> repository.playbackUrl(source.path)
    }
}
