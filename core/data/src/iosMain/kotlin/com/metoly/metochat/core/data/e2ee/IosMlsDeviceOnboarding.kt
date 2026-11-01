package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.local.LocalDataOwner
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** Explicit iOS creation only AFTER an authenticated device-session registration. */
internal class IosMlsDeviceOnboarding(
    private val bridge: IosMlsSessionBridge,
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
                if (owner.userId.value != ownerId) return@suspendRunCatching false
                bridge.provisionForRegisteredDevice(ownerId, deviceId)
            } else if (signer.size != 32 || signer.all { it == 0.toByte() }) {
                return@suspendRunCatching false
            }
            true
        }.getOrDefault(false)
        if (owner.userId.value != ownerId) return MlsEnrollmentOutcome.SessionChanged
        if (!ready) return MlsEnrollmentOutcome.NativeUnavailable
        // Pending KeyPackages are replayed exactly; no fresh signer on retries.
        return enrollment.ensurePackages(deviceId, now, now + 7.days)
    }
}
