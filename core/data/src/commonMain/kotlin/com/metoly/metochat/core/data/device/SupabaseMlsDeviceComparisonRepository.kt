@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.domain.device.MlsDeviceComparison
import com.metoly.metochat.core.domain.device.MlsDeviceComparisonRepository

/**
 * Builds the chat's MLS comparison pairs from the signed-in installation and every active peer device visible under RLS.
 *
 * The peer query deliberately uses the peer account id as a filter; `mls_devices` RLS permits it only when the authenticated user shares a conversation with that peer.
 * Pending, revoked, replaced and legacy rows are never offered as comparison targets. The current installation is resolved from `DeviceIdentity`, not an Auth session
 * row, and must itself have an active MLS credential before a number can be presented.
 */
internal class SupabaseMlsDeviceComparisonRepository(
    private val source: MlsDeviceDirectorySource,
    private val ownerAccountId: () -> String?,
    private val currentDeviceId: suspend () -> String?,
    private val crypto: CryptoPlatform,
) : MlsDeviceComparisonRepository {

    override suspend fun compareWith(peerAccountId: String): AppResult<List<MlsDeviceComparison>, String> {
        val owner = ownerAccountId() ?: return AppResult.Failure("No signed-in account")
        if (peerAccountId.isBlank() || peerAccountId == owner) {
            return AppResult.Failure("A different conversation participant is required")
        }
        val currentDevice = currentDeviceId() ?: return AppResult.Failure("Current device identity is unavailable")
        val localEntries = when (val result = source.loadDirectory(owner)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return result
        }
        val local = localEntries.firstOrNull {
            it.binding.deviceId == currentDevice && it.lifecycle == DeviceLifecycle.Active
        } ?: return AppResult.Failure("Current device has no active MLS credential")

        val peerEntries = when (val result = source.loadDirectory(peerAccountId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return result
        }

        val localCredential = local.toCredential(owner)
        val comparisons = peerEntries
            .asSequence()
            .filter { it.lifecycle == DeviceLifecycle.Active }
            .sortedBy { it.binding.deviceId }
            .map { peer ->
                val peerCredential = peer.toCredential(peerAccountId)
                MlsDeviceComparison(
                    localDeviceId = local.binding.deviceId,
                    localKeyVersion = local.version,
                    localFingerprint = local.binding.signingKeyFingerprint,
                    peerDeviceId = peer.binding.deviceId,
                    peerKeyVersion = peer.version,
                    peerFingerprint = peer.binding.signingKeyFingerprint,
                    safetyNumber = SafetyNumber.compute(crypto, localCredential, peerCredential),
                )
            }
            .toList()
        return AppResult.Success(comparisons)
    }

    private fun DeviceDirectoryEntry.toCredential(accountId: String) = DeviceBindingPayload(
        accountId = accountId,
        deviceId = binding.deviceId,
        keyVersion = version,
        ciphersuite = ciphersuite,
        signingKeyFingerprint = binding.signingKeyFingerprint,
    )
}
