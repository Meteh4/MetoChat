@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform

/**
 * The envelope version of a protected record (P01-006, ADR 0066 §3).
 *
 * It is written into the record **and** authenticated as part of the associated data, so a record's stated format cannot be edited without
 * the tag failing. Changing the envelope's bytes means bumping this, and an old record then answers
 * [ProtectedRecordOpen.UnsupportedVersion] instead of being read as the new shape.
 */
internal const val PROTECTED_RECORD_ENVELOPE_VERSION: Int = 1

/** The record's IV is 12 bytes: the same size `CryptoPlatform.openRecord` accepts, and nothing else does. */
private const val RECORD_IV_BYTES: Int = 12

/**
 * What a protected record is bound to (ADR 0066 §3): `owner_id ‖ record_label ‖ record_key ‖ schema_generation ‖ envelope_version`.
 *
 * All five travel into the AEAD's associated data and **none of them is stored beside the ciphertext** — they are rebuilt from the caller's
 * answer, which is what makes a copied row fail: a record moved to another owner, another label, another key name or another schema
 * generation does not open (P01-005 binds the owner half; P01-007 maps the failure).
 */
internal data class ProtectedRecordContext(
    val ownerId: String,
    val label: String,
    val recordKey: String,
    val schemaGeneration: Int,
) {

    /**
     * The associated data the AEAD authenticates.
     *
     * Every field is **length-prefixed**, so a field cannot borrow the end of the one before it: `("ab", "c")` and `("a", "bc")` describe
     * different records and must not share an AAD.
     */
    internal fun associatedData(envelopeVersion: Int): ByteArray =
        lengthPrefixed(ownerId) +
            lengthPrefixed(label) +
            lengthPrefixed(recordKey) +
            lengthPrefixed(schemaGeneration.toString()) +
            lengthPrefixed(envelopeVersion.toString())
}

/**
 * One stored record: `<envelopeVersion:1><iv:12><ciphertext>`.
 *
 * The context is deliberately **not** stored with it (see [ProtectedRecordContext]): what is stored is the minimum needed to try, and the
 * attempt itself is the check.
 */
internal class ProtectedRecord(
    val envelopeVersion: Int,
    val iv: ByteArray,
    val ciphertext: ByteArray,
) {

    fun toBytes(): ByteArray = byteArrayOf(envelopeVersion.toByte()) + iv + ciphertext

    internal companion object {

        /** `null` for anything too short to be a record, rather than a partly-read one. */
        fun fromBytes(bytes: ByteArray): ProtectedRecord? {
            if (bytes.size <= 1 + RECORD_IV_BYTES) return null
            return ProtectedRecord(
                envelopeVersion = bytes[0].toInt() and 0xFF,
                iv = bytes.copyOfRange(1, 1 + RECORD_IV_BYTES),
                ciphertext = bytes.copyOfRange(1 + RECORD_IV_BYTES, bytes.size),
            )
        }
    }
}

/** What opening a record produced. */
internal sealed interface ProtectedRecordOpen {

    class Plaintext(val bytes: ByteArray) : ProtectedRecordOpen

    /**
     * The tag did not verify. Tampering, a truncated write, the wrong key, or **the wrong context** — deliberately one answer, because a
     * distinction here is a distinction between "your row is broken" and "this row belongs to somebody else", and the second is not the
     * caller's information (ADR 0066 §3). No partial plaintext is returned.
     */
    data object NotAuthenticated : ProtectedRecordOpen

    /** The record says it is a format this build does not know. Refused rather than guessed. */
    data class UnsupportedVersion(val version: Int) : ProtectedRecordOpen
}

/**
 * Seals [plaintext] under [key] as a record bound to [context] (P01-006).
 *
 * [key] is the record key the caller derived; the IV is fresh from the platform generator. **One key must not seal two records under the
 * same IV** — the AEAD's own guarantee — and that is why the IV lives in the sealed result rather than in a counter here: the caller stores
 * it, and a re-use would have to be deliberate and visible rather than accidental.
 */
internal fun sealProtectedRecord(
    crypto: CryptoPlatform,
    key: ByteArray,
    context: ProtectedRecordContext,
    plaintext: ByteArray,
): ProtectedRecord {
    val version = PROTECTED_RECORD_ENVELOPE_VERSION
    val iv = crypto.randomBytes(RECORD_IV_BYTES)
    val ciphertext = crypto.sealRecord(key, iv, plaintext, context.associatedData(version))
    return ProtectedRecord(envelopeVersion = version, iv = iv, ciphertext = ciphertext)
}

/**
 * Opens [record] under [key] and [context] (P01-006; the vault boundary that supplies the key is P01-007).
 *
 * The version check comes first and the authentication second: a record from another format is refused without an attempt, and everything
 * else is one attempt whose failure is [ProtectedRecordOpen.NotAuthenticated].
 */
internal fun openProtectedRecord(
    crypto: CryptoPlatform,
    key: ByteArray,
    context: ProtectedRecordContext,
    record: ProtectedRecord,
): ProtectedRecordOpen {
    if (record.envelopeVersion != PROTECTED_RECORD_ENVELOPE_VERSION) {
        return ProtectedRecordOpen.UnsupportedVersion(record.envelopeVersion)
    }
    val plaintext = crypto.openRecord(key, record.iv, record.ciphertext, context.associatedData(record.envelopeVersion))
        ?: return ProtectedRecordOpen.NotAuthenticated
    return ProtectedRecordOpen.Plaintext(plaintext)
}

/** `length:2 (big-endian) ‖ field`, the same discipline the attachment manifest uses for its fields. */
private fun lengthPrefixed(field: String): ByteArray {
    val bytes = field.encodeToByteArray()
    require(bytes.size <= 0xFFFF) { "a protected record's fields must fit in 65535 bytes" }
    return byteArrayOf((bytes.size ushr 8).toByte(), bytes.size.toByte()) + bytes
}
