@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.MlsFenceRecordDao
import com.metoly.metochat.core.database.entity.MlsStorageRecordEntity
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest

/** Tests a future, unwired primitive. The fake writer is not a Room/process-death test. */
class MlsProtectedFenceStoreTest {
    @Test
    fun competingCreatesAndStaleReplacementsHaveOneWinner() = runTest {
        val fixture = fixture()
        val a = fixture.store()
        val b = fixture.store()
        val creates = listOf(
            async { a.create("device", "conversation", bytes("first")) },
            async { b.create("device", "conversation", bytes("second")) },
        ).map { it.await() }
        assertEquals(1, creates.count { it == MlsProtectedFenceWrite.Applied })
        assertEquals(1, creates.count { it == MlsProtectedFenceWrite.Conflict })
        val left = assertIs<MlsProtectedFenceRead.Present>(a.read("device", "conversation")).snapshot
        val right = assertIs<MlsProtectedFenceRead.Present>(b.read("device", "conversation")).snapshot
        val replacements = listOf(
            async { a.replace(left, bytes("third")) },
            async { b.replace(right, bytes("fourth")) },
        ).map { it.await() }
        assertEquals(1, replacements.count { it == MlsProtectedFenceWrite.Applied })
        assertEquals(1, replacements.count { it == MlsProtectedFenceWrite.Conflict })
        assertEquals(1, fixture.transactions.checkpoints)
        left.clear()
        right.clear()
    }

    @Test
    fun protectedAddressAndAuthenticationFailClosed() = runTest {
        val fixture = fixture()
        val store = fixture.store()
        val value = bytes("opaque state")
        assertEquals(MlsProtectedFenceWrite.Applied, store.create("a", "bc", value))
        assertEquals(MlsProtectedFenceRead.Missing, store.read("ab", "c"))
        assertTrue(fixture.dao.items.single().label.startsWith(":"), "not a native hexadecimal label")
        val snapshot = assertIs<MlsProtectedFenceRead.Present>(store.read("a", "bc")).snapshot
        assertContentEquals(value, snapshot.copyPayload())
        val callerCopy = snapshot.copyPayload()
        callerCopy.fill(0)
        assertContentEquals(value, snapshot.copyPayload())
        fixture.owner = "another-owner"
        assertEquals(MlsProtectedFenceWrite.Unavailable, store.replace(snapshot, bytes("new")))
        assertEquals(MlsProtectedFenceRead.Missing, store.read("a", "bc"))
        fixture.owner = "owner"
        val row = fixture.dao.items.single()
        row.ciphertext[row.ciphertext.lastIndex] = (row.ciphertext.last().toInt() xor 1).toByte()
        assertEquals(MlsProtectedFenceRead.Unavailable, store.read("a", "bc"))
        assertEquals(MlsProtectedFenceWrite.Conflict, store.replace(snapshot, bytes("new")))
        snapshot.clear()
        assertEquals(MlsProtectedFenceWrite.Unavailable, store.replace(snapshot, bytes("new")))
    }

    @Test
    fun extraRowsAndWrongGenerationRefuseInsteadOfRepairing() = runTest {
        val fixture = fixture()
        val store = fixture.store()
        assertEquals(MlsProtectedFenceWrite.Applied, store.create("d", "c", bytes("value")))
        val snapshot = assertIs<MlsProtectedFenceRead.Present>(store.read("d", "c")).snapshot
        val row = fixture.dao.items.single()
        fixture.dao.items += row.copy(itemIndex = 1L)
        assertEquals(MlsProtectedFenceRead.Unavailable, store.read("d", "c"))
        assertEquals(MlsProtectedFenceWrite.Conflict, store.create("d", "c", bytes("new")))
        assertEquals(MlsProtectedFenceWrite.Conflict, store.replace(snapshot, bytes("new")))
        fixture.dao.items.removeAt(1)
        fixture.dao.items[0] = row.copy(schemaGeneration = 99)
        assertEquals(MlsProtectedFenceRead.Unavailable, store.read("d", "c"))
        assertEquals(MlsProtectedFenceWrite.Conflict, store.replace(snapshot, bytes("new")))
    }

    @Test
    fun badInputLockedVaultAndCheckpointFailureAreNotSuccess() = runTest {
        val fixture = fixture()
        val store = fixture.store()
        assertEquals(MlsProtectedFenceWrite.InvalidInput, store.create("", "c", bytes("v")))
        assertEquals(MlsProtectedFenceWrite.InvalidInput, store.create("\uD800", "c", bytes("v")))
        assertEquals(MlsProtectedFenceWrite.InvalidInput, store.create("d", "c", byteArrayOf()))
        assertEquals(MlsProtectedFenceWrite.InvalidInput, store.create("d", "c", ByteArray(65537)))
        fixture.vault.locked = true
        assertEquals(MlsProtectedFenceWrite.Unavailable, store.create("d", "c", bytes("v")))
        assertTrue(fixture.dao.items.isEmpty())
        fixture.vault.locked = false
        assertEquals(MlsProtectedFenceWrite.Applied, store.create("d", "c", bytes("v")))
        val before = assertIs<MlsProtectedFenceRead.Present>(store.read("d", "c")).snapshot
        fixture.transactions.failCheckpoint = true
        assertEquals(MlsProtectedFenceWrite.Unavailable, store.replace(before, bytes("committed")))
        assertContentEquals(
            bytes("committed"),
            assertIs<MlsProtectedFenceRead.Present>(store.read("d", "c")).snapshot.copyPayload(),
        )
    }

    @Test
    fun cancellationPropagatesAndDoesNotBecomeAMissingRecord() = runTest {
        val fixture = fixture()
        val store = fixture.store()
        fixture.dao.cancelReads = true
        assertFailsWith<CancellationException> { store.read("d", "c") }
        assertFailsWith<CancellationException> { store.create("d", "c", bytes("v")) }
        assertTrue(fixture.dao.items.isEmpty())
    }

    private suspend fun fixture(): FenceFixture = FenceFixture().also {
        check(it.vault.write(RECORD_MASTER_KEY_NAME, SecretMaterial(ByteArray(32) { 7 })) == ProtectedSecretWrite.Stored)
    }

    private fun bytes(value: String): ByteArray = value.encodeToByteArray()
}

private class FenceFixture {
    val vault = InMemorySecretVault()
    val dao = FakeFenceDao()
    val transactions = FakeFenceTransactions()
    var owner: String? = "owner"
    fun store() = MlsProtectedFenceStore(ProtectedRecordStore(vault, CryptoPlatform()), dao, transactions, { owner })
}

private class FakeFenceTransactions : LocalTransactions {
    private val mutex = Mutex()
    var checkpoints = 0
    var failCheckpoint = false
    override suspend fun <R> write(block: suspend () -> R): R = mutex.withLock { block() }
    override suspend fun checkpointAfterProtectedDelete() {
        checkpoints++
        check(!failCheckpoint)
    }
}

private class FakeFenceDao : MlsFenceRecordDao {
    val items = mutableListOf<MlsStorageRecordEntity>()
    var cancelReads = false
    override suspend fun rows(ownerId: String, label: String, recordKey: String): List<MlsStorageRecordEntity> {
        if (cancelReads) throw CancellationException("test")
        return items.filter { it.ownerId == ownerId && it.label == label && it.recordKey == recordKey }
            .sortedBy { it.itemIndex }
    }
    override suspend fun insertIfAbsent(record: MlsStorageRecordEntity): Long {
        if (items.any { it.ownerId == record.ownerId && it.label == record.label && it.recordKey == record.recordKey && it.itemIndex == record.itemIndex }) return -1L
        items += record.copy(ciphertext = record.ciphertext.copyOf())
        return 1L
    }
    override suspend fun replaceIfUnchanged(
        ownerId: String, label: String, recordKey: String, schemaGeneration: Int, expected: ByteArray, replacement: ByteArray,
    ): Int {
        val rows = rows(ownerId, label, recordKey)
        val old = rows.singleOrNull() ?: return 0
        if (old.itemIndex != 0L || old.schemaGeneration != schemaGeneration || !old.ciphertext.contentEquals(expected)) return 0
        items[items.indexOf(old)] = old.copy(ciphertext = replacement.copyOf())
        return 1
    }
}
