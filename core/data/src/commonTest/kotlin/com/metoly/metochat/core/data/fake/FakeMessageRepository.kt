@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.DirectMessageParticipants
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.GroupEpochAccess
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.paging.SearchPage
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * A [MessageRepository] that can only read: tests of background push work set [stored], [timeline]
 * and [peerKeys] and must never be able to send, edit or delete a message by accident.
 */
internal class FakeMessageRepository : MessageRepository {

    var stored: Message? = null
    var timeline: Flow<AppResult<MessageTimeline, MessageError>> = emptyFlow()
    var peerKeys: List<String> = emptyList()
    var peerKeyUntrusted: Boolean = false
    var participants: DirectMessageParticipants? = null
    /**
     * The P03-047 leaf answer for a group epoch, plus how many opens the use case actually attempted.
     * A pre-join row must be answered without an attempt, so the counter is part of the assertion.
     */
    var epochAccess: GroupEpochAccess = GroupEpochAccess.Unknown
    var groupOpenedContent: SealedContent.Opened.Content? = null
    var groupOpenAttempts: Int = 0
        private set

    var observeCalls: Int = 0
        private set

    override fun observeMessages(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>> {
        observeCalls++
        return timeline
    }

    override suspend fun storedMessage(messageId: MessageId): Message? = stored?.takeIf { it.id == messageId }

    override suspend fun e2eePeerKeys(conversationId: ConversationId): List<String> = peerKeys

    override suspend fun pinnedPeerKeyForOpening(conversationId: ConversationId): String? = peerKeys.firstOrNull()

    override suspend fun isPeerKeyUntrusted(conversationId: ConversationId): Boolean = peerKeyUntrusted

    override suspend fun directMessageParticipants(conversationId: ConversationId): DirectMessageParticipants? = participants

    override suspend fun groupEpochAccess(conversationId: ConversationId, epoch: Long): GroupEpochAccess = epochAccess

    override suspend fun openGroupMessage(message: Message): SealedContent.Opened.Content? {
        groupOpenAttempts++
        return groupOpenedContent
    }

    override suspend fun loadOlderMessages(conversationId: ConversationId): EmptyResult<MessageError> =
        AppResult.Success(Unit)

    override fun sendMessage(conversationId: ConversationId, draft: MessageDraft, replyTo: ReplyPreview?) = Unit

    override fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId) = Unit

    override fun discardMessage(conversationId: ConversationId, clientId: ClientMessageId) = Unit

    override suspend fun editMessage(messageId: MessageId, text: String?): EmptyResult<MessageError> =
        AppResult.Success(Unit)

    override suspend fun deleteMessageForEveryone(messageId: MessageId): EmptyResult<MessageError> =
        AppResult.Success(Unit)

    override suspend fun deleteMessagesForMe(messageIds: List<MessageId>): EmptyResult<MessageError> =
        AppResult.Success(Unit)

    override suspend fun setReaction(messageId: MessageId, emoji: String?): EmptyResult<MessageError> =
        AppResult.Success(Unit)

    override suspend fun setStarred(messageId: MessageId, starred: Boolean): EmptyResult<MessageError> =
        AppResult.Success(Unit)

    override suspend fun voteOnPoll(
        conversationId: ConversationId,
        messageId: MessageId,
        optionIds: List<String>,
    ): EmptyResult<MessageError> = AppResult.Success(Unit)

    override suspend fun forwardMessage(
        sourceMessageId: MessageId,
        targetConversationId: ConversationId,
    ): EmptyResult<MessageError> = AppResult.Success(Unit)

    override suspend fun loadStarredMessages(before: Instant?): AppResult<List<Message>, MessageError> =
        error("Unused")

    override suspend fun searchMessages(
        conversationId: ConversationId,
        query: String,
        after: MessageCursor?,
    ): AppResult<SearchPage<Message, MessageCursor>, MessageError> = error("Unused")

    override suspend fun unfurlLink(
        url: String,
        conversationId: ConversationId?,
    ): AppResult<LinkPreview?, MessageError> = error("Unused")
}
