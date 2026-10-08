package com.metoly.metochat.core.network.message

import com.metoly.metochat.core.network.message.dto.MessageCursorDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.SendMessageRequestDto
import kotlinx.coroutines.flow.Flow

/** Message RPCs and change signals. Methods throw Supabase/Ktor exceptions; `core:data` maps them. */
public interface MessageRemoteDataSource {

    /** Up to [limit] messages older than [before] (or the newest ones), newest first. */
    public suspend fun fetchMessages(conversationId: String, before: MessageCursorDto?, limit: Int): List<MessageDto>

    /**
     * Stores the message (idempotent per [clientId]) and returns the stored row. Files referenced
     * by [request] must have been uploaded with [com.metoly.metochat.core.network.media.MediaRemoteDataSource].
     */
    public suspend fun sendMessage(conversationId: String, clientId: String, request: SendMessageRequestDto): MessageDto

    /**
     * Emits when a message is added to [conversationId], and after every (re)join of the
     * underlying Realtime channel. Conflated.
     */
    public fun messageChanges(conversationId: String): Flow<Unit>
}
