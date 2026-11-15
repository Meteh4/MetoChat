@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message

import com.metoly.metochat.core.network.SupabaseCredentials
import com.metoly.metochat.core.network.SupabaseJson
import com.metoly.metochat.core.network.message.dto.ConfirmMlsMessageRequestDto
import com.metoly.metochat.core.network.message.dto.EncryptedPollBallotDto
import com.metoly.metochat.core.network.message.dto.CreatePollRequestDto
import com.metoly.metochat.core.network.message.dto.LinkPreviewDto
import com.metoly.metochat.core.network.message.dto.MessageChangesDto
import com.metoly.metochat.core.network.message.dto.MessageCursorDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MlsMessageConfirmationDto
import com.metoly.metochat.core.network.message.dto.NewAttachmentDto
import com.metoly.metochat.core.network.message.dto.NewLocationDto
import com.metoly.metochat.core.network.message.dto.SendEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendGroupEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendMlsMessageRequestDto
import com.metoly.metochat.core.network.message.dto.UnfurlLinkResponseDto
import com.metoly.metochat.core.network.realtime.RealtimeTopics
import com.metoly.metochat.core.network.realtime.SharedRealtimeChannels
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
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

    override suspend fun searchMessages(
        conversationId: String,
        query: String,
        before: MessageCursorDto?,
        limit: Int,
    ): List<MessageDto> =
        supabase.postgrest
            .rpc(
                "search_messages",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_query", query)
                    put("p_before_created_at", before?.createdAt?.toString())
                    put("p_before_id", before?.id)
                    put("p_limit", limit)
                },
            )
            .decodeList<MessageDto>()

    override suspend fun sendMessage(conversationId: String, clientId: String, request: SendMessageRequestDto): MessageDto {
        val response = supabase.postgrest
            .rpc(
                "send_message",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_client_id", clientId)
                    put("p_kind", request.kind)
                    put("p_body", request.body)
                    put("p_attachments", json.encodeToJsonElement(ListSerializer(NewAttachmentDto.serializer()), request.attachments))
                    put(
                        "p_location",
                        request.location?.let { json.encodeToJsonElement(NewLocationDto.serializer(), it) } ?: JsonNull,
                    )
                    put("p_reply_to_id", request.replyToId)
                    put(
                        "p_mentions",
                        json.encodeToJsonElement(ListSerializer(String.serializer()), request.mentions),
                    )
                    put("p_suppress_link_preview", request.suppressLinkPreview)
                },
            )
            .decodeAs<JsonElement>()
        return singleRow(response, "send_message")
    }

    override suspend fun sendEncryptedMessage(
        conversationId: String,
        clientId: String,
        request: SendEncryptedMessageRequestDto,
    ): MessageDto {
        val response = supabase.postgrest
            .rpc(
                "send_encrypted_message",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_client_id", clientId)
                    put("p_ciphertext", request.ciphertext)
                    put("p_nonce", request.nonce)
                    put("p_sender_key_id", request.senderKeyId)
                    put("p_kind", request.kind)
                    put("p_reply_to_id", request.replyToId)
                },
            )
            .decodeAs<JsonElement>()
        return singleRow(response, "send_encrypted_message")
    }

    override suspend fun sendGroupEncryptedMessage(
        conversationId: String,
        clientId: String,
        request: SendGroupEncryptedMessageRequestDto,
    ): MessageDto {
        val response = supabase.postgrest
            .rpc(
                "send_group_encrypted_message",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_client_id", clientId)
                    put("p_ciphertext", request.ciphertext)
                    put("p_nonce", request.nonce)
                    put("p_sender_key_id", request.senderKeyId)
                    put("p_signature", request.signature)
                    put("p_epoch", request.epoch)
                    put("p_kind", request.kind)
                    put("p_reply_to_id", request.replyToId)
                },
            )
            .decodeAs<JsonElement>()
        return singleRow(response, "send_group_encrypted_message")
    }

    override suspend fun sendMlsMessage(
        conversationId: String,
        clientId: String,
        request: SendMlsMessageRequestDto,
    ): MessageDto {
        val response = supabase.postgrest
            .rpc(
                "send_mls_message",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_client_id", clientId)
                    put("p_mls_transport", request.transport)
                    put("p_mls_group_id", request.groupId)
                    put("p_mls_epoch", request.epoch)
                    put("p_mls_message_digest", request.messageDigest)
                    put("p_kind", request.kind)
                    put("p_reply_to_id", request.replyToId)
                },
            )
            .decodeAs<JsonElement>()
        return singleRow(response, "send_mls_message")
    }

    override suspend fun commitMlsMessage(
        conversationId: String,
        clientId: String,
        request: ConfirmMlsMessageRequestDto,
    ): MlsMessageConfirmationDto {
        val response = supabase.postgrest
            .rpc(
                "commit_mls_message",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_client_id", clientId)
                    put("p_mls_transport", request.transport)
                    put("p_mls_group_id", request.groupId)
                    put("p_mls_epoch", request.epoch)
                    put("p_mls_message_digest", request.messageDigest)
                },
            )
            .decodeAs<JsonElement>()
        return confirmationRow(response, "commit_mls_message")
            ?: error("commit_mls_message returned no row")
    }

    override suspend fun confirmMlsMessage(
        conversationId: String,
        clientId: String,
        request: ConfirmMlsMessageRequestDto,
    ): MlsMessageConfirmationDto? {
        val response = supabase.postgrest
            .rpc(
                "confirm_mls_message",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_client_id", clientId)
                    put("p_mls_transport", request.transport)
                    put("p_mls_group_id", request.groupId)
                    put("p_mls_epoch", request.epoch)
                    put("p_mls_message_digest", request.messageDigest)
                },
            )
            .decodeAs<JsonElement>()
        return confirmationRow(response, "confirm_mls_message")
    }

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

    override suspend fun editMessage(messageId: String, body: String?): MessageDto {
        val response = supabase.postgrest
            .rpc(
                "edit_message",
                buildJsonObject {
                    put("p_message_id", messageId)
                    put("p_body", body)
                },
            )
            .decodeAs<JsonElement>()
        return singleRow(response, "edit_message")
    }

    override suspend fun editEncryptedMessage(
        messageId: String,
        ciphertext: String,
        nonce: String,
        senderKeyId: String,
    ): MessageDto {
        val response = supabase.postgrest
            .rpc(
                "edit_encrypted_message",
                buildJsonObject {
                    put("p_message_id", messageId)
                    put("p_ciphertext", ciphertext)
                    put("p_nonce", nonce)
                    put("p_sender_key_id", senderKeyId)
                },
            )
            .decodeAs<JsonElement>()
        return singleRow(response, "edit_encrypted_message")
    }

    override suspend fun editGroupEncryptedMessage(
        messageId: String,
        ciphertext: String,
        nonce: String,
        senderKeyId: String,
        signature: String,
        epoch: Int,
    ): MessageDto {
        val response = supabase.postgrest
            .rpc(
                "edit_group_encrypted_message",
                buildJsonObject {
                    put("p_message_id", messageId)
                    put("p_ciphertext", ciphertext)
                    put("p_nonce", nonce)
                    put("p_sender_key_id", senderKeyId)
                    put("p_signature", signature)
                    put("p_epoch", epoch)
                },
            )
            .decodeAs<JsonElement>()
        return singleRow(response, "edit_group_encrypted_message")
    }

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

    override suspend fun setReaction(messageId: String, emoji: String?): MessageDto {
        val response = supabase.postgrest
            .rpc(
                "set_message_reaction",
                buildJsonObject {
                    put("p_message_id", messageId)
                    put("p_emoji", emoji)
                },
            )
            .decodeAs<JsonElement>()
        return singleRow(response, "set_message_reaction")
    }

    override suspend fun setStar(messageId: String, starred: Boolean) {
        supabase.postgrest.rpc(
            "set_message_star",
            buildJsonObject {
                put("p_message_id", messageId)
                put("p_starred", starred)
            },
        )
    }

    override suspend fun createPoll(conversationId: String, clientId: String, request: CreatePollRequestDto): MessageDto {
        val response = supabase.postgrest
            .rpc(
                "create_poll",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_client_id", clientId)
                    put("p_question", request.question)
                    put("p_options", json.encodeToJsonElement(ListSerializer(String.serializer()), request.options))
                    put("p_multiple", request.multiple)
                    put("p_reply_to_id", request.replyToId)
                },
            )
            .decodeAs<JsonElement>()
        return singleRow(response, "create_poll")
    }

    override suspend fun votePoll(messageId: String, optionIds: List<String>) {
        supabase.postgrest.rpc(
            "vote_poll",
            buildJsonObject {
                put("p_message_id", messageId)
                put("p_option_ids", json.encodeToJsonElement(ListSerializer(String.serializer()), optionIds))
            },
        )
    }

    override suspend fun fetchEncryptedPollBallots(conversationId: String, messageIds: List<String>): List<EncryptedPollBallotDto> =
        supabase.postgrest.rpc("get_encrypted_poll_ballots", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_message_ids", json.encodeToJsonElement(ListSerializer(String.serializer()), messageIds))
        }).decodeList<EncryptedPollBallotDto>()

    override suspend fun setEncryptedPollBallot(
        messageId: String,
        ciphertext: String,
        nonce: String,
        senderKeyId: String,
        signature: String?,
        epoch: Int?,
    ) {
        supabase.postgrest.rpc("set_encrypted_poll_ballot", buildJsonObject {
            put("p_message_id", messageId)
            put("p_ciphertext", ciphertext)
            put("p_nonce", nonce)
            put("p_sender_key_id", senderKeyId)
            // Explicit nulls: the server tells a group ballot (both present) from a direct one
            // (both absent) by these two, and refuses the mismatch.
            put("p_signature", signature)
            put("p_epoch", epoch)
        })
    }

    override suspend fun forwardMessage(sourceMessageId: String, targetConversationId: String, clientId: String): MessageDto {
        val response = supabase.postgrest
            .rpc(
                "forward_message",
                buildJsonObject {
                    put("p_source_message_id", sourceMessageId)
                    put("p_target_conversation_id", targetConversationId)
                    put("p_client_id", clientId)
                },
            )
            .decodeAs<JsonElement>()
        return singleRow(response, "forward_message")
    }

    override suspend fun fetchStarredMessages(beforeCreatedAt: String?, limit: Int): List<MessageDto> =
        supabase.postgrest
            .rpc(
                "get_starred_messages",
                buildJsonObject {
                    put("p_before", beforeCreatedAt)
                    put("p_limit", limit)
                },
            )
            .decodeList<MessageDto>()

    override suspend fun unfurlLink(url: String, conversationId: String?): LinkPreviewDto? =
        invokeUnfurlFunction(
            buildJsonObject {
                put("url", url)
                if (conversationId != null) put("conversation_id", conversationId)
            }.toString(),
        )

    override suspend fun unfurlMessageLink(messageId: String): LinkPreviewDto? =
        invokeUnfurlFunction(
            buildJsonObject {
                put("message_id", messageId)
            }.toString(),
        )

    private suspend fun invokeUnfurlFunction(payloadJson: String): LinkPreviewDto? {
        val token = supabase.auth.currentAccessTokenOrNull() ?: return null
        val baseUrl = SupabaseCredentials.url.trimEnd('/')
        if (baseUrl.isEmpty()) return null
        val response = supabase.httpClient.post("$baseUrl/functions/v1/$UNFURL_LINK_FUNCTION") {
            header(HttpHeaders.Authorization, "Bearer $token")
            header(API_KEY_HEADER, SupabaseCredentials.publishableKey)
            contentType(ContentType.Application.Json)
            setBody(payloadJson)
        }
        if (!response.status.isSuccess()) return null
        val body = response.bodyAsText().trim()
        if (body.isEmpty()) return null
        return json.decodeFromString(UnfurlLinkResponseDto.serializer(), body).linkPreview
    }

    /** `setof` functions are answered with an array; tolerates a single object too. */
    private fun singleRow(response: JsonElement, function: String): MessageDto {
        val row = (response as? JsonArray)?.firstOrNull() ?: response
        check(row !is JsonNull) { "$function returned no row" }
        return json.decodeFromJsonElement(MessageDto.serializer(), row)
    }

    /** The confirmation RPC is `setof`: an empty array is a safe unknown-delivery result. */
    private fun confirmationRow(response: JsonElement, function: String): MlsMessageConfirmationDto? {
        val row = (response as? JsonArray)?.firstOrNull()
            ?: response.takeUnless { it is JsonArray || it is JsonNull }
            ?: return null
        return runCatching {
            json.decodeFromJsonElement(MlsMessageConfirmationDto.serializer(), row)
        }.getOrElse { error ->
            throw IllegalStateException("$function returned an invalid confirmation row", error)
        }
    }

    override fun messageChanges(conversationId: String): Flow<Unit> = channels.signals(
        topic = RealtimeTopics.conversation(conversationId),
        event = RealtimeTopics.MESSAGES_CHANGED,
    )

    private companion object {
        const val UNFURL_LINK_FUNCTION = "unfurl-link"
        const val API_KEY_HEADER = "apikey"
    }
}
