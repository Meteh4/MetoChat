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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer

/** An unconfirmed message as stored in the outbox. */
@Serializable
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

        /** The owner generation the work was queued under; a mismatch means the store it was written for no longer exists. */
        val generation: Long

        class Save(override val userId: String, override val generation: Long, val record: OutboxRecord) : Operation

        class SaveConfirmed(
            override val userId: String,
            override val generation: Long,
            val record: OutboxRecord,
            val confirmed: CompletableDeferred<Boolean>,
        ) : Operation

        class Remove(
            override val userId: String,
            override val generation: Long,
            val clientId: String,
            val conversationId: String,
        ) : Operation
    }

    private val log = Logger.withTag("OutboxWriter")
    private val operations = Channel<Operation>(Channel.UNLIMITED)
    private val writeMutex = Mutex()

    init {
        scope.launch {
            for (operation in operations) {
                // Written for an account that is no longer the owner, or for a store that has since been erased: its data is gone either way.
                if (owner.userId.value != operation.userId || owner.generation.value != operation.generation) {
                    if (operation is Operation.SaveConfirmed) operation.confirmed.complete(false)
                    continue
                }
                val result = suspendRunCatching {
                    writeMutex.withLock {
                        // Ownership may have changed while this operation waited for the mutex.
                        if (owner.userId.value != operation.userId || owner.generation.value != operation.generation) {
                            return@withLock false
                        }
                        when (operation) {
                            is Operation.Save -> persist(operation.record)
                            is Operation.SaveConfirmed -> persist(operation.record)
                            is Operation.Remove -> removeObserved(operation)
                        }
                        true
                    }
                }.onFailure { log.e(it) { "Writing the outbox failed" } }
                if (operation is Operation.SaveConfirmed) operation.confirmed.complete(result.getOrDefault(false))
            }
        }
    }

    fun save(userId: String, record: OutboxRecord) {
        operations.trySend(Operation.Save(userId, owner.generation.value, record))
    }

    /** Waits until the ordered writer has committed the record. */
    suspend fun saveDurably(userId: String, record: OutboxRecord): Boolean {
        val confirmed = CompletableDeferred<Boolean>()
        operations.send(Operation.SaveConfirmed(userId, owner.generation.value, record, confirmed))
        return confirmed.await()
    }

    fun remove(userId: String, conversationId: ConversationId, clientId: ClientMessageId) {
        operations.trySend(Operation.Remove(userId, owner.generation.value, clientId.value, conversationId.value))
    }

    suspend fun contains(clientId: ClientMessageId): Boolean = outbox.get(clientId.value) != null

    /** Every readable stored message, oldest first. Unreadable rows remain stored but are omitted. */
    suspend fun readAll(): List<OutboxRecord> {
        val records = mutableListOf<OutboxRecord>()
        for (entity in outbox.all()) {
            entity.toRecord()?.let(records::add) ?: log.w { "Keeping an outbox entry this version cannot read" }
        }
        return records
    }

    private suspend fun persist(record: OutboxRecord) {
        val expected = outbox.get(record.message.clientId.value)
        check(replaceObserved(record.toEntity(), expected)) { "The outbox row changed before the save" }
    }

    private suspend fun removeObserved(operation: Operation.Remove) {
        val expected = outbox.get(operation.clientId) ?: return
        check(expected.conversationId == operation.conversationId) { "Refusing to remove a different outbox conversation" }
        check(outbox.deleteIfUnchanged(
            clientId = expected.clientId,
            conversationId = expected.conversationId,
            createdAtMicros = expected.createdAtMicros,
            contentJson = expected.contentJson,
            failureJson = expected.failureJson,
            deliveryJson = expected.deliveryJson,
        ) == 1) { "The outbox row changed before removal" }
    }

    /** The row read for validation must still match at the atomic SQL mutation point. */
    private suspend fun replaceObserved(replacement: OutboxEntity, expected: OutboxEntity?): Boolean {
        if (expected == null) return outbox.insertIfAbsent(replacement) >= 0L
        if (replacement.clientId != expected.clientId) return false
        return outbox.replaceIfUnchanged(
            clientId = replacement.clientId,
            conversationId = replacement.conversationId,
            createdAtMicros = replacement.createdAtMicros,
            contentJson = replacement.contentJson,
            failureJson = replacement.failureJson,
            deliveryJson = replacement.deliveryJson,
            expectedConversationId = expected.conversationId,
            expectedCreatedAtMicros = expected.createdAtMicros,
            expectedContentJson = expected.contentJson,
            expectedFailureJson = expected.failureJson,
            expectedDeliveryJson = expected.deliveryJson,
        ) == 1
    }

    private fun OutboxRecord.toEntity(): OutboxEntity = OutboxEntity(
        clientId = message.clientId.value,
        conversationId = message.conversationId.value,
        createdAtMicros = message.createdAt.toEpochMicros(),
        contentJson = LocalJson.encodeToString(serializer<MessageContent>(), message.content),
        failureJson = (message.status as? OutgoingMessageStatus.Failed)?.let {
            LocalJson.encodeToString(serializer<MessageError>(), it.error)
        },
        deliveryJson = LocalJson.encodeToString(Delivery.serializer(), delivery),
    )
}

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
