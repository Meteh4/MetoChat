@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlin.time.Instant

/**
 * Transport for FIRST direct/group establishment only. Membership changes require an ordered
 * authenticated Commit path; neither a receipt nor this relay enables MLS application sends.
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
}
