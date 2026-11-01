@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MlsMediaPath
import kotlinx.coroutines.CancellationException
import kotlinx.io.RawSink

/**
 * Persistent MLS media is STILL ciphertext, not an opened file or a metadata-bearing filename.
 * Only an explicit download of a completed, native-authenticated attachment retains it. The
 * playable plaintext is restored to the OS-evictable cache under the exact key/nonce/length and
 * never saved in Room or in a backed-up app files directory.
 */
internal object MlsRetainedCiphertext {
    fun root(files: LocalFileStore): String = files.child(files.mediaDirectory(), "mls-sealed")

    fun directory(files: LocalFileStore, crypto: CryptoPlatform, ownerId: String, path: String): String {
        require(MlsMediaCache.safeOwnerId(ownerId) && MlsMediaPath.objectNameOrNull(path) != null)
        return files.child(files.child(root(files), crypto.mlsRetentionTag(ownerId)),
            crypto.mlsRetentionTag(path))
    }

    fun target(files: LocalFileStore, crypto: CryptoPlatform, ownerId: String, path: String,
               key: FileKey, size: Long): String {
        require(size > 0)
        return files.child(directory(files, crypto, ownerId, path), "${crypto.fileCacheTag(key, size)}.bin")
    }

    fun hasCompleteCopy(files: LocalFileStore, crypto: CryptoPlatform, sealed: String,
                        key: FileKey, size: Long): Boolean = runCatching {
        files.exists(sealed) && files.size(sealed) == crypto.sealedFileSize(size, key)
    }.getOrDefault(false)

    /** Re-open GCM and the declared tail length before publishing ANY plaintext cache path. */
    suspend fun restore(files: LocalFileStore, crypto: CryptoPlatform, sealed: String,
                        plain: String, key: FileKey, size: Long): Boolean {
        if (!hasCompleteCopy(files, crypto, sealed, key, size)) return false
        val partial = "$plain.part"
        try {
            files.open(sealed).use { source ->
                files.create(partial).use { sink: RawSink ->
                    EncryptedFiles.open(crypto, key, source, sink, expectedPlaintextBytes = size)
                }
            }
        } catch (cancelled: CancellationException) {
            files.delete(partial)
            throw cancelled
        } catch (_: Exception) {
            files.delete(partial)
            // A corrupt ciphertext is absent, not a cache hit. Only after the authenticated
            // opener fails is it safe to discard the retained copy and retry from Storage.
            files.delete(sealed)
            return false
        }
        try {
            if (files.exists(plain)) files.delete(plain) // never adopt a short older plaintext copy
            files.move(partial, plain)
            return true
        } finally {
            files.delete(partial) // an atomic move removed it; a failed move must not leave plaintext
        }
    }
}
