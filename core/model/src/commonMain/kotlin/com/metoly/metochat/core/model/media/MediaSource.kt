@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/** Where the bytes of a photo, video, voice message or document are. */
@Serializable
public sealed interface MediaSource {

    /**
     * A file in the app's Supabase Storage bucket, identified by its object path.
     *
     * [key] is set when the object is *sealed*: an encrypted conversation uploads ciphertext and
     * carries the file's key inside the encrypted message content (ADR 0048 §2.6). Storage cannot
     * read such an object, so reading it needs the key — and a message that has one never falls
     * back to the plain bytes.
     */
    @Serializable
    public data class Remote(
        val path: String,
        val key: FileKey? = null,
        /**
         * The file's **plaintext** size in bytes, as the message declares it, or `null` when the
         * message does not say.
         *
         * Not the size of the stored object: a sealed object is larger by one authentication tag
         * per chunk. It travels inside the sealed content, so only the two people in the
         * conversation ever see it — and it is the only thing that can tell a download which
         * stopped on a chunk boundary from a complete one (ADR 0048 §2.6).
         */
        val sizeBytes: Long? = null,
        /**
         * The sealed object's manifest (P06-012), or `null` for a message that predates it or an
         * object stored in the clear.
         *
         * It is what makes a *cut* file detectable rather than merely shorter: per-chunk tags
         * authenticate each chunk, and only an authenticated expected **chunk count** can tell the
         * downloader that four good chunks are not the file that was sent.
         */
        val manifest: AttachmentManifest? = null,
    ) : MediaSource {
        /** True when the stored object is ciphertext this app has to open before showing it. */
        public val isSealed: Boolean get() = key != null
    }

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
 * single fetch — an authorized Storage URL that carries a token, or a decrypted copy's temp path
 * (see `StoredMediaInterceptor` in `:shared`). Two equal [MediaSource] values always produce the
 * same key, so a UI can set it explicitly as a request's `memoryCacheKey` / `diskCacheKey` and
 * later ask the cache "do I already have this?" without running the interceptor's work first.
 */
public val MediaSource.stableCacheKey: String
    get() = when (this) {
        is MediaSource.Remote -> "remote:$path"
        is MediaSource.Local -> "local:$uri"
    }
