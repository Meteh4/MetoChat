@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * P02-002: what a local device identifier may be, and what happens when one is already taken.
 *
 * The accepted form is the one that ships: a canonical lowercase UUID **v4**. Every refusal below is a value that would otherwise look like an identifier and would name
 * something other than one installation.
 */
class LocalDeviceIdsTest {

    private val canonical: String = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"
    private val otherKey: String = "SHA256:AAAA"
    private val ourKey: String = "SHA256:BBBB"

    @Test
    fun aCanonicalV4IdentifierIsAccepted() {
        assertTrue(LocalDeviceIds.isWellFormed(canonical))
    }

    @Test
    fun anUppercaseIdentifierIsRefusedBecauseItIsADifferentString() {
        // Two cases in one value would be two devices to every store and every map, i.e. a collision with a formatting bug for a cause.
        assertFalse(LocalDeviceIds.isWellFormed(canonical.uppercase()))
    }

    @Test
    fun aVersionOneIdentifierIsRefusedBecauseItsBitsAreNotRandom() {
        // v1 carries a timestamp and a MAC address: hardware-derived bits, in the field that must be a per-install random.
        assertFalse(LocalDeviceIds.isWellFormed("3f2b9c1e-4d5a-1f6b-8c7d-90e1f2a3b4c5"))
    }

    @Test
    fun aDerivedIdentifierIsRefused() {
        // v3/v5 are hashes of a name — the "derived from the account" shape this identifier must never take.
        assertFalse(LocalDeviceIds.isWellFormed("3f2b9c1e-4d5a-3f6b-8c7d-90e1f2a3b4c5"))
        assertFalse(LocalDeviceIds.isWellFormed("3f2b9c1e-4d5a-5f6b-8c7d-90e1f2a3b4c5"))
    }

    @Test
    fun aMalformedIdentifierIsRefused() {
        assertFalse(LocalDeviceIds.isWellFormed(""))
        assertFalse(LocalDeviceIds.isWellFormed("3f2b9c1e4d5a4f6b8c7d90e1f2a3b4c5"))
        assertFalse(LocalDeviceIds.isWellFormed("3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c"))
        assertFalse(LocalDeviceIds.isWellFormed("dev_3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"))
        assertFalse(LocalDeviceIds.isWellFormed("user@example.com"))
        // The variant octet must be 10xx; a value outside it is not a v4 identifier whatever the version nibble says.
        assertFalse(LocalDeviceIds.isWellFormed("3f2b9c1e-4d5a-4f6b-0c7d-90e1f2a3b4c5"))
    }

    @Test
    fun anIdentifierNobodyBoundYetIsFresh() {
        val binding = LocalDeviceIds.bind(candidate = canonical, signingKeyFingerprint = ourKey, existing = null)

        assertIs<DeviceIdBinding.Fresh>(binding)
        assertEquals(canonical, (binding as DeviceIdBinding.Fresh).deviceId)
    }

    @Test
    fun theSameIdentifierAndTheSameKeyIsTheSameDevice() {
        val existing = DeviceBinding(deviceId = canonical, signingKeyFingerprint = ourKey)

        val binding = LocalDeviceIds.bind(candidate = canonical, signingKeyFingerprint = ourKey, existing = existing)

        assertIs<DeviceIdBinding.Existing>(binding)
    }

    @Test
    fun theSameIdentifierWithAnotherKeyIsRefusedRatherThanAdopted() {
        // A copied identifier, a restored container or a genuine collision. Adopting it would let two keys speak as one device.
        val existing = DeviceBinding(deviceId = canonical, signingKeyFingerprint = otherKey)

        val binding = LocalDeviceIds.bind(candidate = canonical, signingKeyFingerprint = ourKey, existing = existing)

        assertIs<DeviceIdBinding.Refused>(binding)
        assertEquals(DeviceIdRefusal.BoundToAnotherKey(otherKey), (binding as DeviceIdBinding.Refused).reason)
    }

    @Test
    fun aMalformedIdentifierIsRefusedBeforeAnyRowIsConsulted() {
        assertIs<DeviceIdBinding.Refused>(
            LocalDeviceIds.bind(candidate = "not-an-identifier", signingKeyFingerprint = ourKey, existing = null),
        )

        // A row for a different identifier than the one being bound cannot be this installation's row.
        val binding = LocalDeviceIds.bind(
            candidate = canonical,
            signingKeyFingerprint = ourKey,
            existing = DeviceBinding(deviceId = "9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d", signingKeyFingerprint = ourKey),
        )

        assertEquals(DeviceIdRefusal.Malformed, (binding as DeviceIdBinding.Refused).reason)
    }
}
