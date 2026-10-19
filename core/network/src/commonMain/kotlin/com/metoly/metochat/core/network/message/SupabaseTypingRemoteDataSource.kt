@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.network.message.dto.TypingEventDto
import com.metoly.metochat.core.network.realtime.RealtimeTopics
import com.metoly.metochat.core.network.realtime.SharedRealtimeChannels
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.json.Json

internal class SupabaseTypingRemoteDataSource(
    private val channels: SharedRealtimeChannels,
) : TypingRemoteDataSource {

    private val log = Logger.withTag("TypingRemoteDataSource")
    private val json = Json { ignoreUnknownKeys = true }

    override fun typingEvents(conversationId: String): Flow<TypingEventDto> =
        channels.broadcasts(RealtimeTopics.conversation(conversationId), RealtimeTopics.TYPING).mapNotNull { payload ->
            try {
                json.decodeFromJsonElement(TypingEventDto.serializer(), payload)
            } catch (error: IllegalArgumentException) {
                // SerializationException is an IllegalArgumentException.
                log.w(error) { "Dropped a malformed typing event" }
                null
            }
        }

    override suspend fun sendTypingEvent(conversationId: String, event: TypingEventDto) {
        channels.broadcastIfJoined(
            topic = RealtimeTopics.conversation(conversationId),
            event = RealtimeTopics.TYPING,
            payload = json.encodeToJsonElement(TypingEventDto.serializer(), event),
        )
    }
}
