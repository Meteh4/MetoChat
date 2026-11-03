@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlin.time.Instant

/**
 * Transport for FIRST direct/group establishment only. Membership changes require an ordered
 * authenticated Commit path. Publishing or acknowledging a Welcome never enables application
 * sends; activation additionally requires every target's receipt and the exact original roster.
 */
public interface MlsInitialWelcomeRemoteDataSource {
    /** Consume a KeyPackage, bound to the sender installation and conversation. */
    public suspend fun claimInitialPackage(
        senderDeviceId: String,
        conversationId: String,
        bootstrapId: String,
        recipientUserId: String,
        recipientDeviceId: String,
        expectedRevision: Long,
        expectedSignatureKey: String,
    ): MlsClaimedKeyPackageDto

    /** Claim the COMPLETE canonical non-sender device set in one transaction. No sequential
     * fallback: a missing last recipient rolls back all previous single-use claims. */
    public suspend fun claimInitialPackages(
        senderDeviceId: String, conversationId: String, bootstrapId: String,
        targets: List<MlsWireRecipientDto>,
    ): List<MlsClaimedKeyPackageDto>

    /** Persist EXACT, already committed native Welcome bytes. Never manufacture one in Kotlin. */
    public suspend fun publish(prepared: MlsPreparedWelcomeDto): MlsInitialWelcomeDto

    /** Confirm an unknown publication result without creating/reusing a second Welcome. */
    public suspend fun confirm(conversationId: String, bootstrapId: String): MlsInitialWelcomeDto?

    /** Exact recipient installation only. Absence is not proof that the group is enabled. */
    public suspend fun fetch(conversationId: String, recipientDeviceId: String): MlsReceivedWelcomeDto?

    /** Cold-start, keyset-paginated invitation inbox for this installation (including receipts). */
    public suspend fun fetchInbox(
        recipientDeviceId: String,
        beforeCreatedAt: Instant? = null,
        beforeConversationId: String? = null,
        limit: Int = 50,
    ): List<MlsReceivedWelcomeDto>

    /** Routing receipt only; call AFTER a verified native join is durably stored and re-opened. */
    public suspend fun acknowledge(conversationId: String, bootstrapId: String, recipientDeviceId: String): Boolean

    /** Restore a stranded named group's initial membership counter ONLY if the authenticated
     * original sender, unchanged initial Welcome and live roster satisfy server recovery guards.
     * Neither a recipient ACK nor an MLS session is created by this call. Not for direct chats. */
    public suspend fun repairInitialGroupRevision(
        conversationId: String, bootstrapId: String, senderDeviceId: String,
    ): Boolean

    /** Only the original enrolled sender may enable the relay; SQL requires every exact
     * recipient installation's receipt and an unchanged membership/directory snapshot. This
     * does NOT attest the cryptographic correctness of the native group or unlock verification. */
    public suspend fun activate(conversationId: String, bootstrapId: String, senderDeviceId: String): Boolean
}
