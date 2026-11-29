@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.e2ee.MlsAtomicCommitWriteRefusal
import com.metoly.metochat.core.data.e2ee.MlsAtomicCommitWriteResult
import com.metoly.metochat.core.data.e2ee.MlsAtomicOutboxWriter
import com.metoly.metochat.core.data.e2ee.MlsPreparedOutboxWrite
import com.metoly.metochat.core.data.e2ee.OutboxOpen
import com.metoly.metochat.core.data.e2ee.OutboxPayloadProtector
import com.metoly.metochat.core.data.e2ee.OutboxStoredPayload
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
import kotlinx.coroutines.CancellationException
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
 * instant); every ordinary change that matters for resuming is written here, in order, by one
 * coroutine. The MLS atomic-send path uses the transaction-aware methods below instead of this
 * queue so its prepared sealed entity joins the group-state transaction. Upload progress is not
 * stored: an interrupted upload starts the file again.
 */
internal class OutboxWriter(
    private val outbox: OutboxDao,
    private val owner: LocalDataOwner,
    private val protector: OutboxPayloadProtector,
    scope: CoroutineScope,
) : MlsAtomicOutboxWriter {

    private sealed interface Operation {
        val userId: String

        /** The owner generation the work was queued under (P01-027); a mismatch means the store it was written for no longer exists. */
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
            val delivery: Delivery,
        ) : Operation
    }

    private val log = Logger.withTag("OutboxWriter")
    private val operations = Channel<Operation>(Channel.UNLIMITED)
    /** Shared by ordinary queue writes and the MLS state-plus-outbox transaction admission. */
    private val atomicWriteMutex = Mutex()

    init {
        scope.launch {
            for (operation in operations) {
                // Written for an account that is no longer the owner, or for a store that has since been erased (P01-027): its data is gone either way.
                if (owner.userId.value != operation.userId || owner.generation.value != operation.generation) {
                    if (operation is Operation.SaveConfirmed) operation.confirmed.complete(false)
                    continue
                }
                val result = suspendRunCatching {
                    atomicWriteMutex.withLock {
                        // Ownership may have changed while this operation waited for the mutex.
                        if (owner.userId.value != operation.userId || owner.generation.value != operation.generation) {
                            return@withLock false
                        }
                        when (operation) {
                            is Operation.Save -> persist(operation.userId, operation.record)
                            is Operation.SaveConfirmed -> persist(operation.userId, operation.record)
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

    /** Wait for the same ordered writer to commit the recipient binding before any E2EE RPC. */
    suspend fun saveDurably(userId: String, record: OutboxRecord): Boolean {
        val confirmed = CompletableDeferred<Boolean>()
        operations.send(Operation.SaveConfirmed(userId, owner.generation.value, record, confirmed))
        return confirmed.await()
    }

    /**
     * Prepares the encrypted entity for the MLS state-plus-outbox transaction without inserting it.
     *
     * The owner and generation are captured with the sealed entity. The coordinator checks them
     * again when it inserts the entity inside its already-open [LocalTransactions.write], so an
     * erase or account handoff cannot write an old payload into a new owner namespace.
     */
    override suspend fun <T> withPreparedAtomicCommit(
        record: OutboxRecord,
        block: suspend (MlsPreparedOutboxWrite) -> T,
    ): T? = atomicWriteMutex.withLock {
        val userId = owner.userId.value ?: return@withLock null
        val generation = owner.generation.value
        // Carry the exact inspected row into the outer transaction. A different writer may change
        // it while this instance seals the candidate, so the insert/update must compare it again.
        val expected = outbox.get(record.message.clientId.value)
        if (!preservesStoredMlsEnvelope(userId, record.message.conversationId.value, record.delivery, expected)) return@withLock null
        val entity = try {
            record.toEntity(userId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock null
        }
        block(MlsPreparedOutboxWrite(ownerId = userId, generation = generation, entity = entity, expectedEntity = expected))
    }

    /**
     * Inserts a prepared sealed entity into the caller's transaction. This method deliberately does
     * not call [LocalTransactions.write] or enqueue an asynchronous operation: the MLS coordinator
     * holds [atomicWriteMutex], owns the outer transaction, and turns a refusal into rollback of
     * the state write too.
     */
    override suspend fun writePreparedWithinTransaction(
        prepared: MlsPreparedOutboxWrite,
    ): MlsAtomicCommitWriteResult {
        if (owner.userId.value != prepared.ownerId || owner.generation.value != prepared.generation) {
            return MlsAtomicCommitWriteResult.Refused(
                MlsAtomicCommitWriteRefusal.OwnerChanged,
            )
        }
        return try {
            if (replaceObserved(prepared.entity, prepared.expectedEntity)) {
                MlsAtomicCommitWriteResult.Applied
            } else {
                MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.ConstraintViolation)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsAtomicCommitWriteResult.Refused(
                MlsAtomicCommitWriteRefusal.Unavailable,
            )
        }
    }

    fun remove(userId: String, conversationId: ConversationId, clientId: ClientMessageId, delivery: Delivery) {
        operations.trySend(Operation.Remove(userId, owner.generation.value, clientId.value, conversationId.value, delivery))
    }

    /** Raw presence is conservative: an unreadable row may still contain a durable ciphertext. */
    suspend fun contains(clientId: ClientMessageId): Boolean = outbox.get(clientId.value) != null

    /** Every readable stored message, oldest first. Unreadable rows remain stored but are omitted. */
    suspend fun readAll(): List<OutboxRecord> {
        val records = mutableListOf<OutboxRecord>()
        for (entity in outbox.all()) read(entity)?.let(records::add)
        return records
    }

    /**
     * Sealed **before** it is durable (P01-016). A payload the vault refuses to seal is not written at all — a `SaveConfirmed` then answers `false`, which is the
     * barrier the direct-encryption path waits on before any RPC, so a message is never sent with an outbox row that does not exist.
     */
    private suspend fun persist(userId: String, record: OutboxRecord) {
        val expected = outbox.get(record.message.clientId.value)
        check(preservesStoredMlsEnvelope(userId, record.message.conversationId.value, record.delivery, expected)) { "Refusing to replace an existing MLS outbox envelope" }
        check(replaceObserved(record.toEntity(userId), expected)) { "The outbox row changed before the save" }
    }

    /** Refuse a different observed MLS envelope and compare the observed row again at deletion. */
    private suspend fun removeObserved(operation: Operation.Remove) {
        val expected = outbox.get(operation.clientId) ?: return
        check(expected.conversationId == operation.conversationId) { "Refusing to remove a different outbox conversation" }
        check(preservesStoredMlsEnvelope(operation.userId, operation.conversationId, operation.delivery, expected, removing = true)) {
            "Refusing to remove an unreadable or different MLS outbox envelope"
        }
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

    /**
     * Refuses an unreadable row or a changed MLS envelope. The SQL comparison binds this check to
     * the observed row, but cannot detect ABA, deletion/reinsertion of an identical row, old clients
     * or writes that bypass the conditional DAO methods.
     */
    private suspend fun preservesStoredMlsEnvelope(
        userId: String,
        conversationId: String,
        delivery: Delivery,
        existing: OutboxEntity?,
        removing: Boolean = false,
    ): Boolean {
        if (existing == null) return true
        val deliveryJson = when (val opened = protector.open(userId, existing.clientId, existing.contentJson)) {
            is OutboxOpen.Sealed -> opened.payload.deliveryJson
            OutboxOpen.Legacy -> existing.deliveryJson
            is OutboxOpen.Refused -> return false
        }
        val storedDelivery = try {
            LocalJson.decodeFromString(Delivery.serializer(), deliveryJson)
        } catch (_: Exception) {
            return false
        }
        val stored = storedDelivery.mlsEnvelope ?: return !removing || delivery.mlsEnvelope == null
        if (existing.conversationId != conversationId) return false
        val incoming = delivery.mlsEnvelope ?: return false
        val group = incoming.copyGroupId()
        val message = incoming.copySerializedMessage()
        val aad = incoming.copyAuthenticatedData()
        val state = incoming.copySerializedGroupState()
        val digest = incoming.copySerializedMessageDigest()
        return try {
            stored.matches(
                expectedGroupId = group,
                expectedEpoch = incoming.epoch,
                expectedMessage = message,
                expectedAuthenticatedData = aad,
                expectedTransport = incoming.transport,
                expectedSerializedGroupState = state,
                expectedClientMessageId = incoming.clientMessageId,
                expectedMessageDigest = digest,
            )
        } finally {
            group.fill(0)
            message.fill(0)
            aad.fill(0)
            state.fill(0)
            digest.fill(0)
        }
    }

    private suspend fun read(entity: OutboxEntity): OutboxRecord? {
        val userId = owner.userId.value ?: return null
        return when (val opened = protector.open(userId, entity.clientId, entity.contentJson)) {
            is OutboxOpen.Sealed -> opened.payload.toRecord(entity)
                ?: run {
                    log.w { "Keeping an outbox entry this version cannot decode" }
                    null
                }
            OutboxOpen.Legacy -> entity.toRecord() ?: run {
                // The snapshot may be stale, and failure to decode is not permission to delete.
                log.w { "Keeping a legacy outbox entry this version cannot read" }
                null
            }
            is OutboxOpen.Refused -> {
                // A locked vault is not a reason to lose a pending message: the row stays and a later launch resumes it.
                log.w { "An outbox entry could not be opened (${opened.state}): ${entity.clientId}" }
                null
            }
        }
    }

    private suspend fun OutboxStoredPayload.toRecord(entity: OutboxEntity): OutboxRecord? {
        val failure = failureJson?.let { runCatching { LocalJson.decodeFromString(serializer<MessageError>(), it) }.getOrNull() }
        val delivery = runCatching { LocalJson.decodeFromString(Delivery.serializer(), deliveryJson) }.getOrNull() ?: return null
        val content = runCatching { LocalJson.decodeFromString(serializer<MessageContent>(), contentJson) }.getOrNull() ?: return null
        return OutboxRecord(
            message = OutgoingMessage(
                clientId = ClientMessageId(entity.clientId),
                conversationId = ConversationId(entity.conversationId),
                content = content,
                createdAt = instantOfEpochMicros(entity.createdAtMicros),
                status = failure?.let { OutgoingMessageStatus.Failed(it) } ?: OutgoingMessageStatus.Sending,
                mentions = (delivery.draft as? MessageDraft.Text)?.mentions.orEmpty(),
            ),
            delivery = delivery,
        )
    }

    /** Seals the row, or refuses: a `null` here means the entry was not written anywhere. */
    private suspend fun OutboxRecord.toEntity(userId: String): OutboxEntity {
        val payload = OutboxStoredPayload(
            contentJson = LocalJson.encodeToString(serializer<MessageContent>(), message.content),
            deliveryJson = LocalJson.encodeToString(Delivery.serializer(), delivery),
            failureJson = (message.status as? OutgoingMessageStatus.Failed)?.let {
                LocalJson.encodeToString(serializer<MessageError>(), it.error)
            },
        )
        val sealed = protector.seal(userId, message.clientId.value, payload)
        check(sealed != null) { "The outbox payload could not be sealed (${protector.lastState})" }
        return OutboxEntity(
            clientId = message.clientId.value,
            conversationId = message.conversationId.value,
            createdAtMicros = message.createdAt.toEpochMicros(),
            contentJson = sealed,
            failureJson = null,
            deliveryJson = "",
        )
    }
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
