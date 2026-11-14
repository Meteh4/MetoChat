package com.metoly.metochat.core.crypto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The streaming digest, and the ordering it must survive.
 *
 * Its first real use crashed on a device with `IllegalStateException: Already closed`: the caller finalised the digest on the line after
 * the block that closed it. The fix is in the caller *and* here — finalising means the work is done, so asking for the result before or
 * after `close()` must both work, while feeding bytes after the result has been taken must still be loud, because that one can silently
 * produce a digest of the wrong bytes.
 */
public class Sha256DigestTest {

    private val crypto = CryptoPlatform()

    /** SHA-256 of the ASCII bytes "abc", as every implementation agrees. */
    private val abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test
    public fun theHexIsTheDigestOfWhatWasFed() {
        val digest = crypto.newSha256Digest()
        try {
            digest.update("abc".encodeToByteArray())
            assertEquals(abc, digest.hex())
        } finally {
            digest.close()
        }
    }

    @Test
    public fun feedingInPiecesDescribesTheSameBytesAsFeedingThemAtOnce() {
        val whole = crypto.newSha256Digest()
        val pieces = crypto.newSha256Digest()
        try {
            whole.update("abc".encodeToByteArray())
            pieces.update(byteArrayOf('a'.code.toByte()))
            pieces.update(byteArrayOf('b'.code.toByte(), 'c'.code.toByte()))
            assertEquals(whole.hex(), pieces.hex())
        } finally {
            whole.close()
            pieces.close()
        }
    }

    @Test
    public fun askingTwiceGivesTheSameAnswer() {
        val digest = crypto.newSha256Digest()
        try {
            digest.update("abc".encodeToByteArray())
            assertEquals(abc, digest.hex())
            assertEquals(abc, digest.hex())
        } finally {
            digest.close()
        }
    }

    @Test
    public fun closingFirstAndAskingAfterwardsStillWorks() {
        // This is the shape that crashed: hex() after close(). It must not throw, and it must not be wrong.
        val digest = crypto.newSha256Digest()
        digest.update("abc".encodeToByteArray())
        digest.close()
        assertEquals(abc, digest.hex())
    }

    @Test
    public fun askingAfterCloseWithoutFeedingAnythingIsTheDigestOfNothing() {
        // The digest of the empty input, so a caller that closes on an early-return path gets a defined answer rather than a crash.
        val digest = crypto.newSha256Digest()
        digest.close()
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            digest.hex(),
        )
    }

    @Test
    public fun feedingBytesAfterTheResultIsTakenFails() {
        val digest = crypto.newSha256Digest()
        try {
            digest.update("abc".encodeToByteArray())
            digest.hex()
            assertFailsWith<IllegalStateException> { digest.update("more".encodeToByteArray()) }
        } finally {
            digest.close()
        }
    }

    @Test
    public fun feedingBytesAfterCloseFails() {
        val digest = crypto.newSha256Digest()
        digest.update("abc".encodeToByteArray())
        digest.close()
        assertFailsWith<IllegalStateException> { digest.update("more".encodeToByteArray()) }
    }

    @Test
    public fun closingTwiceIsHarmless() {
        val digest = crypto.newSha256Digest()
        digest.update("abc".encodeToByteArray())
        digest.close()
        digest.close()
        assertEquals(abc, digest.hex())
    }
}
