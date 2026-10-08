package com.metoly.metochat.core.network.message

import com.metoly.metochat.core.network.message.dto.MessageCursorDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.realtime.RealtimeTopics
import com.metoly.metochat.core.network.realtime.SharedRealtimeChannels
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class SupabaseMessageRemoteDataSource(
    private val supabase: SupabaseClient,
    private val channels: SharedRealtimeChannels,
) : MessageRemoteDataSource {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetchMessages(conversationId: String, before: MessageCursorDto?, limit: Int): List<MessageDto> =
        supabase.postgrest
            .rpc(
                "get_messages",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_before_created_at", before?.createdAt?.toString())
                    put("p_before_id", before?.id)
                    put("p_limit", limit)
                },
            )
            .decodeList<MessageDto>()

    override suspend fun sendMessage(conversationId: String, clientId: String, body: String): MessageDto {
        val response = supabase.postgrest
            .rpc(
                "send_message",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_client_id", clientId)
                    put("p_body", body)
                },
            )
            .decodeAs<JsonElement>()
        // A function returning a row type is answered with an object; tolerate a one-element array.
        val row = (response as? JsonArray)?.firstOrNull() ?: response
        check(row !is JsonNull) { "send_message returned no row" }
        return json.decodeFromJsonElement(MessageDto.serializer(), row)
    }

    override fun messageChanges(conversationId: String): Flow<Unit> = channels.signals(
        channelId = RealtimeTopics.conversation(conversationId),
        event = RealtimeTopics.MESSAGES_CHANGED,
    )
}
