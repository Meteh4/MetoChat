@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.LocalFile
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.merge

/**
 * What another screen asks of a chat that is, or is about to be, on screen (ADR 0029). The
 * contact info screen's "search in chat" hands the chat back to the user with its search open, and
 * the starred messages screen jumps the chat straight to the chosen starred message.
 * One request waits at a time for the chat it names, and is taken once by that chat's view
 * model whether the chat is under the asking screen or opened right after. It is dropped when it
 * is older than [MAX_AGE], so a request no chat took never acts on a later visit.
 */
internal class ChatOpenIntents {

    private val pending = MutableStateFlow<ChatOpenIntent?>(null)
    private val sharePending = MutableStateFlow<ChatOpenIntent.Share?>(null)
    private val acknowledged = MutableStateFlow<String?>(null)
    private val completedShare = MutableStateFlow<Set<String>>(emptySet())
    val delivered: kotlinx.coroutines.flow.StateFlow<String?> = acknowledged
    val completed: kotlinx.coroutines.flow.StateFlow<Set<String>> = completedShare

    fun requestSearch(conversationId: ConversationId, now: Instant) {
        pending.value = ChatOpenIntent.Search(conversationId, now)
    }

    fun requestJumpToMessage(conversationId: ConversationId, messageId: String, now: Instant) {
        pending.value = ChatOpenIntent.JumpToMessage(conversationId, messageId, now)
    }

    fun requestShare(id: String, conversationId: ConversationId, text: String, media: List<LocalFile>, audio: List<LocalFile>, documents: List<LocalFile>, now: Instant = Clock.System.now()) {
        sharePending.value = ChatOpenIntent.Share(id, conversationId, text, media, audio, documents, now)
    }

    /** Share has no wall-clock expiry: slow draft restore must not silently discard it. */
    fun cancelShare(id: String) {
        val request = sharePending.value
        if (request?.id == id) sharePending.compareAndSet(request, null)
    }

    fun acknowledgeShare(intent: ChatOpenIntent.Share) {
        if (sharePending.compareAndSet(intent, null)) acknowledged.value = intent.id
    }

    fun completeShare(id: String) { completedShare.value = completedShare.value + id }
    fun acknowledgeCompletion(id: String) { completedShare.value = completedShare.value - id }

    /** The request waiting for [conversationId], whenever one is made. */
    fun observe(conversationId: ConversationId): Flow<ChatOpenIntent> =
        merge(pending.filterNotNull(), sharePending.filterNotNull())
            .filter { it.conversationId == conversationId }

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

    /** Stage an external share; never send without the user's confirmation. */
    data class Share(
        val id: String,
        override val conversationId: ConversationId,
        val text: String,
        val media: List<LocalFile>,
        val audio: List<LocalFile>,
        val documents: List<LocalFile>,
        override val at: Instant,
    ) : ChatOpenIntent

    /** Open the chat's search. */
    data class Search(override val conversationId: ConversationId, override val at: Instant) : ChatOpenIntent

    /** Scroll to and highlight [messageId] in the chat timeline. */
    data class JumpToMessage(
        override val conversationId: ConversationId,
        val messageId: String,
        override val at: Instant,
    ) : ChatOpenIntent
}
