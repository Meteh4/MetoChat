@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/** Where the bytes of a photo, video, voice message or document are. */
@Serializable
public sealed interface MediaSource {

    /**
     * A file in the app's Supabase Storage bucket, identified by its object path.
     *
     * @property sizeBytes the file size in bytes as the message declares it, or `null` when the
     *   message does not say.
     */
    @Serializable
    public data class Remote(
        val path: String,
        val sizeBytes: Long? = null,
    ) : MediaSource

    /**
     * A file on this device: an absolute path or a platform URI (`content://` on Android). Used
     * for messages that are still being sent, so they show at once without a download.
     */
    @Serializable
    public data class Local(val uri: String) : MediaSource
}

/**
 * A cache key that identifies this source's bytes, stable across repeated loads of the same photo,
 * video or sticker and independent of anything an image loader's interceptor derives from it for a
 * single fetch — an authorized Storage URL that carries a token, or a temporary copy's path
 * (see `StoredMediaInterceptor` in `:shared`). Two equal [MediaSource] values always produce the
 * same key, so a UI can set it explicitly as a request's `memoryCacheKey` / `diskCacheKey` and
 * later ask the cache "do I already have this?" without running the interceptor's work first.
 */
public val MediaSource.stableCacheKey: String
    get() = when (this) {
        is MediaSource.Remote -> "remote:$path"
        is MediaSource.Local -> "local:$uri"
    }
