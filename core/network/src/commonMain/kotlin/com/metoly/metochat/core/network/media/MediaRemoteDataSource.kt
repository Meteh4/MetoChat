@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.media

import kotlin.time.Duration
import kotlinx.io.RawSink
import kotlinx.io.Source

/**
 * Private message files: historical reads/erasure from `chat-media`, and encrypted uploads and
 * reads from the separate `mls-media` bucket. First-release production transport refuses ALL
 * legacy uploads before reading their bytes; the backend also drops the raw upload policy.
 * Methods throw [StorageRejectedException] for rejections the app handles, otherwise Supabase/Ktor
 * exceptions; `core:data` maps them.
 */
public interface MediaRemoteDataSource {

    /** Stable URL of [path]; requests must carry [authorizationHeaders]. */
    public fun authenticatedUrl(path: String): String

    /** Headers that authorize a request for a file as the signed-in user. */
    public fun authorizationHeaders(): Map<String, String>

    /**
     * Uploads [size] bytes from [content] to [path] and reports the bytes sent so far. Objects are
     * immutable: if [path] already exists (an earlier attempt succeeded but its response was
     * lost), this returns normally without uploading again. The caller closes [content].
     *
     * @throws StorageRejectedException when the file is too large or of a type the bucket refuses.
     */
    public suspend fun upload(
        path: String,
        content: Source,
        size: Long,
        contentType: String,
        onProgress: (sentBytes: Long) -> Unit,
    )

    /**
     * A URL for [path] that works without headers for [expiresIn].
     *
     * @throws StorageRejectedException when there is no such file (or it may not be read).
     */
    public suspend fun signedUrl(path: String, expiresIn: Duration): String

    /**
     * Streams the file at [path] into [destination] and closes it.
     *
     * @throws StorageRejectedException when there is no such file (or it may not be read).
     */
    public suspend fun download(path: String, destination: RawSink)

    /** Deletes files that were uploaded for a message that is not going to be sent. */
    public suspend fun delete(paths: List<String>)
}
