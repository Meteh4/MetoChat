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
         * MLS-only: the generated local file's extension, encrypted with the attachment metadata.
         * The Storage object has only an opaque `.bin` name, so it does not disclose its type.
         * Legacy objects keep this `null` (their extension was already part of the object path).
         */
        val fileExtension: String? = null,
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
