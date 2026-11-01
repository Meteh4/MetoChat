@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.crypto.CryptoError
import com.metoly.metochat.core.crypto.CryptoException
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.model.media.FileKey
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.readByteArray

/**
 * Sealing and opening the bytes of one media file (ADR 0048 §2.6), chunk by chunk, so a large video
 * never has to fit in memory.
 *
 * The chunk boundaries are the file's own format: a sealed file is a plain concatenation of
 * `AES-256-GCM(chunk)` blobs, each one `chunkSizeBytes + 16` bytes except the last. The receiver
 * therefore needs nothing but the key to walk them, and the last chunk is recognised by the stream
 * ending — which is also why an object with a truncated or reordered chunk cannot be opened as
 * something plausible.
 */
internal object EncryptedFiles {

    /** Bytes a sealed chunk adds to its plaintext: the GCM tag. */
    private const val TAG_SIZE = 16L

    /**
     * Seals [source] into [sink] under [key] and returns how many bytes were written (the size the
     * upload has to declare). An empty file still produces one chunk, so a sealed file is never
     * byte-identical to an empty one.
     */
    fun seal(crypto: CryptoPlatform, key: FileKey, source: RawSource, sink: RawSink): Long {
        val chunk = key.chunkSizeBytes.toLong()
        val pending = Buffer()
        var index = 0
        var written = 0L

        while (true) {
            if (pending.size >= chunk) {
                written += writeChunk(crypto, key, index, pending.readByteArray(chunk.toInt()), sink)
                index++
                continue
            }
            val read = source.readAtMostTo(pending, chunk - pending.size)
            if (read <= 0L) break
        }
        // The last (possibly empty) chunk: it is what tells the reader the file ended here.
        if (pending.size > 0 || index == 0) {
            written += writeChunk(crypto, key, index, pending.readByteArray(pending.size.toInt()), sink)
        }
        sink.flush()
        return written
    }

    /**
     * Opens [source] — the bytes of a sealed file — into [sink] and returns the plaintext size.
     *
     * Every chunk authenticates on its own, which is not enough to notice a file whose *tail* is
     * gone: a cut exactly on a chunk boundary leaves a shorter but perfectly valid stream. The
     * number of chunks is therefore checked against [expectedPlaintextBytes] — the size the sender
     * put inside the sealed message — and a file that opens to anything else is refused instead of
     * being kept shorter than it was sent. `null` skips the check where the size is unknown (an
     * image copied for display, a caller that predates the check).
     *
     * Throws [com.metoly.metochat.core.crypto.CryptoException] when a chunk does not authenticate
     * (a wrong key, a tampered byte, a reordered chunk) or when the opened size is not the
     * expected one.
     */
    fun open(
        crypto: CryptoPlatform,
        key: FileKey,
        source: RawSource,
        sink: RawSink,
        expectedPlaintextBytes: Long? = null,
    ): Long {
        val sealedChunk = key.chunkSizeBytes.toLong() + TAG_SIZE
        val pending = Buffer()
        var index = 0
        var written = 0L

        while (true) {
            if (pending.size >= sealedChunk) {
                written += writePlain(crypto, key, index, pending.readByteArray(sealedChunk.toInt()), sink)
                index++
                continue
            }
            val read = source.readAtMostTo(pending, sealedChunk - pending.size)
            if (read <= 0L) break
        }
        // Even an empty plaintext file has a 16-byte authenticated final chunk. Zero bytes of
        // ciphertext can never be a valid file, including when a caller expected zero plaintext.
        if (index == 0 && pending.size == 0L) throw CryptoException(CryptoError.DecryptionFailed)
        // Whatever is left is the last chunk: a full-size buffer would have been taken above.
        if (pending.size > 0) {
            written += writePlain(crypto, key, index, pending.readByteArray(pending.size.toInt()), sink)
        }
        sink.flush()
        if (expectedPlaintextBytes != null && (expectedPlaintextBytes < 0 || written != expectedPlaintextBytes)) {
            throw CryptoException(CryptoError.DecryptionFailed)
        }
        return written
    }

    /**
     * Writes [bytes] to [sink]. A [RawSink] takes a [Buffer] **and** the number of bytes to move out
     * of it (`write(source, byteCount)`), so the count is the size of what was just put in.
     */
    private fun RawSink.writeBytes(bytes: ByteArray) {
        write(Buffer().apply { write(bytes) }, bytes.size.toLong())
    }

    private fun writeChunk(
        crypto: CryptoPlatform,
        key: FileKey,
        index: Int,
        plaintext: ByteArray,
        sink: RawSink,
    ): Long {
        val sealed = crypto.sealFileChunk(key, index, plaintext)
        sink.writeBytes(sealed)
        return sealed.size.toLong()
    }

    private fun writePlain(
        crypto: CryptoPlatform,
        key: FileKey,
        index: Int,
        ciphertext: ByteArray,
        sink: RawSink,
    ): Long {
        val plaintext = crypto.openFileChunk(key, index, ciphertext)
        sink.writeBytes(plaintext)
        return plaintext.size.toLong()
    }
}
