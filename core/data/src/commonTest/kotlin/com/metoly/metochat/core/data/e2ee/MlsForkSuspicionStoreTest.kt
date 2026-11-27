@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

class MlsForkSuspicionStoreTest {
    private val suspicion = MlsForkSuspicion(
        conversationId = "conversation-a",
        epoch = 6,
        divergentPeerDevices = setOf("account-b" to "device-b"),
    )

    @Test
    fun aRecordedSuspicionSurvivesANewStoreInstance() = runTest {
        val vault = ForkFakeVault()
        assertTrue(ProtectedMlsForkSuspicionStore(vault, ownerId = { "owner-a" }).record("device-a", suspicion))

        val reopened = ProtectedMlsForkSuspicionStore(vault, ownerId = { "owner-a" })

        assertEquals(MlsForkSuspicionRead.Suspected(suspicion), reopened.read("device-a", "conversation-a"))
        assertEquals(MlsForkSuspicionRead.None, reopened.read("device-a", "conversation-b"))
        assertEquals(listOf(suspicion), reopened.suspicions("device-a"))
    }

    @Test
    fun theFirstVerdictIsKeptWhenTheSameConversationDivergesAgain() = runTest {
        val store = ProtectedMlsForkSuspicionStore(ForkFakeVault(), ownerId = { "owner-a" })
        assertTrue(store.record("device-a", suspicion))
        assertTrue(store.record("device-a", suspicion.copy(epoch = 9, divergentPeerDevices = setOf("x" to "y"))))

        assertEquals(MlsForkSuspicionRead.Suspected(suspicion), store.read("device-a", "conversation-a"))
    }

    @Test
    fun anotherOwnerOrDeviceDoesNotSeeTheVerdict() = runTest {
        val vault = ForkFakeVault()
        assertTrue(ProtectedMlsForkSuspicionStore(vault, ownerId = { "owner-a" }).record("device-a", suspicion))

        val otherOwner = ProtectedMlsForkSuspicionStore(vault, ownerId = { "owner-b" })

        assertEquals(MlsForkSuspicionRead.None, otherOwner.read("device-a", "conversation-a"))
        assertEquals(
            MlsForkSuspicionRead.None,
            ProtectedMlsForkSuspicionStore(vault, ownerId = { "owner-a" }).read("device-c", "conversation-a"),
        )
    }

    @Test
    fun anUnreadableOrForeignRecordIsUnavailableRatherThanClear() = runTest {
        val vault = ForkFakeVault()
        val store = ProtectedMlsForkSuspicionStore(vault, ownerId = { "owner-a" })
        assertTrue(store.record("device-a", suspicion))

        vault.corruptAll()

        assertEquals(MlsForkSuspicionRead.Unavailable, store.read("device-a", "conversation-a"))
        assertEquals(MlsForkSuspicionRead.Unavailable, store.read("device-a", "conversation-b"))
        assertNull(store.suspicions("device-a"))
        assertFalse(store.record("device-a", suspicion.copy(conversationId = "conversation-b")))
    }

    @Test
    fun aFailedVaultReadIsUnavailable() = runTest {
        val store = ProtectedMlsForkSuspicionStore(ForkFakeVault(failReads = true), ownerId = { "owner-a" })

        assertEquals(MlsForkSuspicionRead.Unavailable, store.read("device-a", "conversation-a"))
    }

    @Test
    fun protectedForkReadAndWritePropagateCancellationAndWipeWriteMaterial() = runTest {
        val vault = ForkFakeVault()
        val store = ProtectedMlsForkSuspicionStore(vault, ownerId = { "owner-a" })
        vault.cancelRead = true
        assertFailsWith<CancellationException> { store.read("device-a", "conversation-a") }
        vault.cancelRead = false
        vault.cancelWrite = true
        assertFailsWith<CancellationException> { store.record("device-a", suspicion) }
        assertTrue(vault.lastWriteMaterial!!.bytes().all { it == 0.toByte() })
    }

    @Test
    fun malformedVerdictsAreNotStored() = runTest {
        val store = ProtectedMlsForkSuspicionStore(ForkFakeVault(), ownerId = { "owner-a" })

        assertFalse(store.record("device-a", suspicion.copy(epoch = 0)))
        assertFalse(store.record("device-a", suspicion.copy(divergentPeerDevices = emptySet())))
        assertFalse(store.record("device/a", suspicion))
        assertEquals(MlsForkSuspicionRead.Unavailable, ProtectedMlsForkSuspicionStore(ForkFakeVault(), ownerId = { null })
            .read("device-a", "conversation-a"))
    }
}

private class ForkFakeVault(private val failReads: Boolean = false) : ProtectedSecretVault {
    private val rows = linkedMapOf<String, ByteArray>()
    var cancelRead = false
    var cancelWrite = false
    var lastWriteMaterial: SecretMaterial? = null

    override suspend fun read(name: String): ProtectedSecretRead {
        if (cancelRead) throw CancellationException("test read cancellation")
        if (failReads) return ProtectedSecretRead.Failed(VaultState.Locked)
        return rows[name]?.let { ProtectedSecretRead.Available(SecretMaterial(it)) } ?: ProtectedSecretRead.Absent
    }

    override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
        lastWriteMaterial = material
        if (cancelWrite) throw CancellationException("test write cancellation")
        rows[name] = material.bytes()
        return ProtectedSecretWrite.Stored
    }

    override suspend fun delete(name: String) {
        rows.remove(name)?.fill(0)
    }

    fun corruptAll() {
        rows.keys.toList().forEach { rows[it] = "{\"ownerId\":\"someone-else\"}".encodeToByteArray() }
    }
}
