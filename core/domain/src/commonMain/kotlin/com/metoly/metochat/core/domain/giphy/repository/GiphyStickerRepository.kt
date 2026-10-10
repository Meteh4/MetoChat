package com.metoly.metochat.core.domain.giphy.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.giphy.GiphyError
import com.metoly.metochat.core.model.giphy.GiphySticker

/**
 * Direct, uncached access to GIPHY. Implementations must not proxy requests or persist provider
 * URLs/media; callers hold results only for the active picker or visible message composition.
 */
public interface GiphyStickerRepository {

    /** Search stickers, or return trending stickers when [query] is empty. */
    public suspend fun search(query: String, limit: Int): AppResult<List<GiphySticker>, GiphyError>

    /** Resolve a persisted provider id to current rendition URLs and attribution. */
    public suspend fun getById(id: String): AppResult<GiphySticker, GiphyError>

    /** Fetch a GIPHY media URL directly into transient memory; never writes to disk or Supabase. */
    public suspend fun loadMedia(url: String): AppResult<ByteArray, GiphyError>

    /** Register an action URL returned by GIPHY (view, click, or send). */
    public suspend fun registerAction(url: String): EmptyResult<GiphyError>
}
