@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * P02-021's storage groundwork: a checkpoint read back wrong is worse than no checkpoint, so every malformed input drops the device instead of guessing.
 */
class KeyHistoryCodecTest {

    private val account = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3"
    private val device = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"
    private val other = "9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d"

    private fun checkpoint(deviceId: String, version: Int, fingerprint: String, approved: Map<Int, String> = emptyMap()) =
        KeyHistoryCheckpoint(account, deviceId, version, fingerprint, approved)

    private fun key(c: KeyHistoryCheckpoint) = KeyHistoryLedger.key(c.accountId, c.deviceId)

    @Test
    fun aCheckpointSurvivesTheRoundTripIncludingItsApprovals() {
        val original = checkpoint(device, 2, "SHA256:B", approved = mapOf(1 to "SHA256:A", 2 to "SHA256:B"))
        val decoded = KeyHistoryCodec.decode(KeyHistoryCodec.encode(mapOf(key(original) to original)))

        assertEquals(original, decoded[key(original)])
    }

    @Test
    fun anEmptyLedgerEncodesToNothingAndDecodesToNothing() {
        assertEquals("", KeyHistoryCodec.encode(emptyMap()))
        assertTrue(KeyHistoryCodec.decode(KeyHistoryCodec.encode(emptyMap())).isEmpty())
        assertTrue(KeyHistoryCodec.decode(null).isEmpty())
        assertTrue(KeyHistoryCodec.decode("").isEmpty())
    }

    @Test
    fun severalDevicesRoundTrip() {
        val first = checkpoint(device, 3, "SHA256:C")
        val second = checkpoint(other, 1, "SHA256:D", approved = mapOf(1 to "SHA256:D"))
        val encoded = KeyHistoryCodec.encode(mapOf(key(first) to first, key(second) to second))

        val decoded = KeyHistoryCodec.decode(encoded)

        assertEquals(2, decoded.size)
        assertEquals(first, decoded[key(first)])
        assertEquals(second, decoded[key(second)])
    }

    @Test
    fun oneBadLineDropsOneDeviceAndLeavesTheRestAlone() {
        val good = checkpoint(device, 2, "SHA256:B")
        val encoded = KeyHistoryCodec.encode(mapOf(key(good) to good))
        val withGarbage = encoded + "\nkh1|not-a-uuid||0|SHA256:EVIL|"

        val decoded = KeyHistoryCodec.decode(withGarbage)

        assertEquals(1, decoded.size)
        assertEquals(good, decoded[key(good)])
    }

    @Test
    fun anUnknownSchemaIsRefusedRatherThanGuessed() {
        val encoded = KeyHistoryCodec.encode(mapOf(key(checkpoint(device, 1, "SHA256:A")) to checkpoint(device, 1, "SHA256:A")))
        val future = encoded.replaceFirst("kh1|", "kh2|")

        assertTrue(KeyHistoryCodec.decode(future).isEmpty(), "a decoder that guesses at a future format can guess a verification")
    }

    @Test
    fun aPartlyReadableApprovalListDropsTheWholeDevice() {
        // "+1:SHA256:A,2" — the second entry has no separator, so the list is ambiguous and must not be half-believed.
        val encoded = "kh1|$account|$device|2|SHA256:B|1:SHA256:A,2"

        assertTrue(KeyHistoryCodec.decode(encoded).isEmpty())
    }

    @Test
    fun aZeroOrNegativeVersionIsRefused() {
        assertTrue(KeyHistoryCodec.decode("kh1|$account|$device|0|SHA256:A|").isEmpty())
        assertTrue(KeyHistoryCodec.decode("kh1|$account|$device|-1|SHA256:A|").isEmpty())
    }

    @Test
    fun unparseableInputIsEmptyAndNeverThrows() {
        listOf("garbage", "|||", "kh1", "kh1|a|b|c|d|e|f|g", "\n\n\n").forEach { input ->
            assertTrue(KeyHistoryCodec.decode(input).isEmpty(), "input $input must decode to nothing")
        }
    }

    @Test
    fun aDecodedApprovalCannotVerifyADifferentFingerprint() {
        val stored = checkpoint(device, 1, "SHA256:A", approved = mapOf(1 to "SHA256:A"))
        val ledger = KeyHistoryLedger()
        KeyHistoryCodec.decode(KeyHistoryCodec.encode(mapOf(key(stored) to stored))).values.forEach(ledger::restore)

        assertTrue(ledger.isVerified(account, device))
        // ...and after the directory presents a different key for the same version, it is not verified any more.
        ledger.observe(DeviceKeyRecord(account, device, 1, "SHA256:EVIL"))
        assertFalse(ledger.isVerified(account, device))
    }
}
