@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlinx.serialization.Serializable

/** Private creation state in the owner's native SQLCipher database. It is intentionally NOT a
 * Room outbox: a group name must not leave this vault before an MLS application send passes
 * the owner-bound signed-tree/live-relay guard. This is not identity verification. */
@Serializable
internal data class MlsGroupTitleIntent(
    val conversationId: String,
    val clientId: String,
    val memberIds: List<String>,
    val title: String,
) {
    // Avoid logging a name from a caught exception, test failure or state dump.
    override fun toString(): String = "MlsGroupTitleIntent(conversationId=$conversationId, pending=true)"
}

/** Implemented by the SAME native handle as Welcome and MLS application outbox. */
internal interface MlsNativeGroupTitleStore {
    suspend fun reserveGroupTitle(
        ownerId: String, conversationId: String, clientId: String,
        memberIds: List<String>, title: String,
    ): MlsGroupTitleIntent

    /** Compatibility with the original single-intent reader. New product callers must enumerate
     * all pending groups, rather than dropping a different group's encrypted title on restart. */
    suspend fun pendingGroupTitle(ownerId: String): MlsGroupTitleIntent?

    /** A bounded, validated snapshot of all pending native title intents for this owner. */
    suspend fun pendingGroupTitles(ownerId: String): List<MlsGroupTitleIntent>

    /** The native vault must prove the old title's exact ACK and historical NON-admin role
     * before atomically reserving a different client ID. Never rewrite or delete its outbox. */
    suspend fun renewRejectedGroupTitle(
        ownerId: String, conversationId: String, rejectedClientId: String, newClientId: String,
    ): MlsGroupTitleIntent

    /** Return true ONLY if the committed, ACKed own sealed history contains the exact reserved
     * title and client ID. A Kotlin success response alone must never discard a pending intent. */
    suspend fun completeGroupTitle(ownerId: String, conversationId: String): Boolean
}
