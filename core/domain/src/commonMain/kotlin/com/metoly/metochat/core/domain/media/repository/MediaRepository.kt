@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.media.AuthorizedUrl
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource

/**
 * Access to files stored for messages (private Storage bucket). Stored files never change, so
 * everything derived from a path may be cached for as long as the app likes.
 *
 * Reading a file the user asked for — playing it, opening it, keeping it — goes through
 * [MediaFileRepository], which holds the copies this device downloaded.
 */
public interface MediaRepository {

    /**
     * Stable URL of the file at [path] plus the headers that authorize the request, for clients
     * that can send headers (the image loader). Built locally; never fails.
     */
    public fun authorizedUrl(path: String): AuthorizedUrl

    /**
     * A temporary URL that works without headers, for media players. Reused while it stays valid
     * for a while, so asking again is cheap. [forceRefresh] discards a cached URL rejected by a
     * player and requests a new one instead.
     */
    public suspend fun playbackUrl(path: String, forceRefresh: Boolean = false): AppResult<String, MediaError>

    /** Reads a small image from the local device or the private message-media bucket. */
    public suspend fun loadImageBytes(source: MediaSource): AppResult<ByteArray, MediaError>

    /**
     * A local, *decrypted* copy of a sealed object (ADR 0048 §2.6), for the image loader and
     * anything else that needs a file: a sealed object cannot be streamed, because the reader would
     * receive ciphertext.
     *
     * Returns `Success(null)` when [source] is not sealed, which is the caller's signal to keep
     * using [authorizedUrl] and the plain URL. A failure means the object could not be downloaded
     * or could not be opened — never a silent fall back to the plain bytes.
     */
    public suspend fun decryptedCopy(source: MediaSource.Remote): AppResult<String?, MediaError>
}
