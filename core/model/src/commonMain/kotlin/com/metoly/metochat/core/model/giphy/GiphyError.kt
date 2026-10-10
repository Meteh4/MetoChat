package com.metoly.metochat.core.model.giphy

import kotlinx.serialization.Serializable

/** Errors returned by the direct GIPHY client. */
@Serializable
public sealed interface GiphyError {

    /** This build has no platform-specific GIPHY API key configured. */
    @Serializable
    public data object NotConfigured : GiphyError

    /** A search phrase or provider id is outside the API's supported format. */
    @Serializable
    public data object InvalidInput : GiphyError

    /** The provider no longer has the requested sticker. */
    @Serializable
    public data object NotFound : GiphyError

    /** GIPHY rate-limited this client. */
    @Serializable
    public data object RateLimited : GiphyError

    /** The provider or the network could not complete the request. */
    @Serializable
    public data object Network : GiphyError

    /** The provider returned an unexpected response or an unsupported rendition. */
    @Serializable
    public data object Unavailable : GiphyError
}
