@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource

/** Loads a small image for a feature that needs the original bytes (e.g. animated WebP stickers). */
public class LoadImageBytesUseCase(private val repository: MediaRepository) {
    public suspend operator fun invoke(source: MediaSource): AppResult<ByteArray, MediaError> =
        repository.loadImageBytes(source)
}
