@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.fake.ImmediateTransactions
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.uuid.Uuid
import kotlinx.coroutines.test.runTest

internal class MlsBootstrapIntentStoreTest {
    private val fixture = MlsWelcomeTestFixture
    private val owner = FakeLocalDataOwner(fixture.alice)
    private val metadata = FakeMetadataDao().also {
        it.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to fixture.alice)
    }
    private fun store() = RoomMlsBootstrapIntentStore(metadata, ImmediateTransactions, owner)

    @Test
    fun firstReservationIsDurableBeforeAnyClaimAndSurvivesRestart() = runTest {
        val reserved = assertNotNull(store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, null))
        assertEquals(reserved, Uuid.parse(reserved).toString())
        assertEquals(reserved, store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, null))
        assertEquals(reserved, store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, reserved))
        assertEquals(MlsBootstrapIntent(fixture.alice, fixture.aliceDevice, reserved),
            kotlinx.serialization.json.Json.decodeFromString<MlsBootstrapIntent>(
                assertNotNull(metadata.rows.value["mls:bootstrap:${fixture.conversation}"])))
    }

    @Test
    fun conflictingSenderOrPreparedNativeWelcomeCannotReplaceClaimedId() = runTest {
        val reserved = assertNotNull(store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, null))
        assertNull(store().reserve(fixture.alice, fixture.conversation, fixture.tablet, null))
        val different = if (reserved == fixture.bootstrap) "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb" else fixture.bootstrap
        assertNull(store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, different))
        assertNull(store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, "not-a-uuid"))
        assertEquals(reserved, store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, null))
    }

    @Test
    fun nativeOutboxCanRestoreOnlyAMissingMatchingIntent() = runTest {
        assertEquals(fixture.bootstrap,
            store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, fixture.bootstrap))
        assertEquals(fixture.bootstrap,
            store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, null))
    }

    @Test
    fun coldStartRetriesOnlyTheExactOwnerAndDeviceAndCompletesOnceActivated() = runTest {
        val id = assertNotNull(store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, null))
        assertEquals(listOf(MlsPendingBootstrap(fixture.conversation, id)),
            store().pending(fixture.alice, fixture.aliceDevice))
        assertEquals(emptyList(), store().pending(fixture.alice, fixture.tablet))
        assertEquals(emptyList(), store().pending(fixture.bob, fixture.aliceDevice))
        assertEquals(false, store().complete(fixture.alice, fixture.conversation, fixture.tablet, id))
        assertEquals(false, store().complete(fixture.alice, fixture.conversation, fixture.aliceDevice,
            "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"))
        assertEquals(true, store().complete(fixture.alice, fixture.conversation, fixture.aliceDevice, id))
        assertEquals(true, store().complete(fixture.alice, fixture.conversation, fixture.aliceDevice, id))
        assertEquals(emptyList(), store().pending(fixture.alice, fixture.aliceDevice))
    }

    @Test
    fun ownerSwitchMissingMarkerOrCorruptionFailsClosed() = runTest {
        owner.userId.value = fixture.bob
        assertNull(store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, null))
        owner.userId.value = fixture.alice
        metadata.rows.value = emptyMap()
        assertNull(store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, null))
        metadata.rows.value = mapOf(MetadataEntity.OWNER_USER_ID to fixture.alice,
            "mls:bootstrap:${fixture.conversation}" to "not-json")
        assertFailsWith<Exception> {
            store().reserve(fixture.alice, fixture.conversation, fixture.aliceDevice, null)
        }
    }
}
