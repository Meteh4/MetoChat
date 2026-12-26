@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.fake.FakeOutboxDao
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.data.local.LocalOwnerState
import com.metoly.metochat.core.database.dao.OutboxDao
import com.metoly.metochat.core.database.entity.OutboxEntity
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Queued local work carries the owner generation it was written under, and work from a store that
 * has since been erased is rejected.
 *
 * A user-id comparison cannot carry this: A → sign out → A again publishes the same id while the
 * database and the files are new, so a queued operation captured before the erase would still
 * match. The generation is what changes at that moment.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OutboxWriterTest {

    @Test
    fun workQueuedUnderTheCurrentGenerationRuns() = runTest {
        val outbox = FakeOutboxDao()
        outbox.rows.value = mapOf(CLIENT_ID to readableRow())
        val owner = TestOwner()
        // An eager drain: the writer's loop is running before the work is queued, so "it ran" is not a question about the scheduler.
        val writer = OutboxWriter(outbox, owner, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID))
        advanceUntilIdle()

        assertTrue(outbox.rows.value.isEmpty(), "work queued by the current owner did not run: ${outbox.rows.value.keys}")
    }

    @Test
    fun workQueuedBeforeAnEraseIsRejectedEvenForTheSameAccount() = runTest {
        val outbox = FakeOutboxDao()
        outbox.rows.value = mapOf(CLIENT_ID to readableRow())
        val owner = TestOwner()
        val writer = OutboxWriter(outbox, owner, backgroundScope)
        runCurrent()

        // Queued while the store belongs to generation 0, then the store is erased and rebuilt for the same account. Its id is unchanged; its data is not.
        writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID))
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
            val original = readableRow()
            outbox.rows.value = mapOf(CLIENT_ID to original)
            val ownerId = MutableStateFlow<String?>(OWNER)
            val owner = TestOwner(ownerId)
            val writer = OutboxWriter(outbox, owner, backgroundScope)
            runCurrent()
            var pending: Deferred<Boolean>? = null
            // Hold the writer's mutex with a queued confirmed save; the second save waits behind it.
            val blocker = async { writer.saveDurably(OWNER, record()) }
            runCurrent() // The worker passed its first check and is waiting for this mutex.
            if (generationChange) owner.advanceGeneration() else ownerId.value = "other-user"
            assertEquals(false, assertNotNull(blocker).await())
            assertEquals(original, outbox.rows.value[CLIENT_ID])
        }
    }

    @Test
    fun generationChangeWhileMutexIsHeldRejectsQueuedSave() = runTest {
        val outbox = FakeOutboxDao()
        val original = readableRow()
        outbox.rows.value = mapOf(CLIENT_ID to original)
        val owner = TestOwner()
        val writer = OutboxWriter(outbox, owner, backgroundScope)
        runCurrent()
        val pending = async { writer.saveDurably(OWNER, record()) }
        runCurrent() // The worker passed its first check and is waiting for this mutex.
        owner.advanceGeneration()
        runCurrent()
        assertEquals(false, pending.await())
        assertEquals(original, outbox.rows.value[CLIENT_ID])
    }

    @Test
    fun ownershipChangesWhileMutexIsHeldRejectQueuedRemovals() = runTest {
        for (generationChange in listOf(true, false)) {
            val outbox = FakeOutboxDao()
            val original = readableRow()
            outbox.rows.value = mapOf(CLIENT_ID to original)
            val ownerId = MutableStateFlow<String?>(OWNER)
            val owner = TestOwner(ownerId)
            val writer = OutboxWriter(outbox, owner, backgroundScope)
            runCurrent()
            // Hold the writer's mutex with a queued confirmed save; the removal waits behind it.
            val blocker = async { writer.saveDurably(OWNER, record()) }
            runCurrent()
            if (generationChange) owner.advanceGeneration() else ownerId.value = "other-user"
            writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID))
            runCurrent()
            assertEquals(false, assertNotNull(blocker).await())
            assertEquals(original, outbox.rows.value[CLIENT_ID])
        }
    }

    @Test
    fun generationChangeAfterTheLockedCheckIsStillNotFenced() = runTest {
        val outbox = FakeOutboxDao()
        val paused = PausingOutboxDao(outbox)
        val owner = TestOwner()
        val writer = OutboxWriter(paused, owner, backgroundScope)
        runCurrent()
        val pending = async { writer.saveDurably(OWNER, record()) }
        paused.observed.await() // persist has passed the locked ownership check and read the row.
        owner.advanceGeneration() // Models the generation signal only, not a real database erase.
        paused.resume.complete(Unit)
        assertTrue(pending.await(), "the current check is not an atomic generation fence")
        assertNotNull(outbox.rows.value[CLIENT_ID])
    }

    @Test
    fun aRecordCanBeSavedUpdatedAndReadBack() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), backgroundScope)
        runCurrent()

        assertTrue(writer.saveDurably(OWNER, record()))
        assertEquals(setOf(CLIENT_ID), outbox.rows.value.keys)
        val restored = writer.readAll().single()
        assertEquals(ClientMessageId(CLIENT_ID), restored.message.clientId)
        assertEquals(MessageContent.Text("hello"), restored.message.content)
        assertEquals(OutgoingMessageStatus.Sending, restored.message.status)

        // Re-saving the same outbox id replaces the row (the delivery moves on).
        val advanced = record(message = record().message.copy(status = OutgoingMessageStatus.Uploading(0.5f)))
        assertTrue(writer.saveDurably(OWNER, advanced))
        assertTrue(outbox.rows.value[CLIENT_ID]?.deliveryJson?.contains("uploading") == true ||
            outbox.rows.value[CLIENT_ID]?.deliveryJson?.contains("Uploading") == true)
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
        val writer = OutboxWriter(zeroRowIdDao, TestOwner(), backgroundScope)
        runCurrent()
        val save = async { writer.saveDurably(OWNER, record()) }
        runCurrent()
        assertTrue(save.await())
        assertNotNull(outbox.rows.value[CLIENT_ID])
    }

    @Test
    fun independentWriterCannotReplaceARowInsertedAfterItsRead() = runTest {
        for (existingRow in listOf(false, true)) {
            val outbox = FakeOutboxDao()
            val owner = TestOwner()
            val writing = OutboxWriter(outbox, owner, backgroundScope)
            runCurrent()
            val stale = record(draft = MessageDraft.Text("stale"))
            if (existingRow) {
                val initial = async { writing.saveDurably(OWNER, stale) }
                runCurrent()
                assertTrue(initial.await())
            }
            val paused = PausingOutboxDao(outbox)
            val other = OutboxWriter(paused, owner, backgroundScope)
            runCurrent()
            val staleSave = async { other.saveDurably(OWNER, stale) }
            paused.observed.await()
            // The first writer commits while the second is paused mid-write.
            assertTrue(writing.saveDurably(OWNER, record()))
            val newest = assertNotNull(outbox.rows.value[CLIENT_ID])
            paused.resume.complete(Unit)
            assertEquals(false, staleSave.await())
            assertEquals(newest, outbox.rows.value[CLIENT_ID])
        }
    }

    @Test
    fun removalQueuedBehindASaveCannotEraseTheSavedRow() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), backgroundScope)
        runCurrent()
        // The removal is queued behind the save, so the row the save commits survives it.
        val saved = async { writer.saveDurably(OWNER, record()) }
        writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID))
        runCurrent()
        assertTrue(saved.await())
        runCurrent()
        assertTrue(outbox.rows.value.isEmpty(), "the queued removal still runs after the save it followed")
    }

    @Test
    fun removalForAnotherConversationIsRefused() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), backgroundScope)
        runCurrent()
        val saved = async { writer.saveDurably(OWNER, record()) }
        runCurrent()
        assertTrue(saved.await())
        val row = assertNotNull(outbox.rows.value[CLIENT_ID])

        writer.remove(OWNER, ConversationId("wrong"), ClientMessageId(CLIENT_ID))
        runCurrent()
        assertEquals(row, outbox.rows.value[CLIENT_ID])

        writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID))
        runCurrent()
        assertTrue(outbox.rows.value.isEmpty())
    }

    @Test
    fun removalDoesNotDeleteRowChangedAfterValidation() = runTest {
        val outbox = FakeOutboxDao()
        val old = readableRow()
        outbox.rows.value = mapOf(CLIENT_ID to old)
        val paused = PausingDeleteOutboxDao(outbox)
        val writer = OutboxWriter(paused, TestOwner(), backgroundScope)
        runCurrent()
        writer.remove(OWNER, ConversationId("conversation-1"), ClientMessageId(CLIENT_ID))
        paused.observed.await()
        val newer = old.copy(contentJson = "newer-row")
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
    fun savedRowsStillResume() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), backgroundScope)
        runCurrent()
        val saved = async { writer.saveDurably(OWNER, record()) }
        runCurrent()
        assertTrue(saved.await())
        val restored = writer.readAll().single()
        assertEquals(ClientMessageId(CLIENT_ID), restored.message.clientId)
        assertEquals(MessageDraft.Text("hello"), restored.delivery.draft)
    }

    @Test
    fun presenceLookupFailureIsNotTreatedAsAbsence() = runTest {
        val outbox = FakeOutboxDao()
        val failing = object : OutboxDao by outbox {
            override suspend fun get(clientId: String): OutboxEntity? = error("storage unavailable")
        }
        val writer = OutboxWriter(failing, TestOwner(), backgroundScope)
        assertFailsWith<IllegalStateException> { writer.contains(ClientMessageId(CLIENT_ID)) }
    }

    @Test
    fun unreadableRowsRemainStoredAndCountAsPresent() = runTest {
        val outbox = FakeOutboxDao()
        val writer = OutboxWriter(outbox, TestOwner(), backgroundScope)
        runCurrent()
        for (content in listOf("not-json", "\"unterminated")) {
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
    fun unreadableRowReadRaceKeepsTheNewerRow() = runTest {
        val outbox = FakeOutboxDao()
        val old = row().copy(contentJson = "not-json", deliveryJson = "not-json")
        outbox.rows.value = mapOf(CLIENT_ID to old)
        val paused = PausingAllOutboxDao(outbox)
        val reader = OutboxWriter(paused, TestOwner(), backgroundScope)
        runCurrent()
        val reading = async { reader.readAll() }
        paused.observed.await()
        // A direct writer can replace the row despite the guarded write paths.
        val newer = old.copy(contentJson = "\"newer\"", deliveryJson = "\"\"")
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

    private fun record(
        draft: MessageDraft = MessageDraft.Text("hello"),
        message: OutgoingMessage = OutgoingMessage(
            clientId = ClientMessageId(CLIENT_ID),
            conversationId = ConversationId("conversation-1"),
            content = MessageContent.Text("hello"),
            createdAt = Instant.fromEpochSeconds(1),
            status = OutgoingMessageStatus.Sending,
        ),
    ) = OutboxRecord(message = message, delivery = Delivery(draft = draft))

    private fun readableRow() = row().copy(
        deliveryJson = LocalJson.encodeToString(Delivery.serializer(), Delivery(draft = MessageDraft.Text("hello"))),
    )

    private fun row() = OutboxEntity(
        clientId = CLIENT_ID,
        conversationId = "conversation-1",
        createdAtMicros = 1L,
        contentJson = "{}",
        failureJson = null,
        deliveryJson = "{}",
    )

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
