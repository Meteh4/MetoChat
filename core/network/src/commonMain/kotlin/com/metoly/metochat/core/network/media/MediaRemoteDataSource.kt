package com.metoly.metochat.core.network.media

import kotlin.time.Duration
import kotlinx.io.RawSink
import kotlinx.io.Source

/**
 * Files of messages in the private `chat-media` Storage bucket. Methods throw Supabase/Ktor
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
     */
    public suspend fun upload(
        path: String,
        content: Source,
        size: Long,
        contentType: String,
        onProgress: (sentBytes: Long) -> Unit,
    )

    /** A URL for [path] that works without headers for [expiresIn]. */
    public suspend fun signedUrl(path: String, expiresIn: Duration): String

    /**
     * Streams the file at [path] into [destination] and closes it.
     *
     * @throws StoredFileNotFoundException when there is no such file (or it may not be read).
     */
    public suspend fun download(path: String, destination: RawSink)

    /** Deletes files that were uploaded for a message that is not going to be sent. */
    public suspend fun delete(paths: List<String>)
}

/** The requested file does not exist in Storage, or the user may not read it. */
public class StoredFileNotFoundException(path: String) : Exception("No stored file at $path")
