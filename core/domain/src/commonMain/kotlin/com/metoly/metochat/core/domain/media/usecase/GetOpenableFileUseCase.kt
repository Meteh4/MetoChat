package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource

/** A local file for a document, downloading it first when needed, so another app can open it. */
public class GetOpenableFileUseCase(private val repository: MediaRepository) {
    public suspend operator fun invoke(source: MediaSource, fileName: String): AppResult<String, MediaError> = when (source) {
        is MediaSource.Local -> AppResult.Success(source.uri)
        is MediaSource.Remote -> repository.downloadToCache(source.path, fileName)
    }
}
