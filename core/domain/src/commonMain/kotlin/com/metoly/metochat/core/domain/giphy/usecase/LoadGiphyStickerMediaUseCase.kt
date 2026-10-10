package com.metoly.metochat.core.domain.giphy.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.giphy.repository.GiphyStickerRepository
import com.metoly.metochat.core.model.giphy.GiphyError

/** Downloads one provider rendition directly into transient memory; never stages it as an attachment. */
public class LoadGiphyStickerMediaUseCase(private val repository: GiphyStickerRepository) {
    public suspend operator fun invoke(url: String): AppResult<ByteArray, GiphyError> = repository.loadMedia(url)
}
