package com.metoly.metochat.core.model.media

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The encrypted attachment manifest (`docs/security/attachment-manifest-v1.md`).
 *
 * **Two versions are read and one is written.** v1 is the shape described below; v2 adds [context], the conversation the object was
 * sealed for, so that the same ciphertext offered to another conversation is refused (P06-014). A v1 manifest carries no context and
 * therefore cannot make that promise — which is why it is still accepted, and why the spec says so in as many words.
 *
 * It travels **inside** the sealed message payload, beside the [FileKey]: the server never sees it, so it cannot be used to learn
 * a file's size or shape, and a server that edits it cannot produce a valid [finalTag].
 *
 * Why it exists at all: per-chunk AES-GCM already refuses a tampered, reordered or duplicated chunk, because the index is bound in
 * both the nonce and the associated data. Three gaps survive that:
 *
 *  1. **A missing tail.** Chunks `0..4` of a 9-chunk file each open fine; deciding that five good chunks are not the file the sender
 *     sent needs an authenticated expected count.
 *  2. **A different but valid file**, sealed under the same key and confused with this one.
 *  3. **Cost before authenticity.** A manifest claiming 10^9 chunks must be refused before any allocation or decryption.
 *
 * **Every field is required and none is defaulted.** A manifest missing a field is malformed, not defaulted: giving [chunkCount] a
 * default would silently turn an attacker's truncated object into a "valid" smaller file. `v1` therefore decodes strictly, and a
 * message that predates the manifest simply carries none ([AttachmentManifest] is nullable at the envelope, not here).
 */
@Serializable
public data class AttachmentManifest(
    @SerialName("v") public val version: Int,
    /** The object path as uploaded: binds the manifest to one object, so a manifest lifted from another fails. */
    @SerialName("object") public val objectPath: String,
    @SerialName("plain_size") public val plainSizeBytes: Long,
    @SerialName("chunk_size") public val chunkSizeBytes: Int,
    @SerialName("chunk_count") public val chunkCount: Int,
    @SerialName("cipher_size") public val cipherSizeBytes: Long,
    /** SHA-256 over the stored ciphertext, 64 lower-case hex characters. */
    @SerialName("cipher_sha256") public val cipherSha256: String,
    /** HMAC-SHA256 under the file key over the canonical encoding of every field above, 64 lower-case hex characters. */
    @SerialName("final_tag") public val finalTag: String,
    /**
     * The conversation this object was uploaded for (**v2**), or `null` for a v1 manifest.
     *
     * This is the field that makes "the same ciphertext in another message context" fail: the object path binds a manifest to one
     * object, but a path says nothing about *which conversation the object belongs to*. Copied bytes and a copied manifest therefore
     * used to verify wherever they were put; with [context] in the authenticated bytes, a manifest is only valid in the conversation it
     * was built for, as long as the reader compares it against the conversation the message actually arrived in.
     *
     * `null` is not "unbound by accident": [AttachmentManifestLimits.problem] requires it to be present for v2 and absent for v1, so the
     * version and the field can never disagree.
     */
    @SerialName("ctx") public val context: String? = null,
)

/** Why a manifest was refused. Each value is a distinct thing a caller may need to log or show differently. */
public enum class AttachmentManifestProblem {
    /** `v` is outside `MIN_VERSION..VERSION` ([AttachmentManifestLimits]): refuse, never guess. */
    UnsupportedVersion,

    /** A field is not the shape it must be — a non-hex digest, an empty object path, a negative size. */
    MalformedField,

    /** `chunk_size` outside the range the sealer can produce. */
    ChunkSizeOutOfRange,

    /** `chunk_count` outside `1..MAX_CHUNK_COUNT`. This is the bound that stops unbounded work. */
    ChunkCountOutOfRange,

    /** `chunk_count` and `cipher_size` do not follow from `plain_size` and `chunk_size`: the manifest lies about its own shape. */
    ShapeMismatch,

    /** `cipher_size` above the sealed-size ceiling: refuse before the first byte is fetched. */
    CipherTooLarge,

    /** The manifest names a different object than the message does. */
    ObjectMismatch,

    /** The tag does not verify under the file key: the manifest is forged, edited, or belongs to another object. */
    BadFinalTag,

    /** The bytes on hand are not the size or the digest the manifest states: truncation or substitution in transport. */
    ContentMismatch,

    /**
     * The manifest names a different conversation than the message it arrived in (P06-014).
     *
     * Distinct from [ObjectMismatch] because the cause is different: the object was sealed for somewhere else, so the bytes are
     * authentic and still not this message's — and the answer is to refuse rather than to retry.
     */
    ContextMismatch,
}

/** A manifest that must not be used. [problem] is the reason, and it is the only thing a caller should branch on. */
public class AttachmentManifestException(
    public val problem: AttachmentManifestProblem,
    message: String = problem.name,
) : IllegalArgumentException(message)

/**
 * The numbers, and the arithmetic that makes them numbers rather than choices.
 *
 * `MAX_CHUNK_COUNT` is **derived**, not picked: the largest legal file sealed with the smallest legal chunk size. Any manifest above
 * it claims a shape this product cannot produce, so it is refused before an allocation is sized by it (P06-021).
 *
 * These constants duplicate values that live in `CryptoPlatform` and `MessageLimits` because `core/model` cannot depend on either.
 * `tools/verify-manifest-limits.py` recomputes every one of them from those sources and fails when they disagree, which is what keeps
 * the duplication from drifting.
 */
public object AttachmentManifestLimits {

    /**
     * The version this implementation writes: **2**, which authenticates the conversation ([AttachmentManifest.context]).
     *
     * v1 is still *read*, because messages sealed before this change are in flight and in archives; [MIN_VERSION] is where the
     * compatibility line sits, and [problem] enforces that a v1 manifest carries no context and a v2 manifest must.
     */
    public const val VERSION: Int = 2

    /** The oldest version still accepted. v1 is unbound to a conversation — see the spec, §7. */
    public const val MIN_VERSION: Int = 1

    /** Smallest legal chunk size: `CryptoPlatform.MIN_FILE_CHUNK`. */
    public const val CHUNK_SIZE_MIN: Int = 65_536

    /** Largest legal chunk size: `CryptoPlatform.MAX_FILE_CHUNK`. */
    public const val CHUNK_SIZE_MAX: Int = 16_777_216

    /** Bytes a sealed chunk adds to its plaintext: `CryptoPlatform.FILE_TAG_SIZE`. */
    public const val TAG_SIZE: Int = 16

    /** Sealed-size ceiling: `MessageLimits.MAX_SEALED_FILE_BYTES`. */
    public const val MAX_SEALED_BYTES: Long = 52_428_800L

    /** Plaintext ceiling: `MessageLimits.MAX_FILE_BYTES`. */
    public const val MAX_PLAIN_BYTES: Long = 52_428_800L

    /** **800** = [MAX_PLAIN_BYTES] / [CHUNK_SIZE_MIN]: the most chunks any admissible file can have. */
    public const val MAX_CHUNK_COUNT: Int = 800

    /** Chunks for [plainSizeBytes] at [chunkSizeBytes]; `1` for an empty file, never `0`. */
    public fun chunkCountFor(plainSizeBytes: Long, chunkSizeBytes: Int): Int {
        if (plainSizeBytes <= 0L) return 1
        return ((plainSizeBytes + chunkSizeBytes - 1L) / chunkSizeBytes).toInt()
    }

    /** `plainSizeBytes` plus one tag per chunk: the size the upload must declare. */
    public fun cipherSizeFor(plainSizeBytes: Long, chunkSizeBytes: Int): Long =
        plainSizeBytes + chunkCountFor(plainSizeBytes, chunkSizeBytes).toLong() * TAG_SIZE

    /**
     * The first structural problem with [manifest], in the order the specification verifies, or `null` when it is usable.
     *
     * The order is not cosmetic: the bounds (chunk size, chunk count, cipher ceiling) are answered **before** the shape arithmetic,
     * so a manifest claiming an absurd count is refused without any work proportional to that count.
     */
    public fun problem(manifest: AttachmentManifest): AttachmentManifestProblem? {
        if (manifest.version < MIN_VERSION || manifest.version > VERSION) {
            return AttachmentManifestProblem.UnsupportedVersion
        }
        // The version and the context travel together: a v2 manifest without one is malformed, and a v1 manifest that carries one is
        // lying about what it authenticates. Neither is repaired by guessing.
        when (manifest.version) {
            MIN_VERSION -> if (manifest.context != null) return AttachmentManifestProblem.MalformedField
            else -> {
                val context = manifest.context
                if (context.isNullOrBlank()) return AttachmentManifestProblem.MalformedField
                if (context.length > MAX_CONTEXT_LENGTH) return AttachmentManifestProblem.MalformedField
            }
        }
        if (manifest.objectPath.isBlank()) return AttachmentManifestProblem.MalformedField
        if (manifest.objectPath.length > MAX_OBJECT_PATH_LENGTH) return AttachmentManifestProblem.MalformedField
        if (manifest.plainSizeBytes < 0L) return AttachmentManifestProblem.MalformedField
        if (!isLowerHex(manifest.cipherSha256, 32)) return AttachmentManifestProblem.MalformedField
        if (!isLowerHex(manifest.finalTag, 32)) return AttachmentManifestProblem.MalformedField
        if (manifest.chunkSizeBytes !in CHUNK_SIZE_MIN..CHUNK_SIZE_MAX) return AttachmentManifestProblem.ChunkSizeOutOfRange
        if (manifest.chunkCount < 1 || manifest.chunkCount > MAX_CHUNK_COUNT) {
            return AttachmentManifestProblem.ChunkCountOutOfRange
        }
        if (manifest.chunkCount != chunkCountFor(manifest.plainSizeBytes, manifest.chunkSizeBytes)) {
            return AttachmentManifestProblem.ShapeMismatch
        }
        if (manifest.cipherSizeBytes != cipherSizeFor(manifest.plainSizeBytes, manifest.chunkSizeBytes)) {
            return AttachmentManifestProblem.ShapeMismatch
        }
        if (manifest.cipherSizeBytes > MAX_SEALED_BYTES) return AttachmentManifestProblem.CipherTooLarge
        return null
    }

    /**
     * The longest conversation binding the canonical encoding carries. A conversation id is a uuid (36 characters) or, in the
     * tests and fixtures, a short slug; 128 leaves room for both and still refuses a string nobody would send on purpose.
     */
    public const val MAX_CONTEXT_LENGTH: Int = 128

    /**
     * The longest object path the canonical encoding can carry: its length prefix is two bytes, so anything longer would be
     * silently truncated into a tag that verifies for a *different* path. Refusing is the only safe answer.
     */
    public const val MAX_OBJECT_PATH_LENGTH: Int = 65_535

    /** True when [text] is exactly [bytes] lower-case hex characters. Upper case is refused rather than normalised. */
    public fun isLowerHex(text: String, bytes: Int): Boolean {
        if (text.length != bytes * 2) return false
        for (character in text) {
            val isDigit = character in '0'..'9'
            val isLowerHexLetter = character in 'a'..'f'
            if (!isDigit && !isLowerHexLetter) return false
        }
        return true
    }
}
