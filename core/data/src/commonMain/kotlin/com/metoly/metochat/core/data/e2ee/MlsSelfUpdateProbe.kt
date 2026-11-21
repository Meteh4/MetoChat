@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/** Read-only verification data for the debug-only two-device self-update probe. */
public data class MlsSelfUpdateProbeSnapshot(
    public val epoch: Long,
    public val acceptedUpdateCount: Long,
    /** SHA-256 of the MLS epoch authenticator; the raw shared value is never exported. */
    public val epochAuthenticatorFingerprint: String,
)

/**
 * Narrow test access to the existing owner-bound lifecycle. Android exposes this only through a
 * debug source-set Activity; production UI has no caller. The methods never return MLS key material.
 */
public interface MlsSelfUpdateProbe {
    /** Reads the committed epoch, accepted-update count, and one-way authenticator fingerprint. */
    public suspend fun snapshot(conversationId: String): MlsSelfUpdateProbeSnapshot?

    /** Runs the exact DS-receipt-gated self-update lifecycle, then reads its committed snapshot. */
    public suspend fun performSelfUpdate(conversationId: String): MlsSelfUpdateProbeSnapshot?

    /** Replays accepted DS Commit events for this device before reading its committed snapshot. */
    public suspend fun synchronizeAndSnapshot(conversationId: String): MlsSelfUpdateProbeSnapshot?
}
