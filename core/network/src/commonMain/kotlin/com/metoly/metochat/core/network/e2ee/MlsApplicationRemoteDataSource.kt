@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlin.time.Instant

/**
 * MLS application-message relay ONLY. It cannot bootstrap a group, verify an MLS wire, manage
 * native ratchets or permit plaintext fallback. An enabled answer without a native store must
 * STOP sending. Recipients must authenticate the wire using locally pinned device identities.
 */
public interface MlsApplicationRemoteDataSource {
    /** Null = no activated session row; never interpret a failed request as null. */
    public suspend fun state(conversationId: String): MlsConversationStateDto?

    /** Retries use EXACT persisted bytes and identifiers; a changed wire is refused by SQL. */
    public suspend fun send(prepared: MlsPreparedWireDto): MlsApplicationMessageDto

    /** Owner-scoped confirmation of a lost send response without producing another wire. */
    public suspend fun confirm(conversationId: String, clientId: String): MlsApplicationMessageDto?

    /** Opaque newest-first history feed; the native receiver must authenticate every wire. */
    public suspend fun fetch(
        conversationId: String,
        beforeCreatedAt: Instant? = null,
        beforeId: String? = null,
        limit: Int = 50,
    ): List<MlsApplicationMessageDto>

    /** Strictly increasing committed send order for offline ratchet catch-up. Null begins at
     * the participant's join time. Do not cursor on transaction-start time or random UUID. */
    public suspend fun fetchAfter(
        conversationId: String,
        afterDeliveryOrder: Long? = null,
        limit: Int = 50,
    ): List<MlsApplicationMessageDto>
}
