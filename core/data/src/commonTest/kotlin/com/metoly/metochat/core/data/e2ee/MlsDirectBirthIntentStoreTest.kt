@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

internal class MlsDirectBirthIntentStoreTest {
    private val fixture = MlsWelcomeTestFixture
    private val owner = FakeLocalDataOwner(fixture.alice)
    private val metadata = FakeMetadataDao().also {
        it.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to fixture.alice)
    }
    private fun store() = RoomMlsDirectBirthIntentStore(metadata, ImmediateTransactions, owner)

    @Test
    fun birthIsReservedBeforeRpcAndRecoversOnlyOnTheSameInstallation() = runTest {
        val other = "55555555-5555-5555-5555-555555555555"
        assertTrue(store().reserve(fixture.alice, fixture.aliceDevice, fixture.bob))
        assertTrue(store().reserve(fixture.alice, fixture.aliceDevice, other))
        assertTrue(store().reserve(fixture.alice, fixture.aliceDevice, fixture.bob))
        assertEquals(listOf(fixture.bob, other).sorted(),
            store().pending(fixture.alice, fixture.aliceDevice))
        assertEquals(emptyList(), store().pending(fixture.alice, fixture.tablet))
        assertFalse(store().reserve(fixture.alice, fixture.tablet, fixture.bob))
        assertFalse(store().complete(fixture.alice, fixture.tablet, fixture.bob))
        assertEquals(MlsDirectBirthIntent(fixture.alice, fixture.aliceDevice, fixture.bob),
            kotlinx.serialization.json.Json.decodeFromString<MlsDirectBirthIntent>(
                requireNotNull(metadata.rows.value["mls:direct:birth:${fixture.bob}"])))
        assertTrue(store().complete(fixture.alice, fixture.aliceDevice, other))
        assertTrue(store().complete(fixture.alice, fixture.aliceDevice, other))
        assertEquals(listOf(fixture.bob), store().pending(fixture.alice, fixture.aliceDevice))
    }

    @Test
    fun accountSwitchMissingMarkerAndMalformedIntentNeverStartAnotherBirth() = runTest {
        assertTrue(store().reserve(fixture.alice, fixture.aliceDevice, fixture.bob))
        owner.userId.value = fixture.bob
        assertFalse(store().reserve(fixture.alice, fixture.aliceDevice, fixture.bob))
        assertEquals(emptyList(), store().pending(fixture.alice, fixture.aliceDevice))
        owner.userId.value = fixture.alice
        metadata.rows.value = metadata.rows.value - MetadataEntity.OWNER_USER_ID
        assertFalse(store().reserve(fixture.alice, fixture.aliceDevice, fixture.bob))
        assertFailsWith<IllegalStateException> { store().pending(fixture.alice, fixture.aliceDevice) }
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to fixture.alice,
            "mls:direct:birth:${fixture.bob}" to "not-json")
        assertFailsWith<Exception> {
            store().reserve(fixture.alice, fixture.aliceDevice,
                "55555555-5555-5555-5555-555555555555")
        }
        assertFailsWith<Exception> { store().pending(fixture.alice, fixture.aliceDevice) }
    }

    @Test
    fun pendingLimitNeverOverwritesExistingPeerOrAllowsUnboundedRpcReplay() = runTest {
        val peers = (1..100).map { index ->
            val hex = index.toString(16)
            "${hex.padStart(8, '0')}-0000-4000-8000-${hex.padStart(12, '0')}"
        }
        peers.forEach { assertTrue(store().reserve(fixture.alice, fixture.aliceDevice, it)) }
        val other = "ffffffff-0000-4000-8000-ffffffffffff"
        assertFalse(store().reserve(fixture.alice, fixture.aliceDevice, other))
        assertTrue(store().reserve(fixture.alice, fixture.aliceDevice, peers.first()))
        assertEquals(100, store().pending(fixture.alice, fixture.aliceDevice).size)
        assertTrue(store().complete(fixture.alice, fixture.aliceDevice, peers.first()))
        assertTrue(store().reserve(fixture.alice, fixture.aliceDevice, other))
    }
}
