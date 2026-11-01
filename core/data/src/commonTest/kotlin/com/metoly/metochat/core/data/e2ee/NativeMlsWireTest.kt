package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

internal class NativeMlsWireTest {
    @Test
    fun canonicalOwnerUuidHasTheSameBigEndianBytesOnBothHosts() {
        assertContentEquals(byteArrayOf(
            0x00, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77,
            0x88.toByte(), 0x99.toByte(), 0xaa.toByte(), 0xbb.toByte(),
            0xcc.toByte(), 0xdd.toByte(), 0xee.toByte(), 0xff.toByte(),
        ), nativeMlsUuidBytes("00112233-4455-6677-8899-aabbccddeeff"))
        assertFailsWith<IllegalArgumentException> {
            nativeMlsUuidBytes("00112233-4455-6677-8899-AABBCCDDEEFF")
        }
    }

    @Test
    fun rosterUsesTheExactLengthAndSignatureKeyForEveryDevice() {
        val one = MlsPinnedDevice("ios_device-1", ByteArray(32) { 0x45 })
        val two = MlsPinnedDevice("android-2", ByteArray(32) { 0x6b })
        val wire = nativeMlsRoster(listOf(one, two))
        assertEquals(2, wire[1].toInt())
        assertEquals(one.deviceId.length, wire[2].toInt())
        assertContentEquals(one.deviceId.encodeToByteArray(), wire.copyOfRange(3, 3 + one.deviceId.length))
        assertEquals(2 + 1 + one.deviceId.length + 32 + 1 + two.deviceId.length + 32, wire.size)
        assertFailsWith<IllegalArgumentException> { nativeMlsRoster(listOf(one, one)) }
        assertFailsWith<IllegalArgumentException> {
            nativeMlsRoster(listOf(MlsPinnedDevice("ios/device", ByteArray(32))))
        }
    }

    @Test
    fun unpublishedPackagesAreBoundsCheckedAndRejectTrailingBytes() {
        val reference = ByteArray(32) { it.toByte() }
        val epochSeconds = 1_900_000_000L
        val expiry = ByteArray(8) { offset -> (epochSeconds ushr (56 - offset * 8)).toByte() }
        val wire = ByteArray(48) { 0x77 }
        val payload = byteArrayOf(0, 0, 0, 1) + reference + expiry +
            byteArrayOf(0, 0, 0, wire.size.toByte()) + wire
        val decoded = nativeMlsPackages(payload).single()
        assertContentEquals(reference, decoded.reference)
        assertContentEquals(wire, decoded.wire)
        assertEquals(epochSeconds, decoded.expiresAt.epochSeconds)
        assertTrue(nativeMlsPackages(byteArrayOf()).isEmpty())
        assertFailsWith<IllegalArgumentException> { nativeMlsPackages(payload + 0) }
        assertFailsWith<IllegalArgumentException> { nativeMlsPackages(payload.dropLast(1).toByteArray()) }
        assertFailsWith<IllegalArgumentException> { nativeMlsPackages(byteArrayOf(0, 0, 0, 101)) }
    }
}
