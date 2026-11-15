@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

public class P256EcdsaDerSignatureTest {
    @Test
    public fun acceptsCanonicalSignatureFromPlatformProvider() {
        val signatures = GroupMessageSignature()
        val keys = signatures.generateKeyPair()
        val signature = assertNotNull(
            signatures.sign(
                context = GroupMessageSignatureContext("group", 1, "device", "message"),
                ciphertext = "ciphertext",
                nonce = "nonce",
                privateKey = keys.privateKey,
            ),
        )

        assertTrue(P256EcdsaDerSignature.hasCanonicalStructure(Bytes.decode(signature)))
    }

    @Test
    public fun rejectsMalformedTruncatedNegativeAndNonCanonicalDer() {
        val malformed = listOf(
            byteArrayOf(),
            "tampered".encodeToByteArray(),
            byteArrayOf(0x30, 0x06, 0x02, 0x01, 0x01, 0x02, 0x01), // truncated second INTEGER
            byteArrayOf(0x30, 0x06, 0x02, 0x01, 0x80.toByte(), 0x02, 0x01, 0x01), // negative r
            byteArrayOf(0x30, 0x07, 0x02, 0x02, 0x00, 0x01, 0x02, 0x01, 0x01), // redundant zero
            byteArrayOf(0x30, 0x81.toByte(), 0x06, 0x02, 0x01, 0x01, 0x02, 0x01, 0x01), // long-form length
            byteArrayOf(0x30, 0x06, 0x02, 0x01, 0x01, 0x02, 0x01, 0x01, 0x00), // trailing byte
        )

        malformed.forEach { assertFalse(P256EcdsaDerSignature.hasCanonicalStructure(it)) }
    }
}
