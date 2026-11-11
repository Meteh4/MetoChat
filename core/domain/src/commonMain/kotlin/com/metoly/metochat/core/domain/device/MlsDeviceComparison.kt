@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.domain.device

import com.metoly.metochat.core.common.AppResult
import kotlinx.serialization.Serializable

/** One pairwise comparison between this installation's MLS credential and a peer device's credential. */
@Serializable
public data class MlsDeviceComparison(
    public val localDeviceId: String,
    public val localKeyVersion: Int,
    public val localFingerprint: String,
    public val peerDeviceId: String,
    public val peerKeyVersion: Int,
    public val peerFingerprint: String,
    /** Identical on both devices when they compare this same credential pair. */
    public val safetyNumber: String,
)

/** Reads only active peer credentials that the server's conversation-participant RLS policy permits this account to see. */
public interface MlsDeviceComparisonRepository {
    public suspend fun compareWith(peerAccountId: String): AppResult<List<MlsDeviceComparison>, String>
}

/** Domain entry point for the chat's MLS comparison section. */
public class GetMlsDeviceComparisonsUseCase(
    private val repository: MlsDeviceComparisonRepository,
) {
    public suspend operator fun invoke(peerAccountId: String): AppResult<List<MlsDeviceComparison>, String> =
        repository.compareWith(peerAccountId)
}
