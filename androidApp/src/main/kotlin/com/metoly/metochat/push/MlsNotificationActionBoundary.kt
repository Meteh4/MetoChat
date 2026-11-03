@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

/** A PendingIntent is not authentication. It may outlive this notification, change owner or
 * inherit updated extras. Only the matching active MLS thread and published session may act. */
internal class MlsNotificationActionBoundary(
    val ownerId: String,
    val conversationId: String,
    val messageId: String,
    val deliveryOrder: Long,
) {
    fun matches(thread: ConversationThread?, currentOwnerId: String?): Boolean =
        ownerId.isNotBlank() && messageId.isNotBlank() && deliveryOrder > 0 &&
            currentOwnerId == ownerId && thread?.isMls == true &&
            thread.conversationId == conversationId && thread.mlsOwnerId == ownerId &&
            thread.lastMessageId == messageId && thread.deliveryOrder == deliveryOrder
}
