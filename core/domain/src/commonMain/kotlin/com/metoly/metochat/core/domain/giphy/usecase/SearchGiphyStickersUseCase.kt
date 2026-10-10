package com.metoly.metochat.core.domain.giphy.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.giphy.repository.GiphyStickerRepository
import com.metoly.metochat.core.model.giphy.GiphyError
import com.metoly.metochat.core.model.giphy.GiphySticker

/** Searches exact user-entered terms; an empty query loads GIPHY's trending stickers. */
public class SearchGiphyStickersUseCase(private val repository: GiphyStickerRepository) {

    public suspend operator fun invoke(query: String): AppResult<List<GiphySticker>, GiphyError> =
        if (query.length > MAX_QUERY_LENGTH) {
            AppResult.Failure(GiphyError.InvalidInput)
        } else {
            repository.search(query, limit = PAGE_SIZE)
        }

    public companion object {
        public const val MAX_QUERY_LENGTH: Int = 50
        public const val PAGE_SIZE: Int = 24
    }
}
