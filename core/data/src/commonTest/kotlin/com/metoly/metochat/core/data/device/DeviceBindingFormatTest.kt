@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * P02-004: the bytes a device signs, and every way they must refuse to be read.
 *
 * A `BasicCredential` is not self-authenticating (ADR 0064), so these bytes *are* the claim. Two encoders that disagree produce two strings and a signature that is
 * "valid" for a credential the other side cannot read — the tests below are about preventing exactly that.
 */
class DeviceBindingFormatTest {

    private val payload = DeviceBindingPayload(
        accountId = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3",
        deviceId = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5",
        keyVersion = 1,
        ciphersuite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519",
        signingKeyFingerprint = "SHA256:LEAF",
    )

    private val versionIndex: Int = "metochat.device-binding".length

    @Test
    fun aPayloadEncodesAndDecodesToItself() {
        val decoded = DeviceBindingFormat.decode(DeviceBindingFormat.encode(payload))

        assertEquals(payload, decoded.getOrNull())
    }

    @Test
    fun theFieldBoundariesCannotShift() {
        // Without length prefixes these two payloads would be the same bytes: ("ab","c") vs ("a","bc").
        val left = payload.copy(accountId = "ab", deviceId = "c")
        val right = payload.copy(accountId = "a", deviceId = "bc")

        assertNotEquals(
            DeviceBindingFormat.signedBytes(left).toList(),
            DeviceBindingFormat.signedBytes(right).toList(),
        )
    }

    @Test
    fun anUnknownFormatVersionIsRefusedRatherThanGuessedAt() {
        val bytes = DeviceBindingFormat.encode(payload)
        bytes[versionIndex] = 9

        val failure = (DeviceBindingFormat.decode(bytes).exceptionOrNull() as DeviceBindingException).failure

        assertEquals(DeviceBindingFailure.UnknownFormatVersion, failure)
    }

    @Test
    fun truncatedAndTrailingBytesAreRefused() {
        val bytes = DeviceBindingFormat.encode(payload)

        val truncated = (DeviceBindingFormat.decode(bytes.copyOfRange(0, bytes.size - 1)).exceptionOrNull() as DeviceBindingException)
        val trailing = (DeviceBindingFormat.decode(bytes + byteArrayOf(0)).exceptionOrNull() as DeviceBindingException)

        assertTrue(truncated.failure is DeviceBindingFailure.Malformed)
        assertTrue(trailing.failure is DeviceBindingFailure.Malformed)
    }

    @Test
    fun everyFieldParticipatesInTheSignedBytes() {
        val baseline = DeviceBindingFormat.signedBytes(payload)

        listOf(
            payload.copy(accountId = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c4"),
            payload.copy(deviceId = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c6"),
            payload.copy(keyVersion = 2),
            payload.copy(signingKeyFingerprint = "SHA256:OTHER"),
        ).forEach { changed ->
            assertFalse(DeviceBindingFormat.signedBytes(changed).contentEquals(baseline), "$changed must not sign the same bytes")
        }
    }

    @Test
    fun aCiphersuiteOutsideTheSelectedOneIsRefusedOnDecode() {
        // ADR 0064 selected one ciphersuite; a credential naming another is refused instead of re-interpreted, or a downgrade would read as the same signature.
        val foreign = payload.copy(ciphersuite = "MLS_256_DHKEMX448_AES256GCM_SHA512_Ed448")

        val failure = (DeviceBindingFormat.decode(DeviceBindingFormat.encode(foreign)).exceptionOrNull() as DeviceBindingException).failure

        assertEquals(DeviceBindingFailure.UnsupportedCiphersuite, failure)
        assertTrue(DeviceBindingFormat.SUPPORTED_CIPHERSUITES.contains(payload.ciphersuite))
        assertContentEquals(
            DeviceBindingFormat.encode(payload),
            DeviceBindingFormat.signedBytes(DeviceBindingFormat.decode(DeviceBindingFormat.encode(payload)).getOrThrow()),
        )
    }
}
