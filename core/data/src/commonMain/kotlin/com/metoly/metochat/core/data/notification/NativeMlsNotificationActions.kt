@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.data.conversation.toConversationError
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.message.repository.MlsReadBoundary
import com.metoly.metochat.core.domain.notification.MlsNotificationActions
import com.metoly.metochat.core.domain.notification.MlsReadCommitListener
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.CancellationException

/** The native-only notification action boundary. Its injectable operations are wired to the
 * same MLS sender and protected receiver as the chat screen; no legacy send/read RPC is used. */
internal class NativeMlsNotificationActions(
    private val owner: LocalDataOwner,
    private val enqueueMls: suspend (ConversationId, UserId, String) -> EmptyResult<MessageError>,
    private val nativeBoundary: suspend (String, String, String, Long) -> MlsReadBoundary,
    private val markMlsRemote: suspend (String, String) -> Long,
    private val readCommitted: MlsReadCommitListener? = null,
) : MlsNotificationActions {
    private val log = Logger.withTag("MlsNotificationActions")

    override suspend fun queueReply(
        conversationId: ConversationId, ownerId: UserId, text: String,
    ): EmptyResult<MessageError> {
        if (owner.userId.value != ownerId.value) return AppResult.Failure(MessageError.SessionExpired)
        return try {
            val queued = enqueueMls(conversationId, ownerId, text)
            if (owner.userId.value != ownerId.value) AppResult.Failure(MessageError.SessionExpired)
            else queued
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AppResult.Failure(MessageError.EncryptionFailed)
        }
    }

    override suspend fun markRead(
        conversationId: ConversationId, messageId: MessageId,
        ownerId: UserId, deliveryOrder: Long,
    ): EmptyResult<ConversationError> {
        if (owner.userId.value != ownerId.value) return AppResult.Failure(ConversationError.SessionExpired)
        if (deliveryOrder <= 0) return AppResult.Failure(ConversationError.EncryptionUnavailable)
        return try {
            val boundary = nativeBoundary(conversationId.value, messageId.value, ownerId.value,
                deliveryOrder)
            if (boundary !is MlsReadBoundary.Ready || boundary.messageId != messageId ||
                boundary.deliveryOrder != deliveryOrder
            ) return AppResult.Failure(ConversationError.EncryptionUnavailable)
            if (owner.userId.value != ownerId.value) return AppResult.Failure(ConversationError.SessionExpired)
            val confirmed = markMlsRemote(conversationId.value, boundary.messageId.value)
            if (owner.userId.value != ownerId.value) return AppResult.Failure(ConversationError.SessionExpired)
            if (confirmed != boundary.deliveryOrder) return AppResult.Failure(ConversationError.EncryptionUnavailable)
            // A confirmed exact order is the only permission to durably suppress delayed FCM alerts.
            try {
                readCommitted?.onReadCommitted(ownerId.value, conversationId.value, confirmed)
            } catch (_: Exception) {
                log.w { "Updating the MLS notification after a committed read failed" }
            }
            AppResult.Success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppResult.Failure(error.toConversationError())
        }
    }
}
