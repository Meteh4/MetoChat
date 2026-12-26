@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message

import com.metoly.metochat.core.network.message.dto.TypingEventDto
import kotlinx.coroutines.flow.Flow

/** Ephemeral typing events exchanged between the participants of a conversation (Broadcast). */
public interface TypingRemoteDataSource {

    /** Typing events of other participants while collected. */
    public fun typingEvents(conversationId: String): Flow<TypingEventDto>

    /**
     * Sends [event] to the other participants. Dropped unless [typingEvents] is being collected
     * for [conversationId] and the channel is joined. Never throws.
     */
    public suspend fun sendTypingEvent(conversationId: String, event: TypingEventDto)
}
