package com.metoly.metochat.core.crypto

import com.metoly.metochat.core.model.media.AttachmentManifest
import com.metoly.metochat.core.model.media.AttachmentManifestException
import com.metoly.metochat.core.model.media.AttachmentManifestLimits
import com.metoly.metochat.core.model.media.AttachmentManifestProblem
import com.metoly.metochat.core.model.media.FileKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * P06-012 / P06-021: the manifest makes truncation, reordering and a missing tail **detectable**, and makes an absurd manifest
 * refusable before any work.
 *
 * What is asserted here is the property, not the encoding: a manifest built by the sender verifies on the receiver, an edited one
 * does not, a manifest lifted to another object does not, a lower chunk count is caught by the keyed tag rather than believed, and an
 * absurd count is refused by pure arithmetic with no key involved at all.
 */
public class AttachmentManifestTest {

    private val crypto = CryptoPlatform()
    private val path = "conv-1/user-1/0fbd7e75/photo.jpg"
    private val plain = 9L * 1024 * 1024 + 123

    private fun manifestFor(
        key: FileKey = crypto.newFileKey(),
        objectPath: String = path,
        plainSizeBytes: Long = plain,
        cipherSha256: String = "ab".repeat(32),
    ): AttachmentManifest = crypto.buildAttachmentManifest(key, objectPath, plainSizeBytes, cipherSha256)

    @Test
    public fun aManifestVerifiesUnderItsOwnKeyAndObject() {
        val key = crypto.newFileKey()
        val manifest = manifestFor(key)
        assertEquals(manifest, crypto.verifyAttachmentManifest(key, manifest, path))
    }

    @Test
    public fun theFinalTagMatchesAnIndependentlyComputedVector() {
        // A conformance vector, computed outside Kotlin (Python's hmac over the canonical encoding described in the spec) and pinned
        // here. Two things it would have caught, and one of them it did: a field added to or dropped from the canonical encoding, and a
        // tag decoded with the wrong alphabet. The first real download failed with BadFinalTag because the hex tag was being decoded as
        // Base64url — 64 hex characters are *also* valid Base64url, so nothing complained until the tag did not match.
        val fileKey = FileKey(
            key = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8",
            noncePrefix = "AAECAwQFBgc",
            chunkSizeBytes = 65_536,
        )
        val manifest = crypto.buildAttachmentManifest(
            fileKey = fileKey,
            objectPath = "/a/b.png",
            plainSizeBytes = 70_000,
            cipherSha256 = "ab".repeat(32),
        )

        assertEquals(2, manifest.chunkCount)
        assertEquals(70_032, manifest.cipherSizeBytes)
        assertEquals(
            "d1fdabcd815a1f38906f73766b18b1c3f8e6abe49f39365629ca37b871eb3f7d",
            manifest.finalTag,
        )
        // And the same manifest verifies, which is the property the vector exists to protect.
        assertEquals(manifest, crypto.verifyAttachmentManifest(fileKey, manifest, "/a/b.png"))
    }

    @Test
    public fun theConversationIsInsideTheAuthenticatedBytes() {
        // P06-014. Independent vector again, computed in Python over the v2 canonical encoding (the v1 fields followed by the
        // length-prefixed conversation), so a change to the shape fails here rather than in somebody's message.
        val fileKey = FileKey(
            key = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8",
            noncePrefix = "AAECAwQFBgc",
            chunkSizeBytes = 65_536,
        )
        val manifest = crypto.buildAttachmentManifest(
            fileKey = fileKey,
            objectPath = "/a/b.png",
            plainSizeBytes = 70_000,
            cipherSha256 = "ab".repeat(32),
            context = "conv-1",
        )

        assertEquals(2, manifest.version)
        assertEquals("06b6657b627582b223525776f048a0f8563b5a93fb3828b9f5fa41c31e28fced", manifest.finalTag)
        assertEquals(manifest, crypto.verifyAttachmentManifest(fileKey, manifest, "/a/b.png", expectedContext = "conv-1"))
    }

    @Test
    public fun theSameObjectOfferedToAnotherConversationIsRefused() {
        // The acceptance of P06-014: authentic bytes, right object path, and still not this conversation's.
        val key = crypto.newFileKey()
        val manifest = crypto.buildAttachmentManifest(key, path, plain, "ab".repeat(32), context = "conv-1")

        val failure = assertFailsWith<AttachmentManifestException> {
            crypto.verifyAttachmentManifest(key, manifest, path, expectedContext = "conv-2")
        }
        assertEquals(AttachmentManifestProblem.ContextMismatch, failure.problem)
    }

    @Test
    public fun aVersionOneManifestKeepsVerifyingWhereAContextIsKnown() {
        // v1 manifests were sealed before the binding existed and are in flight and in archives. They are read, and a reader that knows
        // its conversation does not refuse them — it simply has nothing to compare. Refusing here would have broken old media.
        val key = crypto.newFileKey()
        val v1 = crypto.buildAttachmentManifest(key, path, plain, "ab".repeat(32))

        assertEquals(1, v1.version)
        assertEquals(null, v1.context)
        assertEquals(v1, crypto.verifyAttachmentManifest(key, v1, path, expectedContext = "conv-anything"))
    }

    @Test
    public fun theVersionAndTheContextCannotDisagree() {
        val key = crypto.newFileKey()
        val v1 = crypto.buildAttachmentManifest(key, path, plain, "ab".repeat(32))
        val v2 = crypto.buildAttachmentManifest(key, path, plain, "ab".repeat(32), context = "conv-1")

        // A version 1 manifest carrying a context would claim a binding its tag does not authenticate.
        assertEquals(
            AttachmentManifestProblem.MalformedField,
            AttachmentManifestLimits.problem(v1.copy(context = "conv-1")),
        )
        // And a version 2 manifest without one would claim nothing while looking bound.
        assertEquals(
            AttachmentManifestProblem.MalformedField,
            AttachmentManifestLimits.problem(v2.copy(context = null)),
        )
        assertEquals(
            AttachmentManifestProblem.MalformedField,
            AttachmentManifestLimits.problem(v2.copy(context = "  ")),
        )
    }

    @Test
    public fun aTagFromTheWrongAlphabetIsRefusedAsMalformed() {
        // Base64url of the correct 32-byte tag: 43 characters, and the manifest's contract says 64 hex. Refusing it at the shape check
        // keeps a decoding mistake from being reported as a verification failure.
        val key = crypto.newFileKey()
        val manifest = manifestFor(key)
        val spaced = manifest.copy(finalTag = "0f2rzYFaHziQb3N2axixw_jmq-SfOTZWKco3uHHrP30")
        assertEquals(
            AttachmentManifestProblem.MalformedField,
            AttachmentManifestLimits.problem(spaced),
        )
    }

    @Test
    public fun theShapeFollowsFromTheSizeAndChunkSize() {
        val manifest = manifestFor()
        assertEquals(
            AttachmentManifestLimits.chunkCountFor(plain, AttachmentManifestLimits.CHUNK_SIZE_MIN),
            AttachmentManifestLimits.chunkCountFor(plain, AttachmentManifestLimits.CHUNK_SIZE_MIN),
        )
        assertEquals(3, manifest.chunkCount, "9 MiB + 123 bytes at 4 MiB chunks is 3 chunks")
        assertEquals(plain + 3L * AttachmentManifestLimits.TAG_SIZE, manifest.cipherSizeBytes)
    }

    @Test
    public fun anEditedChunkCountIsRefusedRatherThanBelieved() {
        // This is the truncation gap: a server that drops the tail and lowers chunk_count must not turn a cut file into a valid one.
        val key = crypto.newFileKey()
        val manifest = manifestFor(key)
        // Two full chunks instead of three: internally consistent arithmetic, so only the key can refuse it.
        val twoChunksPlain = 2L * manifest.chunkSizeBytes
        val lowered = manifest.copy(
            plainSizeBytes = twoChunksPlain,
            chunkCount = 2,
            cipherSizeBytes = AttachmentManifestLimits.cipherSizeFor(twoChunksPlain, manifest.chunkSizeBytes),
        )
        val problem = assertFailsWith<AttachmentManifestException> {
            crypto.verifyAttachmentManifest(key, lowered, path)
        }
        // The tag is the reason: the arithmetic of the edited manifest is internally consistent, and only the key can tell.
        assertEquals(AttachmentManifestProblem.BadFinalTag, problem.problem)
    }

    @Test
    public fun aManifestLiftedToAnotherObjectIsRefused() {
        val key = crypto.newFileKey()
        val manifest = manifestFor(key)
        val problem = assertFailsWith<AttachmentManifestException> {
            crypto.verifyAttachmentManifest(key, manifest, "conv-1/user-1/other.jpg")
        }
        assertEquals(AttachmentManifestProblem.ObjectMismatch, problem.problem)

        // Even without the expected path, the tag binds the object: the manifest was sealed for the other name.
        val retagged = manifest.copy(objectPath = "conv-1/user-1/other.jpg")
        assertEquals(
            AttachmentManifestProblem.BadFinalTag,
            assertFailsWith<AttachmentManifestException> { crypto.verifyAttachmentManifest(key, retagged) }.problem,
        )
    }

    @Test
    public fun anotherFileKeyCannotVerifyTheTag() {
        val other = crypto.newFileKey()
        val problem = assertFailsWith<AttachmentManifestException> {
            crypto.verifyAttachmentManifest(other, manifestFor(crypto.newFileKey()))
        }
        assertEquals(AttachmentManifestProblem.BadFinalTag, problem.problem)
    }

    @Test
    public fun anAbsurdChunkCountIsRefusedWithoutAKey() {
        // P06-021: refusal happens on numbers alone, before a single byte is fetched or decrypted.
        val absurd = AttachmentManifest(
            version = 1,
            objectPath = path,
            plainSizeBytes = plain,
            chunkSizeBytes = AttachmentManifestLimits.CHUNK_SIZE_MIN,
            chunkCount = 1_000_000_000,
            cipherSizeBytes = plain,
            cipherSha256 = "ab".repeat(32),
            finalTag = "cd".repeat(32),
        )
        assertEquals(AttachmentManifestProblem.ChunkCountOutOfRange, AttachmentManifestLimits.problem(absurd))

        val nope = AttachmentManifestLimits.MAX_CHUNK_COUNT + 1
        val justOver = absurd.copy(chunkCount = nope)
        assertEquals(AttachmentManifestProblem.ChunkCountOutOfRange, AttachmentManifestLimits.problem(justOver))
        // The bound itself is admissible arithmetic: 800 chunks at the smallest chunk size is exactly the plaintext ceiling.
        assertEquals(800, AttachmentManifestLimits.MAX_CHUNK_COUNT)
        assertEquals(
            AttachmentManifestLimits.MAX_PLAIN_BYTES,
            AttachmentManifestLimits.chunkCountFor(AttachmentManifestLimits.MAX_PLAIN_BYTES, AttachmentManifestLimits.CHUNK_SIZE_MIN)
                .toLong() * AttachmentManifestLimits.CHUNK_SIZE_MIN,
        )
    }

    @Test
    public fun theStructuralOrderPutsBoundsBeforeShape() {
        // A manifest that is both out of range and arithmetically inconsistent reports the bound, because the bound is what stops work.
        val confused = AttachmentManifest(
            version = 1,
            objectPath = path,
            plainSizeBytes = plain,
            chunkSizeBytes = AttachmentManifestLimits.CHUNK_SIZE_MIN,
            chunkCount = 100_000,
            cipherSizeBytes = 7,
            cipherSha256 = "ab".repeat(32),
            finalTag = "cd".repeat(32),
        )
        assertEquals(AttachmentManifestProblem.ChunkCountOutOfRange, AttachmentManifestLimits.problem(confused))
    }

    @Test
    public fun malformedFieldsAreRefusedBeforeAnythingElse() {
        val base = manifestFor()
        // A version this implementation has never described, on either side of the readable range. `2` used to be here and stopped
        // being wrong when v2 was written (P06-014); `3` and `0` cannot become valid by the same accident.
        assertEquals(
            AttachmentManifestProblem.UnsupportedVersion,
            AttachmentManifestLimits.problem(base.copy(version = 3)),
        )
        assertEquals(
            AttachmentManifestProblem.UnsupportedVersion,
            AttachmentManifestLimits.problem(base.copy(version = 0)),
        )
        assertEquals(
            AttachmentManifestProblem.MalformedField,
            AttachmentManifestLimits.problem(base.copy(objectPath = " ")),
        )
        assertEquals(
            AttachmentManifestProblem.MalformedField,
            AttachmentManifestLimits.problem(base.copy(cipherSha256 = "AB".repeat(32))),
            "upper-case hex is refused rather than normalised",
        )
        assertEquals(
            AttachmentManifestProblem.MalformedField,
            AttachmentManifestLimits.problem(base.copy(finalTag = "abc")),
        )
        assertEquals(
            AttachmentManifestProblem.MalformedField,
            AttachmentManifestLimits.problem(base.copy(plainSizeBytes = -1)),
        )
        assertEquals(
            AttachmentManifestProblem.ChunkSizeOutOfRange,
            AttachmentManifestLimits.problem(base.copy(chunkSizeBytes = AttachmentManifestLimits.CHUNK_SIZE_MIN - 1)),
        )
    }

    @Test
    public fun anObjectPathTooLongForTheEncodingIsRefused() {
        // The canonical encoding prefixes each field with two bytes. A path longer than 65 535 characters would be truncated into a
        // tag that verifies for a different path, so it must never reach the tag at all.
        val tooLong = "a".repeat(AttachmentManifestLimits.MAX_OBJECT_PATH_LENGTH + 1)
        assertEquals(
            AttachmentManifestProblem.MalformedField,
            AttachmentManifestLimits.problem(manifestFor().copy(objectPath = tooLong)),
        )
        assertEquals(
            null,
            AttachmentManifestLimits.problem(manifestFor().copy(objectPath = "a".repeat(AttachmentManifestLimits.MAX_OBJECT_PATH_LENGTH))),
        )
    }

    @Test
    public fun aLyingShapeIsCaughtByArithmeticAlone() {
        val base = manifestFor()
        assertEquals(
            AttachmentManifestProblem.ShapeMismatch,
            AttachmentManifestLimits.problem(base.copy(chunkCount = base.chunkCount + 1)),
        )
        assertEquals(
            AttachmentManifestProblem.ShapeMismatch,
            AttachmentManifestLimits.problem(base.copy(cipherSizeBytes = base.cipherSizeBytes + 1)),
        )
    }

    @Test
    public fun contentOfTheWrongSizeOrDigestIsRefused() {
        val key = crypto.newFileKey()
        // A manifest describes a **sealed** object: one chunk is its plaintext plus a 16-byte tag. This test passed the ciphertext's
        // length as the plaintext length, so the manifest claimed 80 bytes for a 64-byte object and its very first assertion failed the
        // first time it was ever run (AUDIT-183). The fixture now says what it means: 64 bytes of ciphertext holding 48 bytes of
        // plaintext.
        val ciphertext = ByteArray(64) { it.toByte() }
        val manifest = crypto.buildAttachmentManifest(
            fileKey = key,
            objectPath = path,
            plainSizeBytes = ciphertext.size.toLong() - AttachmentManifestLimits.TAG_SIZE,
            cipherSha256 = crypto.sha256Hex(ciphertext),
        )
        assertEquals(ciphertext.size.toLong(), manifest.cipherSizeBytes)

        crypto.verifyManifestContent(manifest, ciphertext)

        val truncated = assertFailsWith<AttachmentManifestException> {
            // A missing tail: the first 32 bytes are still well-formed ciphertext-shaped bytes, but not the file.
            crypto.verifyManifestContent(manifest, ciphertext.copyOf(32))
        }
        assertEquals(AttachmentManifestProblem.ContentMismatch, truncated.problem)

        val substituted = ciphertext.copyOf()
        substituted[0] = (substituted[0].toInt() xor 0x01).toByte()
        assertEquals(
            AttachmentManifestProblem.ContentMismatch,
            assertFailsWith<AttachmentManifestException> { crypto.verifyManifestContent(manifest, substituted) }.problem,
            "same size, different bytes",
        )
    }

    @Test
    public fun anUnrelatedHexDigestStillProducesAWellFormedManifest() {
        // The builder checks shape, not content: only the digest is the caller's, and a wrong one is caught later by verification.
        val manifest = manifestFor(cipherSha256 = "01".repeat(32))
        assertTrue(AttachmentManifestLimits.isLowerHex(manifest.cipherSha256, 32))
        assertNotEquals("ab".repeat(32), manifest.cipherSha256)
    }
}
