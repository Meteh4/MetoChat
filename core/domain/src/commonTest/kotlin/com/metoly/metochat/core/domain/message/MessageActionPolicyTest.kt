@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.usecase.SetMessageReactionUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest

class MessageActionPolicyTest {

    private val me = UserId("me")
    private val sentAt = Instant.parse("2026-10-09T12:00:00Z")

    private fun message(content: MessageContent = MessageContent.Text("Hi"), sender: UserId = me) = Message(
        id = MessageId("id"),
        clientId = ClientMessageId("client"),
        conversationId = ConversationId("conversation"),
        senderId = sender,
        content = content,
        sentAt = sentAt,
    )

    @Test
    fun onlyTheSenderEditsAndOnlyWithinTheWindow() {
        assertTrue(MessageActionPolicy.canEdit(message(), me, sentAt + 14.minutes))
        assertFalse(MessageActionPolicy.canEdit(message(), me, sentAt + MessageActionPolicy.EDIT_WINDOW))
        assertFalse(MessageActionPolicy.canEdit(message(sender = UserId("jane")), me, sentAt))
    }

    @Test
    fun locationsAndDeletedMessagesCannotBeEdited() {
        assertFalse(MessageActionPolicy.canEdit(message(MessageContent.Location(GeoPoint(41.0, 36.0))), me, sentAt))
        assertFalse(MessageActionPolicy.canEdit(message(MessageContent.Deleted), me, sentAt))
    }

    @Test
    fun deletingForEveryoneHasALongerWindow() {
        assertTrue(MessageActionPolicy.canDeleteForEveryone(message(), me, sentAt + 47.hours))
        assertFalse(MessageActionPolicy.canDeleteForEveryone(message(), me, sentAt + 48.hours))
        assertFalse(MessageActionPolicy.canDeleteForEveryone(message(sender = UserId("jane")), me, sentAt))
    }

    @Test
    fun deletedMessagesOfferNothingButDeletingForMe() {
        val deleted = message(MessageContent.Deleted)
        assertFalse(MessageActionPolicy.canReply(deleted))
        assertFalse(MessageActionPolicy.canReact(deleted))
        assertFalse(MessageActionPolicy.canDeleteForEveryone(deleted, me, sentAt))
        assertNull(MessageActionPolicy.copyableText(deleted))
    }

    @Test
    fun groupMembershipEventsCannotBeActedOnAsMessages() {
        val event = message(
            MessageContent.System(
                GroupMembershipEvent(
                    kind = GroupMembershipEvent.Kind.MemberAdded,
                    actorName = "Alex",
                    memberName = "Sana",
                ),
            ),
        )

        assertFalse(MessageActionPolicy.canReply(event))
        assertFalse(MessageActionPolicy.canReact(event))
        assertFalse(MessageActionPolicy.canEdit(event, me, sentAt))
        assertFalse(MessageActionPolicy.canDeleteForEveryone(event, me, sentAt))
        assertNull(MessageActionPolicy.copyableText(event))
    }

    @Test
    fun copyTakesTheTextOrCaption() {
        assertEquals("Hi", MessageActionPolicy.copyableText(message()))
        assertEquals("Hi", MessageActionPolicy.editableText(message()))
    }

    @Test
    fun forwardingMirrorsActiveCheck() {
        assertTrue(MessageActionPolicy.canForward(message()))
        assertTrue(MessageActionPolicy.canForward(message(MessageContent.Location(GeoPoint(41.0, 36.0)))))
        assertFalse(MessageActionPolicy.canForward(message(MessageContent.Deleted)))
        assertFalse(
            MessageActionPolicy.canForward(
                message(
                    MessageContent.System(
                        GroupMembershipEvent(
                            kind = GroupMembershipEvent.Kind.MemberAdded,
                            actorName = "Alex",
                            memberName = "Sana",
                        ),
                    ),
                ),
            ),
        )
    }

    @Test
    fun reactionValidationEnforcesSingleEmojiGraphemeAndCodePointBounds() {
        val skinTonedFamily = "👨🏽‍👩🏾‍👧🏽‍👦🏾"
        // Four supplementary bases + four supplementary modifiers + three ZWJs.
        assertEquals(19, skinTonedFamily.length)
        assertEquals(11, MessageActionPolicy.codePointCount(skinTonedFamily))
        assertTrue(MessageActionPolicy.isValidReactionEmoji(skinTonedFamily))
        assertTrue(MessageActionPolicy.isValidReactionEmoji("🇹🇷"))
        assertTrue(MessageActionPolicy.isValidReactionEmoji("🏴󠁧󠁢󠁥󠁮󠁧󠁿"))
        assertTrue(MessageActionPolicy.isValidReactionEmoji("1️⃣"))
        assertTrue(MessageActionPolicy.isValidReactionEmoji("❤️"))

        // Bare BMP heart upgrades cleanly to RGI Variation Selector-16 form.
        assertEquals("❤️", MessageActionPolicy.canonicalizeReactionEmoji("❤"))

        // Multi-emoji strings, half-flags, plain words, and whitespace are rejected.
        assertFalse(MessageActionPolicy.isValidReactionEmoji(""))
        assertFalse(MessageActionPolicy.isValidReactionEmoji("🔥🔥"))
        assertFalse(MessageActionPolicy.isValidReactionEmoji("🇹🇷🇦🇿"))
        assertFalse(MessageActionPolicy.isValidReactionEmoji("🇹"))
        assertFalse(MessageActionPolicy.isValidReactionEmoji("lol"))
        assertFalse(MessageActionPolicy.isValidReactionEmoji("👍 👎"))
        assertFalse(MessageActionPolicy.isValidReactionEmoji("👍\n"))
        assertFalse(MessageActionPolicy.isValidReactionEmoji("🔥".repeat(17)))

        assertEquals(listOf("🇹🇷", "🇦🇿"), MessageActionPolicy.splitEmojiGraphemes("🇹🇷🇦🇿"))
        assertEquals(listOf("❤️", "🔥"), MessageActionPolicy.splitEmojiGraphemes("❤🔥"))
    }

    @Test
    fun quickReactionsSurfaceAnActiveCustomEmojiWithoutGrowingPastSixSlots() {
        assertEquals(MessageActionPolicy.QUICK_REACTIONS, MessageActionPolicy.quickReactionsFor(null))
        assertEquals(MessageActionPolicy.QUICK_REACTIONS, MessageActionPolicy.quickReactionsFor("😂"))
        assertEquals(MessageActionPolicy.QUICK_REACTIONS, MessageActionPolicy.quickReactionsFor("❤"))

        val withCustom = MessageActionPolicy.quickReactionsFor("🔥")
        assertEquals(listOf("👍", "❤️", "😂", "😮", "😢", "🔥"), withCustom)
    }

    @Test
    fun recentReactionsKeepNewestFirstDeduplicateCanonicalizeAndCapLength() {
        val initial = listOf("👍", "🎉", "🔥")
        val afterFire = MessageActionPolicy.recordRecentReaction(initial, "🔥")
        assertEquals(listOf("🔥", "👍", "🎉"), afterFire)
        assertEquals(listOf("❤️", "🔥", "👍", "🎉"), MessageActionPolicy.recordRecentReaction(afterFire, "❤"))

        val thirtySmileys = (0 until 30).map { EmojiGraphemeParser.fromCodePoints(listOf(0x1F600 + it)) }
        val updated = MessageActionPolicy.recordRecentReaction(thirtySmileys, "🚀")
        assertEquals(MessageActionPolicy.MAX_RECENT_REACTIONS, updated.size)
        assertEquals("🚀", updated.first())
    }

    @Test
    fun setMessageReactionUseCaseCanonicalizesAndRejectsMultiEmojiBeforeCallingRepository() = runTest {
        var recorded: Pair<MessageId, String?>? = null
        val useCase = SetMessageReactionUseCase(
            repository = object : StubMessageRepository() {
                override suspend fun setReaction(messageId: MessageId, emoji: String?): EmptyResult<MessageError> {
                    recorded = messageId to emoji
                    return AppResult.Success(Unit)
                }
            },
        )

        assertEquals(
            AppResult.Failure(MessageError.TooLong(MessageActionPolicy.MAX_REACTION_CODE_POINTS)),
            useCase(MessageId("m1"), "🔥".repeat(17)),
        )
        assertEquals(
            AppResult.Failure(MessageError.ActionNotAllowed),
            useCase(MessageId("m1"), "🔥🔥"),
        )
        assertEquals(
            AppResult.Failure(MessageError.ActionNotAllowed),
            useCase(MessageId("m1"), "🔥 🎉"),
        )
        assertNull(recorded)

        assertEquals(AppResult.Success(Unit), useCase(MessageId("m1"), "  ❤  "))
        assertEquals(MessageId("m1") to "❤️", recorded)

        assertEquals(AppResult.Success(Unit), useCase(MessageId("m1"), "   "))
        assertEquals(MessageId("m1") to null, recorded)
    }

    private open class StubMessageRepository : MessageRepository {
        override fun observeMessages(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>> =
            emptyFlow()
        override suspend fun loadOlderMessages(conversationId: ConversationId): EmptyResult<MessageError> =
            AppResult.Success(Unit)
        override fun sendMessage(conversationId: ConversationId, draft: MessageDraft, replyTo: ReplyPreview?) = true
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
        override suspend fun storedMessage(messageId: MessageId): Message? = null
        override suspend fun forwardMessage(
            sourceMessageId: MessageId,
            targetConversationId: ConversationId,
        ): EmptyResult<MessageError> = AppResult.Success(Unit)
        override suspend fun loadStarredMessages(before: MessageCursor?): AppResult<List<Message>, MessageError> =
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
}
