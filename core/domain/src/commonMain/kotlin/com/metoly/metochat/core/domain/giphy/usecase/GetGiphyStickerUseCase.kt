package com.metoly.metochat.core.domain.giphy.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.giphy.repository.GiphyStickerRepository
import com.metoly.metochat.core.model.giphy.GiphyError
import com.metoly.metochat.core.model.giphy.GiphySticker

/** Resolves a message's provider id to current GIPHY media and attribution. */
public class GetGiphyStickerUseCase(private val repository: GiphyStickerRepository) {
    public suspend operator fun invoke(id: String): AppResult<GiphySticker, GiphyError> = repository.getById(id)
}
