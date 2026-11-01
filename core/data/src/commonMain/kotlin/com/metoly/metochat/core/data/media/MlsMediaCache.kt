@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MlsMediaPath

/**
 * Cache-only, per-key copies of MLS media. The original filename and MIME type stay in the native
 * MLS history; they are never added to Room's `media_files` table or an app backup. A cache hit
 * is tied to the exact key/nonce/declared length, so a different encrypted reference cannot
 * launder a previous copy into an otherwise invalid attachment.
 */
internal object MlsMediaCache {
    fun root(files: LocalFileStore): String = files.child(files.downloadsDirectory(), "mls-cache")

    fun directory(files: LocalFileStore, path: String): String =
        files.child(root(files), path.replace('/', '_'))

    fun target(
        files: LocalFileStore, crypto: CryptoPlatform, path: String, key: FileKey,
        size: Long, fileExtension: String,
    ): String {
        require(MlsMediaPath.objectNameOrNull(path) != null && size >= 0 &&
            fileExtension.matches(EXTENSION)) { "Invalid MLS media cache reference" }
        return files.child(
            files.child(directory(files, path), crypto.fileCacheTag(key, size)),
            // The local player needs an extension. It is from authenticated MLS content, not
            // Storage's always-opaque `.bin` path or a user-supplied original filename.
            path.substringAfterLast('/').substringBeforeLast('.') + ".$fileExtension",
        )
    }

    fun safeExtension(value: String?): Boolean = value != null && value.matches(EXTENSION)

    private val EXTENSION = Regex("[a-z0-9]{1,8}")
}
