@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.data.local.instantOfEpochMicros
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.database.dao.OutboxDao
import com.metoly.metochat.core.database.entity.OutboxEntity
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.serializer

/** An unconfirmed message as stored in the outbox. */
internal data class OutboxRecord(val message: OutgoingMessage, val delivery: Delivery)

/**
 * Mirrors the unconfirmed messages into the `outbox` table, so they survive app restarts.
 *
 * The repository keeps the live state in memory (that keeps the send order exact and the UI
 * instant); every change that matters for resuming is written here, in order, by one coroutine.
 * Upload progress is not stored: an interrupted upload starts the file again.
 */
internal class OutboxWriter(
    private val outbox: OutboxDao,
    private val owner: LocalDataOwner,
    scope: CoroutineScope,
) {

    private sealed interface Operation {
        val userId: String

        data class Save(override val userId: String, val entity: OutboxEntity) : Operation

        data class Remove(override val userId: String, val clientId: String) : Operation
    }

    private val log = Logger.withTag("OutboxWriter")
    private val operations = Channel<Operation>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (operation in operations) {
                // Written for an account that is no longer the owner: its data is gone.
                if (owner.userId.value != operation.userId) continue
                suspendRunCatching {
                    when (operation) {
                        is Operation.Save -> outbox.upsert(operation.entity)
                        is Operation.Remove -> outbox.delete(operation.clientId)
                    }
                }.onFailure { log.e(it) { "Writing the outbox failed" } }
            }
        }
    }

    fun save(userId: String, record: OutboxRecord) {
        operations.trySend(Operation.Save(userId, record.toEntity()))
    }

    fun remove(userId: String, clientId: ClientMessageId) {
        operations.trySend(Operation.Remove(userId, clientId.value))
    }

    /** Every stored message, oldest first. */
    suspend fun readAll(): List<OutboxRecord> = outbox.all().mapNotNull { entity ->
        entity.toRecord() ?: run {
            log.w { "Dropping an outbox entry this version cannot read" }
            outbox.delete(entity.clientId)
            null
        }
    }
}

private fun OutboxRecord.toEntity(): OutboxEntity = OutboxEntity(
    clientId = message.clientId.value,
    conversationId = message.conversationId.value,
    createdAtMicros = message.createdAt.toEpochMicros(),
    contentJson = LocalJson.encodeToString(serializer<MessageContent>(), message.content),
    failureJson = (message.status as? OutgoingMessageStatus.Failed)?.let { LocalJson.encodeToString(serializer<MessageError>(), it.error) },
    deliveryJson = LocalJson.encodeToString(Delivery.serializer(), delivery),
)

private fun OutboxEntity.toRecord(): OutboxRecord? = runCatching {
    val failure = failureJson?.let { LocalJson.decodeFromString(serializer<MessageError>(), it) }
    val delivery = LocalJson.decodeFromString(Delivery.serializer(), deliveryJson)
    OutboxRecord(
        message = OutgoingMessage(
            clientId = ClientMessageId(clientId),
            conversationId = ConversationId(conversationId),
            content = LocalJson.decodeFromString(serializer<MessageContent>(), contentJson),
            createdAt = instantOfEpochMicros(createdAtMicros),
            status = failure?.let { OutgoingMessageStatus.Failed(it) } ?: OutgoingMessageStatus.Sending,
            // The mentions are part of the draft (ADR 0040), so an outbox row written before they
            // existed simply has none.
            mentions = (delivery.draft as? MessageDraft.Text)?.mentions.orEmpty(),
        ),
        delivery = delivery,
    )
}.getOrNull()
