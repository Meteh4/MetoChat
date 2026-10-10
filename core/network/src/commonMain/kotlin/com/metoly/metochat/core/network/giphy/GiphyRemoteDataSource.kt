package com.metoly.metochat.core.network.giphy

import com.metoly.metochat.core.network.giphy.dto.GiphyStickerDto

/** Direct client-side requests to the GIPHY API and media CDN. */
public interface GiphyRemoteDataSource {

    /** An empty [query] requests sticker trends; otherwise searches the exact phrase as entered. */
    public suspend fun search(query: String, limit: Int): List<GiphyStickerDto>

    /** Resolves a GIPHY sticker id without retaining its rendition URLs. */
    public suspend fun getById(id: String): GiphyStickerDto?

    /** Downloads provider media bytes directly to memory; implementations must not cache them. */
    public suspend fun loadMedia(url: String): ByteArray

    /** Calls the analytics URL supplied by GIPHY without rewriting it. */
    public suspend fun registerAction(url: String)
}

/** The build has no GIPHY key for the current target. */
public class GiphyApiKeyMissingException : Exception("GIPHY API key is not configured")

/** GIPHY or its media CDN returned a non-success HTTP status. */
public class GiphyServiceException(public val statusCode: Int) : Exception("GIPHY returned HTTP $statusCode")

/** A URL was not an HTTPS URL on a GIPHY-owned host. */
public class GiphyInvalidProviderUrlException : Exception("The URL is not a valid GIPHY URL")

/** A rendition exceeded the in-memory download limit. */
public class GiphyMediaTooLargeException : Exception("The GIPHY rendition exceeded the size limit")

/** This process has reached its conservative allowance for a beta GIPHY API key. */
public class GiphyBetaBudgetExceededException : Exception("The local GIPHY beta request budget is exhausted")
