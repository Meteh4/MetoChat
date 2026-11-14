package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.crypto.CryptoPlatform
import kotlinx.io.Buffer
import kotlinx.io.buffered
import kotlinx.io.readByteArray

/** Read size for hashing a file: large enough not to matter, small enough to keep a 50 MiB file off the heap. */
internal const val CIPHERTEXT_DIGEST_BUFFER_BYTES: Long = 65_536L

/**
 * The SHA-256 of a file's bytes as stored, in lower-case hex.
 *
 * One implementation for both download paths, because the duplicated version of this loop had a defect that only appeared on a device:
 * the digest was closed in a `finally` block and `hex()` was called on the next line, so finalising hit "Already closed". The bug was in
 * the copy-paste, not in the idea — `hex()` finalises the hash, so it has to happen *inside* the block that closes the hasher.
 *
 * The digest covers the bytes **as stored**: the ciphertext, exactly what the upload sent and what `AttachmentManifest.cipherSha256`
 * commits to. It is computed in one streaming pass, so the file never has to fit in memory.
 */
internal fun ciphertextSha256(
    crypto: CryptoPlatform,
    files: LocalFileStore,
    path: String,
): String {
    val digest = crypto.newSha256Digest()
    return try {
        val buffer = Buffer()
        files.open(path).buffered().use { stream ->
            while (true) {
                val read = stream.readAtMostTo(buffer, CIPHERTEXT_DIGEST_BUFFER_BYTES)
                if (read <= 0L) break
                digest.update(buffer.readByteArray())
            }
        }
        digest.hex()
    } finally {
        digest.close()
    }
}
