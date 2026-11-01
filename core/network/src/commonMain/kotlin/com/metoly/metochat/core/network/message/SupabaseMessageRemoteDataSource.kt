@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message

import com.metoly.metochat.core.network.LegacyContentDisabledException
import com.metoly.metochat.core.network.SupabaseJson
import com.metoly.metochat.core.network.message.dto.EncryptedPollBallotDto
import com.metoly.metochat.core.network.message.dto.CreatePollRequestDto
import com.metoly.metochat.core.network.message.dto.LinkPreviewDto
import com.metoly.metochat.core.network.message.dto.MessageChangesDto
import com.metoly.metochat.core.network.message.dto.MessageCursorDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.SendEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendGroupEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendMessageRequestDto
import com.metoly.metochat.core.network.realtime.RealtimeTopics
import com.metoly.metochat.core.network.realtime.SharedRealtimeChannels
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal class SupabaseMessageRemoteDataSource(
    private val supabase: SupabaseClient,
    private val channels: SharedRealtimeChannels,
) : MessageRemoteDataSource {

    // The payloads this source decodes itself follow the client's JSON settings (R-DC-6).
    private val json = SupabaseJson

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

    /** Legacy search terms must never be serialized into a server request. MLS search is local. */
    override suspend fun searchMessages(
        conversationId: String,
        query: String,
        before: MessageCursorDto?,
        limit: Int,
    ): List<MessageDto> = throw LegacyContentDisabledException()

    override suspend fun sendMessage(conversationId: String, clientId: String, request: SendMessageRequestDto): MessageDto =
        throw LegacyContentDisabledException()

    override suspend fun sendEncryptedMessage(
        conversationId: String, clientId: String, request: SendEncryptedMessageRequestDto,
    ): MessageDto = throw LegacyContentDisabledException()

    override suspend fun sendGroupEncryptedMessage(
        conversationId: String, clientId: String, request: SendGroupEncryptedMessageRequestDto,
    ): MessageDto = throw LegacyContentDisabledException()

    override suspend fun fetchEncryptedMessages(
        conversationId: String,
        before: MessageCursorDto?,
        limit: Int,
    ): List<MessageDto> =
        supabase.postgrest
            .rpc(
                "get_encrypted_messages",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_before_created_at", before?.createdAt?.toString())
                    put("p_before_id", before?.id)
                    put("p_limit", limit)
                },
            )
            .decodeList<MessageDto>()

    override suspend fun fetchChanges(conversationId: String, since: Instant, limit: Int): MessageChangesDto {
        val response = supabase.postgrest
            .rpc(
                "get_message_changes",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_since", since.toString())
                    put("p_limit", limit)
                },
            )
            .decodeAs<JsonElement>()
        return json.decodeFromJsonElement(MessageChangesDto.serializer(), response)
    }

    override suspend fun editMessage(messageId: String, body: String?): MessageDto =
        throw LegacyContentDisabledException()

    override suspend fun editEncryptedMessage(
        messageId: String, ciphertext: String, nonce: String, senderKeyId: String,
    ): MessageDto = throw LegacyContentDisabledException()

    override suspend fun editGroupEncryptedMessage(
        messageId: String, ciphertext: String, nonce: String, senderKeyId: String, signature: String, epoch: Int,
    ): MessageDto = throw LegacyContentDisabledException()

    override suspend fun deleteMessageForEveryone(messageId: String): List<String> {
        val response = supabase.postgrest
            .rpc("delete_message_for_everyone", buildJsonObject { put("p_message_id", messageId) })
            .decodeAs<JsonElement>()
        return (response as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    }

    override suspend fun deleteMessagesForMe(messageIds: List<String>) {
        supabase.postgrest.rpc(
            "delete_messages_for_me",
            buildJsonObject { put("p_message_ids", JsonArray(messageIds.map { JsonPrimitive(it) })) },
        )
    }

    override suspend fun setReaction(messageId: String, emoji: String?): MessageDto =
        throw LegacyContentDisabledException()

    override suspend fun setStar(messageId: String, starred: Boolean) {
        supabase.postgrest.rpc(
            "set_message_star",
            buildJsonObject {
                put("p_message_id", messageId)
                put("p_starred", starred)
            },
        )
    }

    override suspend fun createPoll(conversationId: String, clientId: String, request: CreatePollRequestDto): MessageDto =
        throw LegacyContentDisabledException()

    override suspend fun votePoll(messageId: String, optionIds: List<String>) {
        throw LegacyContentDisabledException()
    }

    override suspend fun fetchEncryptedPollBallots(conversationId: String, messageIds: List<String>): List<EncryptedPollBallotDto> =
        supabase.postgrest.rpc("get_encrypted_poll_ballots", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_message_ids", json.encodeToJsonElement(ListSerializer(String.serializer()), messageIds))
        }).decodeList<EncryptedPollBallotDto>()

    override suspend fun setEncryptedPollBallot(
        messageId: String, ciphertext: String, nonce: String, senderKeyId: String,
        signature: String?, epoch: Int?,
    ) {
        throw LegacyContentDisabledException()
    }

    override suspend fun forwardMessage(sourceMessageId: String, targetConversationId: String, clientId: String): MessageDto =
        throw LegacyContentDisabledException()

    override suspend fun fetchStarredMessages(before: MessageCursorDto?, limit: Int): List<MessageDto> =
        supabase.postgrest
            .rpc(
                "get_starred_messages_page",
                buildJsonObject {
                    put("p_before_created_at", before?.createdAt?.toString())
                    put("p_before_id", before?.id)
                    put("p_limit", limit)
                },
            )
            .decodeList<MessageDto>()

    /** The old Edge unfurl endpoint receives raw URLs; the first-release client never calls it. */
    override suspend fun unfurlLink(url: String, conversationId: String?): LinkPreviewDto? =
        throw LegacyContentDisabledException()

    override suspend fun unfurlMessageLink(messageId: String): LinkPreviewDto? =
        throw LegacyContentDisabledException()

    override fun messageChanges(conversationId: String): Flow<Unit> = channels.signals(
        topic = RealtimeTopics.conversation(conversationId),
        event = RealtimeTopics.MESSAGES_CHANGED,
    )
}
