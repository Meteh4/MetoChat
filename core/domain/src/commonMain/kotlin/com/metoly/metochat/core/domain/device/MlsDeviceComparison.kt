@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.domain.device

import com.metoly.metochat.core.common.AppResult
import kotlinx.serialization.Serializable

/** Safe, actionable reasons why the MLS comparison data could not be loaded or recorded. */
@Serializable
public enum class MlsDeviceComparisonFailure {
    NotSignedIn,
    InvalidPeer,
    CurrentDeviceUnavailable,
    LocalDirectoryUnavailable,
    LocalCredentialUnavailable,
    PeerDirectoryUnavailable,
    ComparisonChanged,
    Unexpected,
}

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
    /** Stable key from the shared MLS assurance presenter; the UI resolves it through localized resources. */
    public val assuranceLabelKey: String,
    /** True only after a person explicitly marked this exact local/peer MLS credential pair as compared. */
    public val isVerified: Boolean,
    /** First-contact or unchanged, unverified pairs may be explicitly marked compared. */
    public val canMarkCompared: Boolean,
)

/** Reads active peer credentials that the server's conversation-participant RLS policy permits this account to see. */
public interface MlsDeviceComparisonRepository {
    public suspend fun compareWith(peerAccountId: String): AppResult<List<MlsDeviceComparison>, MlsDeviceComparisonFailure>

    /** Attests to a comparison only if the exact active MLS pair and number still match what the UI showed. */
    public suspend fun markCompared(
        peerAccountId: String,
        peerDeviceId: String,
        peerKeyVersion: Int,
        peerFingerprint: String,
        safetyNumber: String,
    ): AppResult<Boolean, MlsDeviceComparisonFailure>
}

/** Domain entry point for the chat's MLS comparison section. */
public class GetMlsDeviceComparisonsUseCase(
    private val repository: MlsDeviceComparisonRepository,
) {
    public suspend operator fun invoke(peerAccountId: String): AppResult<List<MlsDeviceComparison>, MlsDeviceComparisonFailure> =
        repository.compareWith(peerAccountId)
}

/** Records the person's explicit comparison of one exact, freshly re-read MLS credential pair. */
public class MarkMlsDeviceComparedUseCase(
    private val repository: MlsDeviceComparisonRepository,
) {
    public suspend operator fun invoke(
        peerAccountId: String,
        peerDeviceId: String,
        peerKeyVersion: Int,
        peerFingerprint: String,
        safetyNumber: String,
    ): AppResult<Boolean, MlsDeviceComparisonFailure> = repository.markCompared(
        peerAccountId = peerAccountId,
        peerDeviceId = peerDeviceId,
        peerKeyVersion = peerKeyVersion,
        peerFingerprint = peerFingerprint,
        safetyNumber = safetyNumber,
    )
}
