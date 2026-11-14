@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.e2ee.MlsGroupStateDeletionCoordinator
import com.metoly.metochat.core.domain.device.MlsDeviceComparison
import com.metoly.metochat.core.domain.device.MlsDeviceComparisonFailure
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
    private val keyHistory: KeyHistoryRepository,
    private val groupStateDeletion: MlsGroupStateDeletionCoordinator? = null,
) : MlsDeviceComparisonRepository {

    override suspend fun compareWith(peerAccountId: String): AppResult<List<MlsDeviceComparison>, MlsDeviceComparisonFailure> {
        val owner = ownerAccountId() ?: return AppResult.Failure(MlsDeviceComparisonFailure.NotSignedIn)
        if (peerAccountId.isBlank() || peerAccountId == owner) {
            return AppResult.Failure(MlsDeviceComparisonFailure.InvalidPeer)
        }
        val currentDevice = currentDeviceId() ?: return AppResult.Failure(MlsDeviceComparisonFailure.CurrentDeviceUnavailable)
        val localEntries = when (val result = source.loadDirectory(owner)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return AppResult.Failure(MlsDeviceComparisonFailure.LocalDirectoryUnavailable)
        }
        val localEntry = localEntries.firstOrNull { it.binding.deviceId == currentDevice }
        val alreadyRevoked = groupStateDeletion?.isDeviceRevoked(currentDevice) == true
        if (localEntry?.lifecycle == DeviceLifecycle.Revoked || alreadyRevoked) {
            // A directory answer is a revocation signal, not permission to keep using the
            // previously cached group state. The coordinator retains the negative fence even if
            // its physical provider erase has to be retried later.
            groupStateDeletion?.revokeDevice(currentDevice)
            return AppResult.Failure(MlsDeviceComparisonFailure.LocalCredentialUnavailable)
        }
        val local = localEntry?.takeIf { it.lifecycle == DeviceLifecycle.Active }
            ?: return AppResult.Failure(MlsDeviceComparisonFailure.LocalCredentialUnavailable)

        val peerEntries = when (val result = source.loadDirectory(peerAccountId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return AppResult.Failure(MlsDeviceComparisonFailure.PeerDirectoryUnavailable)
        }

        val localCredential = local.toCredential(owner)
        val comparisons = peerEntries
            .asSequence()
            .filter { it.lifecycle == DeviceLifecycle.Active }
            .sortedBy { it.binding.deviceId }
            .map { peer ->
                val peerCredential = peer.toCredential(peerAccountId)
                val safetyNumber = SafetyNumber.compute(crypto, localCredential, peerCredential)
                val peerRecord = DeviceKeyRecord(
                    accountId = peerAccountId,
                    deviceId = peer.binding.deviceId,
                    keyVersion = peer.version,
                    signingKeyFingerprint = peer.binding.signingKeyFingerprint,
                )
                val peerDecision = keyHistory.observe(peerRecord)
                val unresolvedChange = when (val classification = peerDecision.classification) {
                    is KeyChangeClass.Unexplained, is KeyChangeClass.Rollback -> classification
                    KeyChangeClass.FirstSeen, KeyChangeClass.Unchanged, KeyChangeClass.Approved -> null
                }
                // Verification is scoped to the exact local/peer credential pair, not just the peer leaf.
                // A local reinstall or key rotation therefore creates a fresh pair that cannot inherit a prior "verified" label.
                val pairRecord = safetyNumber.toPairRecord(
                    accountId = peerAccountId,
                    localDeviceId = local.binding.deviceId,
                    peerDeviceId = peer.binding.deviceId,
                )
                val pairDecision = keyHistory.observe(pairRecord)
                val verified = keyHistory.isVerified(peerAccountId, pairRecord.deviceId)
                val banner = when {
                    unresolvedChange != null -> ChatSecurityPresenter.banner(verified = false, change = unresolvedChange)
                    verified -> ChatSecurityPresenter.banner(verified = true, change = null)
                    pairDecision.classification == KeyChangeClass.FirstSeen -> ChatSecurityPresenter.firstContactBanner()
                    else -> ChatSecurityPresenter.banner(verified = false, change = null)
                }
                MlsDeviceComparison(
                    localDeviceId = local.binding.deviceId,
                    localKeyVersion = local.version,
                    localFingerprint = local.binding.signingKeyFingerprint,
                    peerDeviceId = peer.binding.deviceId,
                    peerKeyVersion = peer.version,
                    peerFingerprint = peer.binding.signingKeyFingerprint,
                    safetyNumber = safetyNumber,
                    assuranceLabelKey = banner.labelKey,
                    isVerified = verified && unresolvedChange == null,
                    canMarkCompared = !verified && unresolvedChange == null,
                )
            }
            .toList()
        return AppResult.Success(comparisons)
    }

    override suspend fun markCompared(
        peerAccountId: String,
        peerDeviceId: String,
        peerKeyVersion: Int,
        peerFingerprint: String,
        safetyNumber: String,
    ): AppResult<Boolean, MlsDeviceComparisonFailure> {
        val current = when (val result = compareWith(peerAccountId)) {
            is AppResult.Success -> result.data.firstOrNull { it.peerDeviceId == peerDeviceId }
            is AppResult.Failure -> return result
        } ?: return AppResult.Success(false)

        if (
            !current.canMarkCompared ||
            current.peerKeyVersion != peerKeyVersion ||
            current.peerFingerprint != peerFingerprint ||
            current.safetyNumber != safetyNumber
        ) {
            return AppResult.Success(false)
        }
        val pairRecord = current.safetyNumber.toPairRecord(
            accountId = peerAccountId,
            localDeviceId = current.localDeviceId,
            peerDeviceId = current.peerDeviceId,
        )
        if (keyHistory.checkpointFor(peerAccountId, pairRecord.deviceId) == null) return AppResult.Success(false)

        keyHistory.approve(
            accountId = peerAccountId,
            deviceId = pairRecord.deviceId,
            keyVersion = pairRecord.keyVersion,
            signingKeyFingerprint = pairRecord.signingKeyFingerprint,
        )
        return AppResult.Success(true)
    }

    private fun String.toPairRecord(accountId: String, localDeviceId: String, peerDeviceId: String) = DeviceKeyRecord(
        accountId = accountId,
        // The stable synthetic id makes the local leaf part of the verification scope too.
        deviceId = "mls-pair:$localDeviceId:$peerDeviceId:$this",
        keyVersion = 1,
        signingKeyFingerprint = "MLS-SAFETY:$this",
    )

    private fun DeviceDirectoryEntry.toCredential(accountId: String) = DeviceBindingPayload(
        accountId = accountId,
        deviceId = binding.deviceId,
        keyVersion = version,
        ciphersuite = ciphersuite,
        signingKeyFingerprint = binding.signingKeyFingerprint,
    )
}
