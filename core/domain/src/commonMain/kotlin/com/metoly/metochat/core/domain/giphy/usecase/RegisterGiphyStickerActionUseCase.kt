package com.metoly.metochat.core.domain.giphy.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.giphy.repository.GiphyStickerRepository
import com.metoly.metochat.core.model.giphy.GiphyError

/** Registers a view, click, or send using the exact analytics URL returned by GIPHY. */
public class RegisterGiphyStickerActionUseCase(private val repository: GiphyStickerRepository) {
    public suspend operator fun invoke(url: String): EmptyResult<GiphyError> = repository.registerAction(url)
}
