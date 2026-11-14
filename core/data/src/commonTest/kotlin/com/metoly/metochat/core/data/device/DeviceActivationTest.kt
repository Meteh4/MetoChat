@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * P02-008: authentication does not activate a device — an owner approval does, and only for the device and key it names.
 */
class DeviceActivationTest {

    private val binding = DeviceBinding(
        deviceId = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5",
        signingKeyFingerprint = "SHA256:LEAF",
    )
    private val pending = DeviceDirectoryEntry(binding = binding, lifecycle = DeviceLifecycle.PendingApproval)

    private fun approval(
        deviceId: String = binding.deviceId,
        fingerprint: String = binding.signingKeyFingerprint,
        source: ApprovalSource = ApprovalSource.Pairing,
    ) = DeviceApproval(deviceId = deviceId, signingKeyFingerprint = fingerprint, source = source)

    @Test
    fun thePendingDeviceBecomesActive() {
        val outcome = DeviceActivation.approve(pending, approval())

        val activated = assertIs<ActivationOutcome.Activated>(outcome)
        assertEquals(DeviceLifecycle.Active, activated.entry.lifecycle)
        assertEquals(binding, activated.entry.binding)
        assertTrue(DeviceDirectoryPolicy.maySend(activated.entry.lifecycle))
    }

    @Test
    fun anApprovalForAnotherDeviceActivatesNothing() {
        val outcome = DeviceActivation.approve(pending, approval(deviceId = "9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d"))

        assertEquals(ActivationOutcome.Refused(ActivationRefusal.NotThisDevice), outcome)
    }

    @Test
    fun anApprovalForAnotherKeyActivatesNothing() {
        // The id is not a key: an approval for a different leaf of the same installation is a different decision.
        val outcome = DeviceActivation.approve(pending, approval(fingerprint = "SHA256:ROTATED"))

        assertEquals(ActivationOutcome.Refused(ActivationRefusal.NotThisKey), outcome)
    }

    @Test
    fun approvingAnActiveDeviceAgainChangesNothing() {
        val active = pending.copy(lifecycle = DeviceLifecycle.Active)

        assertEquals(ActivationOutcome.AlreadyApproved, DeviceActivation.approve(active, approval()))
    }

    @Test
    fun aRevokedDeviceNeedsANewRegistrationRatherThanAnApproval() {
        val revoked = pending.copy(lifecycle = DeviceLifecycle.Revoked)

        assertEquals(
            ActivationOutcome.Refused(ActivationRefusal.NotPending),
            DeviceActivation.approve(revoked, approval()),
        )
    }

    @Test
    fun bothApprovalSourcesFollowTheSameRule() {
        // Pairing and recovery are both owner decisions; neither widens what may be activated.
        val viaPairing = DeviceActivation.approve(pending, approval(source = ApprovalSource.Pairing))
        val viaRecovery = DeviceActivation.approve(pending, approval(source = ApprovalSource.Recovery))

        assertEquals(viaPairing, viaRecovery)
        assertEquals(
            ActivationOutcome.Refused(ActivationRefusal.NotThisKey),
            DeviceActivation.approve(pending, approval(fingerprint = "SHA256:ROTATED", source = ApprovalSource.Recovery)),
        )
    }
}
