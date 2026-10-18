@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull

/**
 * What another screen asks of a chat that is, or is about to be, on screen (ADR 0029): the
 * contact info screen's "search in chat" hands the chat back to the user with its search open, and
 * the starred messages screen jumps the chat straight to the chosen starred message.
 * One request waits at a time, for the chat it names, and is taken once by that chat's view
 * model — whether the chat is under the asking screen or opened right after — and dropped when it
 * is older than [MAX_AGE], so a request no chat took never acts on a later visit.
 */
internal class ChatOpenIntents {

    private val pending = MutableStateFlow<ChatOpenIntent?>(null)

    fun requestSearch(conversationId: ConversationId, now: Instant) {
        pending.value = ChatOpenIntent.Search(conversationId, now)
    }

    fun requestJumpToMessage(conversationId: ConversationId, messageId: String, now: Instant) {
        pending.value = ChatOpenIntent.JumpToMessage(conversationId, messageId, now)
    }

    /** The request waiting for [conversationId], whenever one is made. */
    fun observe(conversationId: ConversationId): Flow<ChatOpenIntent> =
        pending.filterNotNull().filter { it.conversationId == conversationId }

    /** Takes [intent]: `true` when it was still waiting and is young enough to act on. */
    fun consume(intent: ChatOpenIntent, now: Instant): Boolean =
        pending.compareAndSet(intent, null) && now - intent.at <= MAX_AGE

    private companion object {
        val MAX_AGE: Duration = 15.seconds
    }
}

internal sealed interface ChatOpenIntent {
    val conversationId: ConversationId
    val at: Instant

    /** Open the chat's search. */
    data class Search(override val conversationId: ConversationId, override val at: Instant) : ChatOpenIntent

    /** Scroll to and highlight [messageId] in the chat timeline. */
    data class JumpToMessage(
        override val conversationId: ConversationId,
        val messageId: String,
        override val at: Instant,
    ) : ChatOpenIntent
}
