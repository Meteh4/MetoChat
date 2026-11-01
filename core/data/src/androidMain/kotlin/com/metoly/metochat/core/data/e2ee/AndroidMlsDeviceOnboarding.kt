package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.local.LocalDataOwner
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Explicit production Android enrollment after the authenticated device-session RPC succeeds.
 * Never provision as a fallback for a missing/torn Keystore key or an existing database; only a
 * genuinely absent, owner-bound installation is new. No server result marks a peer verified.
 */
internal class AndroidMlsDeviceOnboarding(
    private val bridge: AndroidMlsSessionBridge,
    private val enrollment: MlsDeviceEnrollment,
    private val owner: LocalDataOwner,
) : MlsDeviceOnboarding {
    override suspend fun afterRegisteredDeviceSession(
        ownerId: String, deviceId: String, now: Instant,
    ): MlsEnrollmentOutcome {
        if (owner.userId.value != ownerId) return MlsEnrollmentOutcome.SessionChanged
        val ready = suspendRunCatching {
            val signer = bridge.signatureKey(ownerId, deviceId)
            if (signer == null) {
                // Only after the authenticated device-session registration (the caller's proof
                // of local intent). A missing key for an existing DB throws and stays blocked.
                if (owner.userId.value != ownerId) return@suspendRunCatching false
                bridge.provisionForRegisteredDevice(ownerId, deviceId)
            } else if (signer.size != 32 || signer.all { it == 0.toByte() }) {
                return@suspendRunCatching false
            }
            true
        }.getOrDefault(false)
        if (owner.userId.value != ownerId) return MlsEnrollmentOutcome.SessionChanged
        if (!ready) return MlsEnrollmentOutcome.NativeUnavailable
        // No fresh keys on retry: MlsDeviceEnrollment first confirms any pending exact wire.
        return enrollment.ensurePackages(deviceId, now, now + 7.days)
    }
}
