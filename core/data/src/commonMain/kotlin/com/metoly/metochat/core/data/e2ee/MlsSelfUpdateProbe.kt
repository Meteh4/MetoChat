@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/** Read-only verification data for the debug-only two-device self-update probe. */
public data class MlsSelfUpdateProbeSnapshot(
    public val epoch: Long,
    public val acceptedUpdateCount: Long,
    /** SHA-256 of the MLS epoch authenticator; the raw shared value is never exported. */
    public val epochAuthenticatorFingerprint: String,
)

/** Payload-free status for a debug probe snapshot; refusal codes contain no identifiers. */
public sealed interface MlsSelfUpdateProbeResult {
    public data class Ready(public val snapshot: MlsSelfUpdateProbeSnapshot) : MlsSelfUpdateProbeResult
    public data class Refused(public val code: String) : MlsSelfUpdateProbeResult
}

/**
 * Narrow test access to the existing owner-bound lifecycle. Android exposes this only through a
 * debug source-set Activity; production UI has no caller. The methods never return MLS key material.
 */
public interface MlsSelfUpdateProbe {
    /** Reads the committed epoch, accepted-update count, and one-way authenticator fingerprint. */
    public suspend fun snapshot(conversationId: String): MlsSelfUpdateProbeSnapshot?

    /** Same read with a fixed, payload-free refusal code for debug diagnostics. */
    public suspend fun inspectSnapshot(conversationId: String): MlsSelfUpdateProbeResult

    /** Runs the exact DS-receipt-gated self-update lifecycle, then reads its committed snapshot. */
    public suspend fun performSelfUpdate(conversationId: String): MlsSelfUpdateProbeSnapshot?

    /** Replays accepted DS Commit events for this device before reading its committed snapshot. */
    public suspend fun synchronizeAndSnapshot(conversationId: String): MlsSelfUpdateProbeSnapshot?

    /**
     * Explicit debug-test hook that invokes the ordinary outgoing lifecycle to register/provision
     * this installation and initialize its conversation when eligible. It never activates a
     * pending device; owner approval remains a separate requirement.
     */
    public suspend fun prepareConversation(conversationId: String): Boolean

    /**
     * Debug-only test escape hatch for a disposable installation whose local MLS credential no
     * longer matches its directory row. Generates a fresh installation id; it never exports keys.
     * The old server row must be retired separately before the new row is activated.
     */
    public suspend fun rotateTestInstallationIdentity(): Boolean
}
