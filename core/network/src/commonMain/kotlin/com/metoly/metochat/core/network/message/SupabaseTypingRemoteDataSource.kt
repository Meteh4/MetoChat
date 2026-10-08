package com.metoly.metochat.core.network.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.network.message.dto.TypingEventDto
import com.metoly.metochat.core.network.realtime.RealtimeTopics
import com.metoly.metochat.core.network.realtime.SharedRealtimeChannels
import io.github.jan.supabase.realtime.broadcast.BroadcastPayload
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

internal class SupabaseTypingRemoteDataSource(
    private val channels: SharedRealtimeChannels,
) : TypingRemoteDataSource {

    private val log = Logger.withTag("TypingRemoteDataSource")
    private val json = Json { ignoreUnknownKeys = true }

    override fun typingEvents(conversationId: String): Flow<TypingEventDto> =
        channels.observe<TypingEventDto>(RealtimeTopics.conversation(conversationId)) { channel ->
            launch {
                channel.broadcastFlow(RealtimeTopics.TYPING).collect { broadcast ->
                    val payload = (broadcast.payload as? BroadcastPayload.Json)?.value ?: return@collect
                    val event = try {
                        json.decodeFromJsonElement(TypingEventDto.serializer(), payload)
                    } catch (error: IllegalArgumentException) {
                        // SerializationException is an IllegalArgumentException.
                        log.w(error) { "Dropped a malformed typing event" }
                        return@collect
                    }
                    send(event)
                }
            }
        }

    override suspend fun sendTypingEvent(conversationId: String, event: TypingEventDto) {
        channels.broadcastIfJoined(
            channelId = RealtimeTopics.conversation(conversationId),
            event = RealtimeTopics.TYPING,
            payload = json.encodeToJsonElement(TypingEventDto.serializer(), event),
        )
    }
}
