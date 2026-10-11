package com.metoly.metochat.core.domain.media.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.media.AuthorizedUrl
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource

/**
 * Access to files stored for messages (private Storage bucket). Stored files never change, so
 * everything derived from a path may be cached for as long as the app likes.
 */
public interface MediaRepository {

    /**
     * Stable URL of the file at [path] plus the headers that authorize the request, for clients
     * that can send headers (the image loader). Built locally; never fails.
     */
    public fun authorizedUrl(path: String): AuthorizedUrl

    /**
     * A temporary URL that works without headers, for media players. Reused while it stays valid
     * for a while, so asking again is cheap.
     */
    public suspend fun playbackUrl(path: String): AppResult<String, MediaError>

    /** Reads a small image from the local device or the private message-media bucket. */
    public suspend fun loadImageBytes(source: MediaSource): AppResult<ByteArray, MediaError>

    /**
     * Downloads the file at [path] into the app's cache (once) so other apps can open it, and
     * returns the local path. [fileName] names the local copy, so the opening app shows it.
     */
    public suspend fun downloadToCache(path: String, fileName: String): AppResult<String, MediaError>
}
