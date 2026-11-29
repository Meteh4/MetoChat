@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.e2ee.MlsAtomicCommitWriteResult
import com.metoly.metochat.core.data.e2ee.MlsAtomicCommitWriteRefusal
import com.metoly.metochat.core.data.e2ee.OutboxOpen
import com.metoly.metochat.core.data.e2ee.OutboxPayloadProtector
import com.metoly.metochat.core.data.e2ee.ProtectedRecordStore
import com.metoly.metochat.core.data.e2ee.RecordTestVault
import com.metoly.metochat.core.data.e2ee.VaultForTest
import com.metoly.metochat.core.data.e2ee.WrappingKeyVault
import com.metoly.metochat.core.data.fake.FakeOutboxDao
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.data.local.LocalOwnerState
import com.metoly.metochat.core.database.entity.OutboxEntity
import com.metoly.metochat.core.database.dao.OutboxDao
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.serialization.decodeFromString
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * P01-027: queued local work carries the owner generation it was written under, and work from a store that has since been erased is rejected.
 *
 * A user-id comparison cannot carry this: A → sign out → A again publishes the same id while the database, the vault and the files are new, so a queued operation
 * captured before the erase would still match. The generation is what changes at that moment.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OutboxWriterTest {

    @Test
    fun workQueuedUnderTheCurrentGenerationRuns() = runTest {
        val outbox = FakeOutboxDao()
        outbox.rows.value = mapOf(CLIENT_ID to readableLegacyRow())
        val owner = TestOwner()
        // An eager drain: the writer's loop is running before the work is queued, so "it ran" is not a question about the scheduler.
        val writer = OutboxWriter(outbox, owner, protector(), CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID), nonMlsDelivery())
        advanceUntilIdle()

        assertTrue(outbox.rows.value.isEmpty(), "work queued by the current owner did not run: ${outbox.rows.value.keys}")
    }

    @Test
    fun workQueuedBeforeAnEraseIsRejectedEvenForTheSameAccount() = runTest {
        val outbox = FakeOutboxDao()
        outbox.rows.value = mapOf(CLIENT_ID to readableLegacyRow())
        val owner = TestOwner()
        val writer = OutboxWriter(outbox, owner, protector(), backgroundScope)
        runCurrent()

        // Queued while the store belongs to generation 0, then the store is erased and rebuilt for the same account. Its id is unchanged; its data is not.
        writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID), nonMlsDelivery())
        owner.advanceGeneration()
        advanceUntilIdle()

        assertEquals(
            setOf(CLIENT_ID),
            outbox.rows.value.keys,
            "a queued operation from a store that was erased wrote into the new one",
        )
    }

    @Test
    fun ownershipChangesWhileMutexIsHeldRejectQueuedConfirmedSaves() = runTest {
        for (generationChange in listOf(true, false)) {
            val outbox = FakeOutboxDao()
            val original = readableLegacyRow()
            outbox.rows.value = mapOf(CLIENT_ID to original)
            val ownerId = MutableStateFlow<String?>(OWNER)
            val owner = TestOwner(ownerId)
            val writer = OutboxWriter(outbox, owner, protector(), backgroundScope)
            runCurrent()
            var pending: Deferred<Boolean>? = null
            writer.withPreparedAtomicCommit(mlsRecord()) {
                pending = async { writer.saveDurably(OWNER, mlsRecord()) }
                runCurrent() // The worker passed its first check and is waiting for this mutex.
                if (generationChange) owner.advanceGeneration() else ownerId.value = "other-user"
            }
            runCurrent()
            assertEquals(false, assertNotNull(pending).await())
            assertEquals(original, outbox.rows.value[CLIENT_ID])
        }
    }

    @Test
    fun generationChangeWhileMutexIsHeldRejectsQueuedSave() = runTest {
        val outbox = FakeOutboxDao()
        val original = readableLegacyRow()
        outbox.rows.value = mapOf(CLIENT_ID to original)
        val owner = TestOwner()
        val writer = OutboxWriter(outbox, owner, protector(), backgroundScope)
        runCurrent()
        writer.withPreparedAtomicCommit(mlsRecord()) {
            writer.save(OWNER, mlsRecord())
            runCurrent() // The worker passed its first check and is waiting for this mutex.
            owner.advanceGeneration()
        }
        runCurrent()
        assertEquals(original, outbox.rows.value[CLIENT_ID])
    }

    @Test
    fun ownershipChangesWhileMutexIsHeldRejectQueuedRemovals() = runTest {
        for (generationChange in listOf(true, false)) {
            val outbox = FakeOutboxDao()
            val original = readableLegacyRow()
            outbox.rows.value = mapOf(CLIENT_ID to original)
            val ownerId = MutableStateFlow<String?>(OWNER)
            val owner = TestOwner(ownerId)
            val writer = OutboxWriter(outbox, owner, protector(), backgroundScope)
            runCurrent()
            writer.withPreparedAtomicCommit(mlsRecord()) {
                writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID), nonMlsDelivery())
                runCurrent() // The worker passed its first check and is waiting for this mutex.
                if (generationChange) owner.advanceGeneration() else ownerId.value = "other-user"
            }
            runCurrent()
            assertEquals(original, outbox.rows.value[CLIENT_ID])
        }
    }

    @Test
    fun generationChangeAfterTheLockedCheckIsStillNotFenced() = runTest {
        val outbox = FakeOutboxDao()
        val paused = PausingOutboxDao(outbox)
        val owner = TestOwner()
        val writer = OutboxWriter(paused, owner, protector(), backgroundScope)
        runCurrent()
        val pending = async { writer.saveDurably(OWNER, mlsRecord()) }
        paused.observed.await() // persist has passed the locked ownership check and read the row.
        owner.advanceGeneration() // Models the generation signal only, not a real database erase.
        paused.resume.complete(Unit)
        assertTrue(pending.await(), "the current check is not an atomic generation fence")
        assertNotNull(outbox.rows.value[CLIENT_ID])
    }

    @Test
    fun atomicPreparationSealsTheExactMlsEnvelopeBeforeTheOuterTransactionInsertsIt() = runTest {
        val outbox = FakeOutboxDao()
        val owner = TestOwner()
        val protector = protector()
        val writer = OutboxWriter(outbox, owner, protector, backgroundScope)
        runCurrent()
        val record = OutboxRecord(
            message = OutgoingMessage(
                clientId = ClientMessageId("mls-client"),
                conversationId = ConversationId("mls-conversation"),
                content = MessageContent.Text("secret MLS draft"),
                createdAt = Instant.fromEpochSeconds(1),
                status = OutgoingMessageStatus.Sending,
            ),
            delivery = Delivery(
                draft = MessageDraft.Text("secret MLS draft"),
                mlsEnvelope = MlsOutboxEnvelope(
                    byteArrayOf(1, 2, 3),
                    4L,
                    byteArrayOf(9, 8, 7),
                    byteArrayOf(6),
                ),
            ),
        )

        val result = assertNotNull(
            writer.withPreparedAtomicCommit(record) { prepared ->
                assertTrue(outbox.rows.value.isEmpty(), "preparation must not make a row durable")
                assertTrue(prepared.entity.contentJson.startsWith("sealed1:"))
                assertTrue(!prepared.entity.contentJson.contains("secret MLS draft"))
                writer.writePreparedWithinTransaction(prepared)
            },
        )
        assertEquals(MlsAtomicCommitWriteResult.Applied, result)
        val stored = assertNotNull(outbox.rows.value["mls-client"])
        val opened = assertIs<OutboxOpen.Sealed>(protector.open(OWNER, "mls-client", stored.contentJson))
        val envelope = assertNotNull(
            LocalJson.decodeFromString<Delivery>(opened.payload.deliveryJson).mlsEnvelope,
        )
        assertTrue(envelope.matches(byteArrayOf(1, 2, 3), 4L, byteArrayOf(9, 8, 7), byteArrayOf(6)))
    }

    @Test
    fun queuedStaleSaveCannotReplaceMlsEnvelopeInsertedWhileWaitingForTheWriter() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), protector(), backgroundScope)
        runCurrent()
        val candidate = mlsRecord()
        val stale = candidate.copy(delivery = candidate.delivery.copy(mlsEnvelope = null))
        assertEquals(
            MlsAtomicCommitWriteResult.Applied,
            writer.withPreparedAtomicCommit(candidate) { prepared ->
                // The old snapshot is already queued when the local transaction inserts the candidate.
                writer.save(OWNER, stale)
                runCurrent()
                writer.writePreparedWithinTransaction(prepared)
            },
        )
        val inserted = assertNotNull(outbox.rows.value[CLIENT_ID])
        runCurrent()
        assertEquals(inserted, outbox.rows.value[CLIENT_ID])
        val pending = async { writer.saveDurably(OWNER, stale) }
        runCurrent()
        assertEquals(false, pending.await())
        assertEquals(inserted, outbox.rows.value[CLIENT_ID])
    }

    @Test
    fun storedMlsEnvelopeRequiresExactIdentityInQueuedAndAtomicSaves() = runTest {
        val outbox = FakeOutboxDao()
        val protector = protector()
        val writer = OutboxWriter(outbox, TestOwner(), protector, backgroundScope)
        runCurrent()
        val record = mlsRecord()
        assertEquals(MlsAtomicCommitWriteResult.Applied, writer.withPreparedAtomicCommit(record) {
            writer.writePreparedWithinTransaction(it)
        })
        val inserted = assertNotNull(outbox.rows.value[CLIENT_ID])
        val variants = listOf(
            envelope(group = byteArrayOf(2)),
            envelope(epoch = 5L),
            envelope(message = byteArrayOf(8)),
            envelope(aad = byteArrayOf(4)),
            envelope(transport = "other"),
            envelope(client = "different"),
            envelope(digest = byteArrayOf(10)),
            envelope(state = byteArrayOf(11)),
        )
        for (different in variants) {
            val changed = record.copy(delivery = record.delivery.copy(mlsEnvelope = different))
            val saved = async { writer.saveDurably(OWNER, changed) }
            runCurrent()
            assertEquals(false, saved.await())
            var called = false
            val result = writer.withPreparedAtomicCommit(changed) { called = true; Unit }
            assertEquals(null, result)
            assertTrue(!called)
            assertEquals(inserted, outbox.rows.value[CLIENT_ID])
        }
        val moved = record.copy(message = record.message.copy(conversationId = ConversationId("different")))
        val movedSave = async { writer.saveDurably(OWNER, moved) }
        runCurrent()
        assertEquals(false, movedSave.await())
        assertEquals(inserted, outbox.rows.value[CLIENT_ID])
        val same = async { writer.saveDurably(OWNER, record) }
        runCurrent()
        assertEquals(true, same.await())
        val opened = assertIs<OutboxOpen.Sealed>(protector.open(OWNER, CLIENT_ID, assertNotNull(outbox.rows.value[CLIENT_ID]).contentJson))
        assertNotNull(LocalJson.decodeFromString<Delivery>(opened.payload.deliveryJson).mlsEnvelope)
    }

    @Test
    fun unreadableExistingRowCannotBeOverwrittenByEitherWritePath() = runTest {
        val outbox = FakeOutboxDao()
        val unreadable = row().copy(contentJson = "sealed1:invalid")
        outbox.rows.value = mapOf(CLIENT_ID to unreadable)
        val writer = OutboxWriter(outbox, TestOwner(), protector(), backgroundScope)
        runCurrent()
        val stale = mlsRecord().let { it.copy(delivery = it.delivery.copy(mlsEnvelope = null)) }
        val saved = async { writer.saveDurably(OWNER, stale) }
        runCurrent()
        assertEquals(false, saved.await())
        var called = false
        assertEquals(null, writer.withPreparedAtomicCommit(mlsRecord()) { called = true; Unit })
        assertTrue(!called)
        assertEquals(unreadable, outbox.rows.value[CLIENT_ID])
    }

    @Test
    fun ordinaryNonMlsRowsCanStillBeUpdated() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), protector(), backgroundScope)
        runCurrent()
        val record = mlsRecord().let { it.copy(delivery = it.delivery.copy(mlsEnvelope = null)) }
        val first = async { writer.saveDurably(OWNER, record) }
        runCurrent()
        assertTrue(first.await())
        val update = async { writer.saveDurably(OWNER, record.copy(delivery = record.delivery.copy(committing = true))) }
        runCurrent()
        assertTrue(update.await())
        assertNotNull(outbox.rows.value[CLIENT_ID])
    }

    @Test
    fun insertReturningZeroRowIdIsAccepted() = runTest {
        val outbox = FakeOutboxDao()
        val zeroRowIdDao = object : OutboxDao by outbox {
            override suspend fun insertIfAbsent(message: OutboxEntity): Long {
                val inserted = outbox.insertIfAbsent(message)
                return if (inserted >= 0L) 0L else inserted
            }
        }
        val writer = OutboxWriter(zeroRowIdDao, TestOwner(), protector(), backgroundScope)
        runCurrent()
        val save = async { writer.saveDurably(OWNER, mlsRecord()) }
        runCurrent()
        assertTrue(save.await())
        assertNotNull(outbox.rows.value[CLIENT_ID])
    }

    @Test
    fun independentWriterCannotReplaceAnEnvelopeInsertedOrUpdatedAfterItsRead() = runTest {
        for (existingRow in listOf(false, true)) {
            val outbox = FakeOutboxDao()
            val protector = protector()
            val owner = TestOwner()
            val writing = OutboxWriter(outbox, owner, protector, backgroundScope)
            runCurrent()
            val stale = mlsRecord().let { it.copy(delivery = it.delivery.copy(mlsEnvelope = null)) }
            if (existingRow) {
                val initial = async { writing.saveDurably(OWNER, stale) }
                runCurrent()
                assertTrue(initial.await())
            }
            val paused = PausingOutboxDao(outbox)
            val other = OutboxWriter(paused, owner, protector, backgroundScope)
            runCurrent()
            val staleSave = async { other.saveDurably(OWNER, stale) }
            paused.observed.await()
            val committed = writing.withPreparedAtomicCommit(mlsRecord()) {
                writing.writePreparedWithinTransaction(it)
            }
            assertEquals(MlsAtomicCommitWriteResult.Applied, committed)
            val newest = assertNotNull(outbox.rows.value[CLIENT_ID])
            paused.resume.complete(Unit)
            assertEquals(false, staleSave.await())
            assertEquals(newest, outbox.rows.value[CLIENT_ID])
        }
    }

    @Test
    fun preparedAtomicWriteRefusesWhenAnotherWriterReplacedTheObservedRow() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), protector(), backgroundScope)
        runCurrent()
        val original = row().copy(contentJson = "old")
        outbox.rows.value = mapOf(CLIENT_ID to original)
        // A plain legacy row with a valid non-MLS delivery can be inspected before sealing.
        val legacyDelivery = mlsRecord().delivery.copy(mlsEnvelope = null)
        outbox.rows.value = mapOf(CLIENT_ID to original.copy(deliveryJson = LocalJson.encodeToString(Delivery.serializer(), legacyDelivery)))
        var winning: OutboxEntity? = null
        val result = writer.withPreparedAtomicCommit(mlsRecord()) { prepared ->
            winning = assertNotNull(outbox.rows.value[CLIENT_ID]).copy(contentJson = "other writer")
            outbox.upsert(assertNotNull(winning))
            writer.writePreparedWithinTransaction(prepared)
        }
        assertEquals(MlsAtomicCommitWriteResult.Refused(MlsAtomicCommitWriteRefusal.ConstraintViolation), result)
        assertEquals(winning, outbox.rows.value[CLIENT_ID])
    }

    @Test
    fun removalQueuedBeforeAtomicInsertCannotEraseItsMlsEnvelope() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), protector(), backgroundScope)
        runCurrent()
        assertEquals(MlsAtomicCommitWriteResult.Applied, writer.withPreparedAtomicCommit(mlsRecord()) { prepared ->
            writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID), nonMlsDelivery())
            runCurrent()
            writer.writePreparedWithinTransaction(prepared)
        })
        val inserted = assertNotNull(outbox.rows.value[CLIENT_ID])
        runCurrent()
        assertEquals(inserted, outbox.rows.value[CLIENT_ID])
    }

    @Test
    fun staleRemovalCannotEraseANewerMlsEnvelope() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), protector(), backgroundScope)
        runCurrent()
        val candidate = mlsRecord()
        assertEquals(MlsAtomicCommitWriteResult.Applied, writer.withPreparedAtomicCommit(candidate) {
            writer.writePreparedWithinTransaction(it)
        })
        val row = assertNotNull(outbox.rows.value[CLIENT_ID])
        for (delivery in listOf(nonMlsDelivery(), candidate.delivery.copy(mlsEnvelope = envelope(epoch = 9L)))) {
            writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID), delivery)
            runCurrent()
            assertEquals(row, outbox.rows.value[CLIENT_ID])
        }
        writer.remove(OWNER, ConversationId("wrong"), ClientMessageId(CLIENT_ID), candidate.delivery)
        runCurrent()
        assertEquals(row, outbox.rows.value[CLIENT_ID])
        writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID), candidate.delivery)
        runCurrent()
        assertTrue(outbox.rows.value.isEmpty())
    }

    @Test
    fun removalRetainsUnreadableOrOppositeKindRows() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), protector(), backgroundScope)
        runCurrent()
        for ((stored, expected) in listOf(
            row().copy(contentJson = "sealed1:invalid") to nonMlsDelivery(),
            readableLegacyRow() to mlsRecord().delivery,
        )) {
            outbox.rows.value = mapOf(CLIENT_ID to stored)
            writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID), expected)
            runCurrent()
            assertEquals(stored, outbox.rows.value[CLIENT_ID])
        }
    }

    @Test
    fun removalDoesNotDeleteRowChangedAfterValidation() = runTest {
        val outbox = FakeOutboxDao()
        val old = readableLegacyRow()
        outbox.rows.value = mapOf(CLIENT_ID to old)
        val paused = PausingDeleteOutboxDao(outbox)
        val writer = OutboxWriter(paused, TestOwner(), protector(), backgroundScope)
        runCurrent()
        writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID), nonMlsDelivery())
        paused.observed.await()
        val newer = old.copy(contentJson = "newer-sealed-row")
        outbox.upsert(newer)
        paused.resume.complete(Unit)
        runCurrent()
        assertEquals(newer, outbox.rows.value[CLIENT_ID])
    }

    private class PausingDeleteOutboxDao(private val delegate: OutboxDao) : OutboxDao by delegate {
        val observed = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        override suspend fun deleteIfUnchanged(
            clientId: String, conversationId: String, createdAtMicros: Long, contentJson: String,
            failureJson: String?, deliveryJson: String,
        ): Int {
            observed.complete(Unit)
            resume.await()
            return delegate.deleteIfUnchanged(clientId, conversationId, createdAtMicros, contentJson, failureJson, deliveryJson)
        }
    }

    @Test
    fun readableSealedOutboxRowsStillResume() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), protector(), backgroundScope)
        runCurrent()
        val saved = async { writer.saveDurably(OWNER, mlsRecord()) }
        runCurrent()
        assertTrue(saved.await())
        val restored = writer.readAll().single()
        assertEquals(ClientMessageId(CLIENT_ID), restored.message.clientId)
        assertNotNull(restored.delivery.mlsEnvelope)
    }

    @Test
    fun presenceLookupFailureIsNotTreatedAsAbsence() = runTest {
        val outbox = FakeOutboxDao()
        val failing = object : OutboxDao by outbox {
            override suspend fun get(clientId: String): OutboxEntity? = error("storage unavailable")
        }
        val writer = OutboxWriter(failing, TestOwner(), protector(), backgroundScope)
        assertFailsWith<IllegalStateException> { writer.contains(ClientMessageId(CLIENT_ID)) }
    }

    @Test
    fun unreadableRowsRemainStoredAndCountAsPresent() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), protector(), backgroundScope)
        runCurrent()
        for (content in listOf("not-json", "sealed1:invalid")) {
            val unreadable = row().copy(contentJson = content, deliveryJson = "not-json")
            outbox.rows.value = mapOf(CLIENT_ID to unreadable)
            assertTrue(writer.readAll().isEmpty())
            assertEquals(unreadable, outbox.rows.value[CLIENT_ID])
            assertTrue(writer.contains(ClientMessageId(CLIENT_ID)))
        }
        outbox.rows.value = emptyMap()
        assertEquals(false, writer.contains(ClientMessageId(CLIENT_ID)))
    }

    @Test
    fun unreadableLegacySnapshotCannotDeleteANewerEnvelope() = runTest {
        val outbox = FakeOutboxDao()
        val old = row().copy(contentJson = "not-json", deliveryJson = "not-json")
        outbox.rows.value = mapOf(CLIENT_ID to old)
        val paused = PausingAllOutboxDao(outbox)
        val reader = OutboxWriter(paused, TestOwner(), protector(), backgroundScope)
        runCurrent()
        val reading = async { reader.readAll() }
        paused.observed.await()
        // A direct or older writer can replace the row despite the new guarded write paths.
        val newer = old.copy(contentJson = "sealed1:newer", deliveryJson = "")
        outbox.upsert(newer)
        paused.resume.complete(Unit)
        assertTrue(reading.await().isEmpty())
        assertEquals(newer, outbox.rows.value[CLIENT_ID])
        assertTrue(reader.contains(ClientMessageId(CLIENT_ID)))
    }

    private class PausingAllOutboxDao(private val delegate: OutboxDao) : OutboxDao by delegate {
        val observed = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        override suspend fun all(): List<OutboxEntity> {
            val snapshot = delegate.all()
            observed.complete(Unit)
            resume.await()
            return snapshot
        }
    }

    private class PausingOutboxDao(private val delegate: OutboxDao) : OutboxDao by delegate {
        val observed = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()

        override suspend fun get(clientId: String): OutboxEntity? {
            val snapshot = delegate.get(clientId)
            observed.complete(Unit)
            resume.await()
            return snapshot
        }
    }

    private fun envelope(
        group: ByteArray = byteArrayOf(1),
        epoch: Long = 4L,
        message: ByteArray = byteArrayOf(9),
        aad: ByteArray = byteArrayOf(6),
        transport: String = "transport",
        client: String = CLIENT_ID,
        digest: ByteArray = byteArrayOf(7),
        state: ByteArray = byteArrayOf(8),
    ) = MlsOutboxEnvelope(group, epoch, message, aad, transport, client, digest, state)

    private fun mlsRecord() = OutboxRecord(
        message = OutgoingMessage(
            clientId = ClientMessageId(CLIENT_ID),
            conversationId = ConversationId("conversation-1"),
            content = MessageContent.Text("secret"),
            createdAt = Instant.fromEpochSeconds(1),
            status = OutgoingMessageStatus.Sending,
        ),
        delivery = Delivery(draft = MessageDraft.Text("secret"), mlsEnvelope = envelope()),
    )

    private fun nonMlsDelivery() = mlsRecord().delivery.copy(mlsEnvelope = null)

    private fun readableLegacyRow() = row().copy(
        deliveryJson = LocalJson.encodeToString(Delivery.serializer(), nonMlsDelivery()),
    )

    private fun row() = OutboxEntity(
        clientId = CLIENT_ID,
        conversationId = "conversation-1",
        createdAtMicros = 1L,
        contentJson = "{}",
        failureJson = null,
        deliveryJson = "{}",
    )

    private fun protector(): OutboxPayloadProtector {
        val store = RecordTestVault.store()
        return OutboxPayloadProtector(ProtectedRecordStore(WrappingKeyVault(VaultForTest(store), store), CryptoPlatform()))
    }

    /** An owner whose generation the test can advance, standing in for the erase in [com.metoly.metochat.core.data.local.SessionLocalDataOwner]. */
    private class TestOwner(
        override val userId: StateFlow<String?> = MutableStateFlow<String?>(OWNER).asStateFlow(),
    ) : LocalDataOwner {
        private val generationFlow = MutableStateFlow(0L)

        override val state: StateFlow<LocalOwnerState> = MutableStateFlow<LocalOwnerState>(LocalOwnerState.Active(OWNER)).asStateFlow()

        override val generation: StateFlow<Long> = generationFlow.asStateFlow()

        fun advanceGeneration() {
            generationFlow.value += 1
        }
    }

    private companion object {
        const val OWNER = "user-1"
        const val CLIENT_ID = "client-1"
    }
}
