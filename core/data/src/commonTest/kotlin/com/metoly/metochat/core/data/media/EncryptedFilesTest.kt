@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.crypto.CryptoException
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.model.media.FileKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/**
 * The chunked sealing of a media file (ADR 0048 §2.6), without a filesystem: a [Buffer] is both the
 * source and the sink, so the test covers the format itself — the chunk walk, the last chunk, and
 * what a damaged object does.
 */
class EncryptedFilesTest {

    /** The smallest chunk the format allows, so a small payload already spans several chunks. */
    private val chunkSize = 64 * 1024

    private val crypto = CryptoPlatform()

    private fun bytes(size: Int): ByteArray = ByteArray(size) { index -> (index * 31 % 251).toByte() }

    private fun seal(key: FileKey, plaintext: ByteArray): Buffer {
        val sink = Buffer()
        EncryptedFiles.seal(crypto, key, Buffer().apply { write(plaintext) }, sink)
        return sink
    }

    @Test
    fun theSealResultDigestIsTheDigestOfTheCiphertextItWrote() {
        // P06-012's whole chain rests on this one equality: the sender's `cipher_sha256` is taken while sealing, and the receiver
        // compares it against a digest of the bytes it downloaded. If these two ever disagree, every manifest fails verification for
        // a reason nobody would guess — so the equality is asserted rather than assumed.
        val key = crypto.newFileKey(chunkSizeBytes = chunkSize)
        val plaintext = bytes(chunkSize * 2 + 1234)
        val sink = Buffer()
        val result = EncryptedFiles.seal(crypto, key, Buffer().apply { write(plaintext) }, sink)
        val ciphertext = sink.readByteArray()

        assertEquals(ciphertext.size.toLong(), result.writtenBytes)
        assertEquals(crypto.sha256Hex(ciphertext), result.cipherSha256)
        assertEquals(64, result.cipherSha256.length)
    }

    @Test
    fun roundTripsAPayloadAcrossSeveralChunks() {
        val key = crypto.newFileKey(chunkSizeBytes = chunkSize)
        // Two full chunks and a short third one: the boundary cases of the walk.
        val plaintext = bytes(chunkSize * 2 + 1234)
        val sealed = seal(key, plaintext)

        // One 16-byte tag per chunk, and the size the upload has to declare.
        assertEquals(crypto.sealedFileSize(plaintext.size.toLong(), key), sealed.size.toLong())

        val opened = Buffer()
        val written = EncryptedFiles.open(crypto, key, sealed, opened)
        assertEquals(plaintext.size.toLong(), written)
        assertTrue(plaintext.contentEquals(opened.readByteArray()))
    }

    @Test
    fun anEmptyFileStillHasOneChunk() {
        val key = crypto.newFileKey(chunkSizeBytes = chunkSize)
        val sealed = seal(key, ByteArray(0))
        // Empty plaintext, one chunk: its tag alone. Were the sealed file empty too, an upload of
        // nothing and an upload of an empty message would be indistinguishable.
        assertEquals(16L, sealed.size.toLong())

        val opened = Buffer()
        assertEquals(0L, EncryptedFiles.open(crypto, key, sealed, opened))
        assertEquals(0, opened.size.toLong())
    }

    @Test
    fun aTruncatedObjectDoesNotOpen() {
        val key = crypto.newFileKey(chunkSizeBytes = chunkSize)
        val sealedBytes = seal(key, bytes(chunkSize + 10)).readByteArray()
        // Cut inside the second chunk: the last chunk then fails its tag instead of opening short.
        val truncated = Buffer().apply { write(sealedBytes.copyOfRange(0, chunkSize + 5)) }
        assertFailsWith<CryptoException> {
            EncryptedFiles.open(crypto, key, truncated, Buffer())
        }
    }

    @Test
    fun reorderedChunksDoNotOpen() {
        // P06-015: the chunk index is bound **both** in the nonce and in the associated data, so a chunk that is a perfectly valid
        // ciphertext in the wrong place fails its tag instead of decrypting into the wrong position of the file.
        val key = crypto.newFileKey(chunkSizeBytes = chunkSize)
        val sealedBytes = seal(key, bytes(chunkSize * 2)).readByteArray()
        val sealedChunk = chunkSize + 16
        assertEquals(2 * sealedChunk, sealedBytes.size)

        val swapped = Buffer().apply {
            write(sealedBytes.copyOfRange(sealedChunk, sealedBytes.size))
            write(sealedBytes.copyOfRange(0, sealedChunk))
        }
        assertFailsWith<CryptoException> {
            EncryptedFiles.open(crypto, key, swapped, Buffer())
        }
    }

    @Test
    fun aDuplicatedChunkDoesNotOpen() {
        // P06-015: the same chunk twice keeps the object's length right, which is exactly why length alone cannot be the check.
        val key = crypto.newFileKey(chunkSizeBytes = chunkSize)
        val sealedBytes = seal(key, bytes(chunkSize * 2)).readByteArray()
        val sealedChunk = chunkSize + 16

        val duplicated = Buffer().apply {
            write(sealedBytes.copyOfRange(0, sealedChunk))
            write(sealedBytes.copyOfRange(0, sealedChunk))
        }
        assertFailsWith<CryptoException> {
            EncryptedFiles.open(crypto, key, duplicated, Buffer())
        }
    }

    @Test
    fun anotherKeyDoesNotOpenTheObject() {
        val key = crypto.newFileKey(chunkSizeBytes = chunkSize)
        val sealedBytes = seal(key, bytes(1000)).readByteArray()
        assertFailsWith<CryptoException> {
            EncryptedFiles.open(crypto, crypto.newFileKey(chunkSizeBytes = chunkSize), Buffer().apply { write(sealedBytes) }, Buffer())
        }
    }
}
