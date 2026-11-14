@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The protected-record envelope (P01-006): format version, and the AAD that binds a record to its owner, label, key name and schema
 * generation (ADR 0066 §3). Every case is a real AEAD through `CryptoPlatform` — the point is what does **not** open.
 */
class ProtectedRecordTest {

    private val crypto = CryptoPlatform()
    private val key = ByteArray(32) { (it + 1).toByte() }
    private val context = ProtectedRecordContext(
        ownerId = "owner-1",
        label = "identity-key",
        recordKey = "crypto:identity",
        schemaGeneration = 7,
    )

    @Test
    fun aSealedRecordOpensToItsPlaintext() {
        val plaintext = "the private half of an identity".encodeToByteArray()

        val record = sealProtectedRecord(crypto, key, context, plaintext)
        val opened = openProtectedRecord(crypto, key, context, record)

        assertEquals(plaintext.toList(), assertIs<ProtectedRecordOpen.Plaintext>(opened).bytes.toList())
        assertEquals(PROTECTED_RECORD_ENVELOPE_VERSION, record.envelopeVersion)
        assertEquals(12, record.iv.size, "the IV is not the size the crypto module accepts")
    }

    @Test
    fun aTamperedCiphertextDoesNotOpenAndYieldsNoPlaintext() {
        val record = sealProtectedRecord(crypto, key, context, "material".encodeToByteArray())
        val tampered = ProtectedRecord(record.envelopeVersion, record.iv, record.ciphertext.copyOf().also { it[0] = (it[0] + 1).toByte() })

        assertEquals(ProtectedRecordOpen.NotAuthenticated, openProtectedRecord(crypto, key, context, tampered))
    }

    @Test
    fun anotherOwnerDoesNotOpenTheSameRecord() {
        val record = sealProtectedRecord(crypto, key, context, "material".encodeToByteArray())

        assertFalse(
            openProtectedRecord(crypto, key, context.copy(ownerId = "owner-2"), record) is ProtectedRecordOpen.Plaintext,
            "a record opened for an owner it was not sealed for",
        )
    }

    @Test
    fun anotherLabelDoesNotOpenTheSameRecord() {
        val record = sealProtectedRecord(crypto, key, context, "material".encodeToByteArray())

        assertEquals(
            ProtectedRecordOpen.NotAuthenticated,
            openProtectedRecord(crypto, key, context.copy(label = "draft-text"), record),
        )
    }

    @Test
    fun anotherRecordKeyNameDoesNotOpenTheSameRecord() {
        val record = sealProtectedRecord(crypto, key, context, "material".encodeToByteArray())

        assertEquals(
            ProtectedRecordOpen.NotAuthenticated,
            openProtectedRecord(crypto, key, context.copy(recordKey = "crypto:other"), record),
        )
    }

    @Test
    fun anotherSchemaGenerationDoesNotOpenTheSameRecord() {
        val record = sealProtectedRecord(crypto, key, context, "material".encodeToByteArray())

        assertEquals(
            ProtectedRecordOpen.NotAuthenticated,
            openProtectedRecord(crypto, key, context.copy(schemaGeneration = 8), record),
        )
    }

    @Test
    fun anEditedVersionByteIsRefusedRatherThanGuessed() {
        val record = sealProtectedRecord(crypto, key, context, "material".encodeToByteArray())
        val nextVersion = ProtectedRecord(
            envelopeVersion = PROTECTED_RECORD_ENVELOPE_VERSION + 1,
            iv = record.iv,
            ciphertext = record.ciphertext,
        )

        val opened = openProtectedRecord(crypto, key, context, nextVersion)

        assertEquals(ProtectedRecordOpen.UnsupportedVersion(PROTECTED_RECORD_ENVELOPE_VERSION + 1), opened)
    }

    @Test
    fun theStoredBytesRoundTripAndATruncatedOneIsRefused() {
        val record = sealProtectedRecord(crypto, key, context, "material".encodeToByteArray())

        val restored = ProtectedRecord.fromBytes(record.toBytes())

        assertEquals(PROTECTED_RECORD_ENVELOPE_VERSION, restored?.envelopeVersion)
        assertEquals(record.iv.toList(), restored?.iv?.toList())
        assertEquals(record.ciphertext.toList(), restored?.ciphertext?.toList())
        assertNull(ProtectedRecord.fromBytes(byteArrayOf(1, 2, 3)), "a truncated envelope was read as a record")
    }

    @Test
    fun aLabelCannotBorrowTheEndOfAnOwner() {
        // Without length prefixes, ("ab","c") and ("a","bc") would build the same associated data, and a record could be moved between them.
        val first = ProtectedRecordContext(ownerId = "ab", label = "c", recordKey = "k", schemaGeneration = 1)
        val second = ProtectedRecordContext(ownerId = "a", label = "bc", recordKey = "k", schemaGeneration = 1)

        assertTrue(
            first.associatedData(PROTECTED_RECORD_ENVELOPE_VERSION).toList() !=
                second.associatedData(PROTECTED_RECORD_ENVELOPE_VERSION).toList(),
            "two different records share an associated data",
        )
    }
}
