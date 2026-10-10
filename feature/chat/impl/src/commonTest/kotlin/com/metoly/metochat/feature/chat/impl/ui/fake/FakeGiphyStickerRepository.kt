package com.metoly.metochat.feature.chat.impl.ui.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.giphy.repository.GiphyStickerRepository
import com.metoly.metochat.core.model.giphy.GiphyError
import com.metoly.metochat.core.model.giphy.GiphySticker

internal class FakeGiphyStickerRepository : GiphyStickerRepository {

    val sticker = GiphySticker(
        id = "YsTs5ltWtEhnq",
        title = "hello sticker",
        previewUrl = "https://media.giphy.com/media/YsTs5ltWtEhnq/fixed_width.webp",
        previewFallbackUrl = "https://media.giphy.com/media/YsTs5ltWtEhnq/fixed_height.webp",
        mediaUrl = "https://media.giphy.com/media/YsTs5ltWtEhnq/giphy.webp",
        fallbackMediaUrls = listOf("https://media.giphy.com/media/YsTs5ltWtEhnq/fixed_width.webp"),
    )
    val searchRequests = mutableListOf<Pair<String, Int>>()
    val mediaRequests = mutableListOf<String>()
    val actionRequests = mutableListOf<String>()

    override suspend fun search(query: String, limit: Int): AppResult<List<GiphySticker>, GiphyError> {
        searchRequests += query to limit
        return AppResult.Success(listOf(sticker))
    }

    override suspend fun getById(id: String): AppResult<GiphySticker, GiphyError> = AppResult.Success(sticker.copy(id = id))

    override suspend fun loadMedia(url: String): AppResult<ByteArray, GiphyError> {
        mediaRequests += url
        return AppResult.Success(byteArrayOf(1, 2, 3))
    }

    override suspend fun registerAction(url: String): EmptyResult<GiphyError> {
        actionRequests += url
        return AppResult.Success(Unit)
    }
}
