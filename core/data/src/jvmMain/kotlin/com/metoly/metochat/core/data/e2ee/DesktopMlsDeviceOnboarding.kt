package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.local.LocalDataOwner
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Desktop signer creation only AFTER this installation's authenticated device-session RPC and
 * refresh succeed. Missing/torn OS credentials or native libraries remain unavailable; retries
 * republish the exact committed KeyPackages, never a new signer or plaintext fallback.
 */
internal class DesktopMlsDeviceOnboarding(
    private val bridge: DesktopMlsSessionBridge,
    private val enrollment: MlsDeviceEnrollment,
    private val owner: LocalDataOwner,
) : MlsDeviceOnboarding {
    private val log = Logger.withTag("DesktopMlsOnboarding")

    override suspend fun afterRegisteredDeviceSession(
        ownerId: String, deviceId: String, now: Instant,
    ): MlsEnrollmentOutcome {
        if (owner.userId.value != ownerId) return MlsEnrollmentOutcome.SessionChanged
        var stage = "signer lookup"
        val ready = suspendRunCatching {
            val signer = bridge.signatureKey(ownerId, deviceId)
            if (signer == null) {
                if (owner.userId.value != ownerId) return@suspendRunCatching false
                stage = "first-time native provisioning"
                bridge.provisionForRegisteredDevice(ownerId, deviceId)
            } else if (signer.size != 32 || signer.all { it == 0.toByte() }) {
                log.w { "MLS Desktop onboarding: invalid native signer" }
                return@suspendRunCatching false
            }
            true
        }.onFailure { log.w { "MLS Desktop onboarding failed at $stage" } }
            .getOrDefault(false)
        if (owner.userId.value != ownerId) return MlsEnrollmentOutcome.SessionChanged
        if (!ready) return MlsEnrollmentOutcome.NativeUnavailable
        return enrollment.ensurePackages(deviceId, now, now + 7.days)
    }
}
