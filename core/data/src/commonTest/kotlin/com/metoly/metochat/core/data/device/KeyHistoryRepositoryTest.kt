@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * P02-021 across a restart: what survives is what a person accepted, and nothing else.
 */
class KeyHistoryRepositoryTest {

    private val account = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3"
    private val device = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"

    private class MemoryStorage(var text: String? = null) : KeyHistoryStorage {
        override fun read(): String? = text
        override fun write(text: String) { this.text = text }
    }

    private fun record(version: Int, fingerprint: String) = DeviceKeyRecord(account, device, version, fingerprint)

    private fun restart(storage: MemoryStorage): KeyHistoryRepository =
        KeyHistoryRepository(storage).also { it.load() }

    @Test
    fun anApprovalSurvivesARestart() {
        val storage = MemoryStorage()
        val first = KeyHistoryRepository(storage)
        first.observe(record(1, "SHA256:A"))
        first.approve(account, device, 1, "SHA256:A")

        val second = restart(storage)

        assertTrue(second.isVerified(account, device))
        assertEquals("SHA256:A", second.checkpointFor(account, device)?.signingKeyFingerprint)
    }

    @Test
    fun aFirstContactPinnedBeforeTheRestartIsStillPinnedAndStillUnverified() {
        val storage = MemoryStorage()
        KeyHistoryRepository(storage).observe(record(1, "SHA256:A"))

        val second = restart(storage)

        assertEquals(1, second.checkpointFor(account, device)?.keyVersion)
        assertFalse(second.isVerified(account, device), "pinning is not verification, across a restart or within one")
    }

    @Test
    fun anUnreviewedChangeIsNotPersistedAsAccepted() {
        val storage = MemoryStorage()
        val first = KeyHistoryRepository(storage)
        first.observe(record(1, "SHA256:A"))
        first.approve(account, device, 1, "SHA256:A")
        first.observe(record(2, "SHA256:EVIL"))

        val second = restart(storage)

        assertEquals(1, second.checkpointFor(account, device)?.keyVersion, "the unapproved key must not become the starting point of the next launch")
        assertTrue(second.isVerified(account, device), "version 1 was compared by a person and is still the accepted key")
    }

    @Test
    fun aReplacementAfterARestartStillRequiresReview() {
        val storage = MemoryStorage()
        val first = KeyHistoryRepository(storage)
        first.observe(record(1, "SHA256:A"))
        first.approve(account, device, 1, "SHA256:A")

        val second = restart(storage)
        val decision = second.observe(record(2, "SHA256:B"))

        assertTrue(decision.outcome == SecurityOutcome.RequireReview)
        assertFalse(second.isVerified(account, device))
    }

    @Test
    fun corruptStorageLoadsNothingAndVerifiesNothing() {
        val storage = MemoryStorage("kh9|nonsense")
        val repository = restart(storage)

        assertEquals(null, repository.checkpointFor(account, device))
        assertFalse(repository.isVerified(account, device))
    }

    @Test
    fun anOlderStoreCannotRollTheCheckpointBackOnLoad() {
        val storage = MemoryStorage()
        val repository = KeyHistoryRepository(storage)
        repository.observe(record(3, "SHA256:C"))

        // A stale store left behind by a previous install claims version 1.
        storage.text = KeyHistoryCodec.encode(
            mapOf(KeyHistoryLedger.key(account, device) to KeyHistoryCheckpoint(account, device, 1, "SHA256:A")),
        )
        repository.load()

        assertEquals(3, repository.checkpointFor(account, device)?.keyVersion)
    }
}
