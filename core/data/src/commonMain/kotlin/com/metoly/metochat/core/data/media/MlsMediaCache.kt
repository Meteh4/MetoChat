@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MlsMediaPath

/**
 * Cache-only, per-key PLAINTEXT copies of MLS media. Explicitly retained files are ciphertext in
 * the persistent media directory. The original filename and MIME type stay in native MLS history;
 * they are never added to Room's `media_files` table or a plaintext app backup. A cache hit
 * is tied to the exact key/nonce/declared length, so a different encrypted reference cannot
 * launder a previous copy into an otherwise invalid attachment.
 */
internal object MlsMediaCache {
    fun root(files: LocalFileStore): String = files.child(files.downloadsDirectory(), "mls-cache")

    fun directory(files: LocalFileStore, ownerId: String, path: String): String {
        require(safeOwnerId(ownerId) && MlsMediaPath.objectNameOrNull(path) != null) {
            "Invalid MLS media cache owner/reference"
        }
        return files.child(files.child(root(files), ownerId), path.replace('/', '_'))
    }

    fun target(
        files: LocalFileStore, crypto: CryptoPlatform, ownerId: String, path: String,
        key: FileKey, size: Long, fileExtension: String,
    ): String {
        require(size >= 0 && fileExtension.matches(EXTENSION)) { "Invalid MLS media cache reference" }
        return files.child(
            files.child(directory(files, ownerId, path), crypto.fileCacheTag(key, size)),
            // The local player needs an extension. It is from authenticated MLS content, not
            // Storage's always-opaque `.bin` path or a user-supplied original filename.
            path.substringAfterLast('/').substringBeforeLast('.') + ".$fileExtension",
        )
    }

    fun safeExtension(value: String?): Boolean = value != null && value.matches(EXTENSION)
    fun safeOwnerId(value: String): Boolean = value.matches(OWNER_ID)

    private val EXTENSION = Regex("[a-z0-9]{1,8}")
    private val OWNER_ID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
}
