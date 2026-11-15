@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * P02-006 and P02-007: which devices may receive, and which one may send.
 *
 * The interesting answers are the refusals: a pending device is *registered* and still may not act, and an empty recipient set means "nobody to send to", never "send to
 * whoever is left".
 */
class DeviceDirectoryPolicyTest {

    private fun entry(deviceId: String, key: String, lifecycle: DeviceLifecycle) = DeviceDirectoryEntry(
        binding = DeviceBinding(deviceId = deviceId, signingKeyFingerprint = key),
        lifecycle = lifecycle,
    )

    private val active = entry("3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5", "SHA256:ACTIVE", DeviceLifecycle.Active)
    private val pending = entry("9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d", "SHA256:PENDING", DeviceLifecycle.PendingApproval)
    private val revoked = entry("1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d", "SHA256:REVOKED", DeviceLifecycle.Revoked)
    private val replaced = entry("2b3c4d5e-6f7a-4b8c-9d0e-1f2a3b4c5d6e", "SHA256:REPLACED", DeviceLifecycle.Replaced)
    private val legacy = entry("3c4d5e6f-7a8b-4c9d-8e1f-2a3b4c5d6e7f", "SHA256:LEGACY", DeviceLifecycle.LegacyOnly)

    @Test
    fun onlyTheActiveDeviceEntersTheRecipientSet() {
        val recipients = DeviceDirectoryPolicy.recipientSet(listOf(active, pending, revoked, replaced, legacy))

        assertEquals(listOf("SHA256:ACTIVE"), recipients.map { it.binding.signingKeyFingerprint })
    }

    @Test
    fun aPendingDeviceIsARegisteredDeviceThatStillReceivesNothing() {
        assertTrue(DeviceDirectoryPolicy.recipientSet(listOf(pending)).isEmpty())
    }

    @Test
    fun anEmptyDirectoryMeansNobodyRatherThanEverybody() {
        assertTrue(DeviceDirectoryPolicy.recipientSet(emptyList()).isEmpty())
    }

    @Test
    fun anActiveRowMakesThisInstallationActive() {
        assertEquals(DeviceStanding.Active, DeviceDirectoryPolicy.standing(active))
    }

    @Test
    fun aPendingRowWaitsForTheOwnersApproval() {
        // Authentication happened; activation did not. This is the state P02-007 exists to make unskippable.
        assertEquals(DeviceStanding.AwaitingApproval, DeviceDirectoryPolicy.standing(pending))
    }

    @Test
    fun onlyTheActiveStateMaySend() {
        assertTrue(DeviceDirectoryPolicy.maySend(DeviceLifecycle.Active))
        DeviceLifecycle.entries.filter { it != DeviceLifecycle.Active }.forEach { lifecycle ->
            assertFalse(DeviceDirectoryPolicy.maySend(lifecycle), "$lifecycle must not send")
        }
    }

    @Test
    fun everyBlockedStateIsNamedRatherThanGeneric() {
        assertEquals(DeviceStanding.Blocked(DeviceStanding.Reason.Revoked), DeviceDirectoryPolicy.standing(revoked))
        assertEquals(DeviceStanding.Blocked(DeviceStanding.Reason.Replaced), DeviceDirectoryPolicy.standing(replaced))
        assertEquals(DeviceStanding.Blocked(DeviceStanding.Reason.LegacyOnly), DeviceDirectoryPolicy.standing(legacy))
        assertEquals(DeviceStanding.Blocked(DeviceStanding.Reason.NotRegistered), DeviceDirectoryPolicy.standing(null))
    }

    @Test
    fun aBlockedStandingIsNotAnAndroidStyleGenericFailure() {
        // The distinction the person needs: a reinstall did not lose them a device, a revocation did.
        val standing = DeviceDirectoryPolicy.standing(replaced)
        assertIs<DeviceStanding.Blocked>(standing)
        assertFalse((standing as DeviceStanding.Blocked).reason == DeviceStanding.Reason.Revoked)
    }
}
