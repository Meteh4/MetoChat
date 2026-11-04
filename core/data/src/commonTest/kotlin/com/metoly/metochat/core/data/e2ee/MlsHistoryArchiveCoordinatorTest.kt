@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.network.e2ee.MlsHistoryBackupManifestDto
import com.metoly.metochat.core.network.e2ee.MlsHistoryBackupRecordDto
import com.metoly.metochat.core.network.e2ee.MlsHistoryBackupRemoteDataSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

/** Coordinator fixtures do not attest SQLCipher/OpenMLS, Keychain synchronisation or iOS UI. */
internal class MlsHistoryArchiveCoordinatorTest {
    private val alice = "11111111-1111-1111-1111-111111111111"
    private val bob = "22222222-2222-2222-2222-222222222222"
    private val chat = "33333333-3333-3333-3333-333333333333"
    private val first = "44444444-4444-4444-4444-444444444444"
    private val second = "55555555-5555-5555-5555-555555555555"
    private val third = "66666666-6666-6666-6666-666666666666"
    private val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
    private val senderDevice = "alice-phone-01"
    private val newDevice = "alice-phone-02"
    private val timestamp = Instant.parse("2026-11-01T12:00:00Z")

    private fun completed(id: String, text: String, time: Instant = timestamp): MlsOpenedApplicationMessage =
        MlsOpenedApplicationMessage(
            messageId = id, conversationId = chat, clientId = id,
            senderId = alice, senderDeviceId = senderDevice, groupId = groupId,
            epoch = 1, createdAt = time,
            content = SealedContent.encode(MessageContent.Text(text), SealedContent.Context(chat, id)),
            deliveryOrder = 1,
        )

    private class KeyStore : MlsHistoryArchiveKeyStore {
        var key: ByteArray? = null
        override suspend fun read(ownerId: String): ByteArray? = key?.copyOf()
        override suspend fun add(ownerId: String, key: ByteArray) {
            check(this.key == null) { "Keychain duplicate" }
            this.key = key.copyOf()
        }
    }

    private class Remote : MlsHistoryBackupRemoteDataSource {
        var savedKeyId: String? = null
        var loseReplyOnce = false
        var loseManifestReplyOnce = false
        var manifestRow: MlsHistoryBackupManifestDto? = null
        var onRead: () -> Unit = {}
        val rows = mutableMapOf<String, MlsHistoryBackupRecordDto>()
        override suspend fun keyId(deviceId: String): String? = savedKeyId.also { onRead() }
        override suspend fun manifest(deviceId: String, conversationId: String): MlsHistoryBackupManifestDto? =
            manifestRow.also { onRead() }
        override suspend fun putManifest(deviceId: String, conversationId: String, previousId: String?,
            manifest: MlsHistoryBackupManifestDto,
        ) {
            check(rows.size == manifest.recordCount) { "Uncommitted archive" }
            check(manifestRow?.manifestId == previousId) { "Stale manifest CAS" }
            check(manifestRow == null || manifestRow?.manifestId != manifest.manifestId ||
                manifestRow == manifest) { "Same ID, different bytes" }
            manifestRow = manifest
            if (loseManifestReplyOnce) { loseManifestReplyOnce = false; error("Lost manifest reply") }
        }
        override suspend fun put(deviceId: String, conversationId: String,
            row: MlsHistoryBackupRecordDto, keyId: String,
        ) {
            check(savedKeyId == null || savedKeyId == keyId) { "Wrong recovery key" }
            savedKeyId = keyId
            val old = rows[row.messageId]
            if (old == null) rows[row.messageId] = row
            check(old == null || old == row) { "Different sealed bytes for same message" }
            if (loseReplyOnce) { loseReplyOnce = false; error("Lost reply after write") }
        }
        override suspend fun forIds(deviceId: String, conversationId: String,
            messageIds: List<String>,
        ): List<MlsHistoryBackupRecordDto> = messageIds.mapNotNull(rows::get)
        override suspend fun page(deviceId: String, conversationId: String,
            beforeSentAt: Instant?, beforeId: String?, limit: Int,
        ): List<MlsHistoryBackupRecordDto> = rows.values
            .filter { beforeSentAt == null || it.sentAt < beforeSentAt ||
                it.sentAt == beforeSentAt && it.messageId < beforeId.orEmpty() }
            .sortedWith(compareByDescending<MlsHistoryBackupRecordDto> { it.sentAt }
                .thenByDescending { it.messageId })
            .take(limit)
        override suspend fun delete(deviceId: String, conversationId: String, messageIds: List<String>): Int =
            messageIds.count { rows.remove(it) != null }
    }

    @Test
    fun nativeCompletedHistoryBackfillsAndNewNonMemberCanOnlyReadIt(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "old message"))
        source.seedCompleted(completed(second, "more history", Instant.parse("2026-11-02T12:00:00Z")))
        val keys = KeyStore()
        val relay = Remote()
        val old = MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice })
        old.backfill(chat)
        assertEquals(2, relay.rows.size)
        assertNotNull(relay.savedKeyId)
        val committed = assertNotNull(relay.manifestRow)
        assertEquals(2, committed.recordCount)
        val encrypted = relay.rows.getValue(first)
        assertTrue("old message" !in encrypted.ciphertext)
        val current = FakeMlsApplicationStore(alice, newDevice, groupId).apply { localGroup = false }
        val restored = MlsHistoryArchiveCoordinator(current, relay, keys, owner, { newDevice })
            .recover(chat)
        assertEquals(listOf(second, first), restored?.map { it.messageId })
        assertEquals("old message", (restored?.last()?.toVisibleMessage(chat)?.content as MessageContent.Text).body)
        assertTrue(!current.hasLocalGroup(alice, chat), "archive cannot enroll a new MLS member")
        old.backfill(chat) // Existing ciphertext is authenticated, not re-encrypted on each tick.
        assertEquals(encrypted, relay.rows.getValue(first))
        assertEquals(committed, relay.manifestRow) // An unchanged inventory is not re-encrypted.
    }

    @Test
    fun laterInstallationExtendsCommittedHistoryWithoutDiscardingPreJoinRecords(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val keys = KeyStore()
        val relay = Remote()
        val old = FakeMlsApplicationStore(alice, senderDevice, groupId)
        old.seedCompleted(completed(first, "before new installation"))
        MlsHistoryArchiveCoordinator(old, relay, keys, owner, { senderDevice }).backfill(chat)
        val firstSnapshot = assertNotNull(relay.manifestRow)
        val newer = FakeMlsApplicationStore(alice, newDevice, groupId)
        newer.seedCompleted(completed(third, "only new installation", timestamp + 2.hours)
            .copy(senderDeviceId = newDevice, deliveryOrder = 3))
        MlsHistoryArchiveCoordinator(newer, relay, keys, owner, { newDevice }).backfill(chat)
        assertEquals(2, relay.rows.size)
        assertEquals(2, relay.manifestRow?.recordCount)
        assertTrue(relay.manifestRow?.manifestId != firstSnapshot.manifestId)
        assertEquals(listOf(third, first), MlsHistoryArchiveCoordinator(newer, relay, keys,
            owner, { newDevice }).recover(chat)?.map { it.messageId })
    }

    @Test
    fun partialOrWithheldArchiveCannotRenderPreMutationHistory(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "original text"))
        val event = completed(second, "unused", Instant.parse("2026-11-02T12:00:00Z"))
        source.seedCompleted(event.copy(content = SealedContent.encode(
            MessageContent.Retraction(com.metoly.metochat.core.model.message.MessageId(first)),
            SealedContent.Context(chat, second)), deliveryOrder = 2))
        val relay = Remote()
        val keys = KeyStore()
        val coordinator = MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice })
        coordinator.backfill(chat)
        val committed = assertNotNull(relay.manifestRow)
        assertEquals(2, committed.recordCount)
        val restored = assertNotNull(coordinator.recover(chat))
        assertEquals(MessageContent.Deleted,
            MlsMessageMutationProjection.fromArchive(alice, chat, restored).single().content)
        relay.rows.remove(second) // The relay omits the retraction but serves the old inventory.
        assertFailsWith<MlsHistoryArchiveRejected> { coordinator.recover(chat) }
        relay.manifestRow = null // Uploaded but not committed is never displayed.
        assertNull(coordinator.recover(chat))
        assertTrue(relay.rows.containsKey(first))
    }

    @Test
    fun lostWriteReplyReadsBackExactRecordBeforeRetrying(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "confirmed despite lost reply"))
        val relay = Remote().apply { loseReplyOnce = true; loseManifestReplyOnce = true }
        val coordinator = MlsHistoryArchiveCoordinator(source, relay, KeyStore(), owner, { senderDevice })
        coordinator.backfill(chat)
        assertEquals(1, relay.rows.size)
        val committed = assertNotNull(relay.manifestRow)
        coordinator.backfill(chat)
        assertEquals(1, relay.rows.size)
        assertEquals(committed, relay.manifestRow)
    }

    @Test
    fun wrongMissingOrTamperedKeyAndForeignTimestampFailClosed(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "do not expose without key"))
        val relay = Remote()
        val keys = KeyStore()
        val coordinator = MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice })
        assertNull(coordinator.recover(chat))
        assertNull(keys.key, "a new installer may not create a key just to read an empty archive")
        coordinator.backfill(chat)
        val otherKeys = KeyStore()
        val foreign = MlsHistoryArchiveCoordinator(source, relay, otherKeys, owner, { newDevice })
        assertFailsWith<MlsHistoryArchiveUnavailable> { foreign.recover(chat) }
        assertNull(otherKeys.key)
        relay.rows[first] = relay.rows.getValue(first).copy(sentAt = Instant.parse("2026-10-01T12:00:00Z"))
        assertFailsWith<MlsHistoryArchiveRejected> { coordinator.recover(chat) }
        relay.rows[first] = relay.rows.getValue(first).copy(sentAt = timestamp,
            ciphertext = "A".repeat(52))
        assertFailsWith<MlsHistoryArchiveRejected> { coordinator.recover(chat) }
        keys.key = ByteArray(32) { 2 }
        assertFailsWith<MlsHistoryArchiveUnavailable> { coordinator.recover(chat) }
    }

    @Test
    fun ownerSwitchDuringServerReadCannotPublishOldHistory(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "account-bound"))
        val relay = Remote()
        val keys = KeyStore()
        MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice }).backfill(chat)
        relay.onRead = { owner.userId.value = bob }
        assertFailsWith<CancellationException> {
            MlsHistoryArchiveCoordinator(source, relay, keys, owner, { newDevice }).recover(chat)
        }
    }

}
