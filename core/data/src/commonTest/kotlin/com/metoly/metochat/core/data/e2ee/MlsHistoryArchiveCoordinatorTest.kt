@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.HistoryErasureStatus
import com.metoly.metochat.core.model.message.MessageError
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
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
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
        var loseDeleteReplyOnce = false
        var refuseDeletes = 0
        var hideKeyId = false
        var manifestRow: MlsHistoryBackupManifestDto? = null
        var onRead: () -> Unit = {}
        val rows = mutableMapOf<String, MlsHistoryBackupRecordDto>()
        val tombstones = mutableSetOf<String>()
        override suspend fun keyId(deviceId: String): String? =
            (if (hideKeyId) null else savedKeyId).also { onRead() }
        override suspend fun manifest(deviceId: String, conversationId: String): MlsHistoryBackupManifestDto? =
            manifestRow.also { onRead() }
        override suspend fun putManifest(deviceId: String, conversationId: String, previousId: String?,
            manifest: MlsHistoryBackupManifestDto,
        ) {
            check(rows.size == manifest.recordCount) { "Uncommitted archive" }
            check(manifestRow?.manifestId == previousId) { "Stale manifest CAS" }
            check(manifestRow == null || manifestRow?.manifestId != manifest.manifestId ||
                manifestRow == manifest && manifestRow?.invalidatedAt == null) { "Same ID, different bytes" }
            manifestRow = manifest
            if (loseManifestReplyOnce) { loseManifestReplyOnce = false; error("Lost manifest reply") }
        }
        override suspend fun put(deviceId: String, conversationId: String,
            row: MlsHistoryBackupRecordDto, keyId: String,
        ) {
            check(savedKeyId == null || savedKeyId == keyId) { "Wrong recovery key" }
            check(row.messageId !in tombstones) { "Deleted archive record" }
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
        override suspend fun deletedIds(deviceId: String, conversationId: String,
            messageIds: List<String>,
        ): Set<String> = messageIds.filterTo(mutableSetOf()) { it in tombstones }.also { onRead() }

        override suspend fun delete(deviceId: String, conversationId: String,
            messageIds: List<String>, previousId: String?, nextManifest: MlsHistoryBackupManifestDto?,
        ): Int {
            if (refuseDeletes > 0) { refuseDeletes--; error("Network unavailable before delete") }
            check(manifestRow?.manifestId == previousId) { "Stale delete CAS" }
            val removed = messageIds.count { it in rows }
            if (nextManifest != null) {
                check(manifestRow != null && removed > 0 &&
                    nextManifest.manifestId != previousId &&
                    nextManifest.recordCount == rows.size - removed) { "Incomplete delete manifest" }
            }
            messageIds.forEach { tombstones.add(it); rows.remove(it) }
            if (removed > 0) {
                manifestRow = nextManifest ?: manifestRow?.copy(invalidatedAt =
                    Instant.parse("2026-11-04T12:00:00Z"))
            }
            if (loseDeleteReplyOnce) { loseDeleteReplyOnce = false; error("Lost delete reply") }
            return removed
        }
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
    fun completeArchiveOverFiveHundredMessagesPagesAfterAuthenticatingEveryRow(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        repeat(501) { index ->
            val id = "77777777-7777-4777-8777-${index.toString().padStart(12, '0')}"
            source.seedCompleted(completed(id, "archived $index", timestamp + index.seconds)
                .copy(deliveryOrder = index.toLong() + 1))
        }
        val relay = Remote()
        val keys = KeyStore()
        MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice }).backfill(chat)
        val newStore = FakeMlsApplicationStore(alice, newDevice, groupId).apply { localGroup = false }
        val archive = MlsHistoryArchiveCoordinator(newStore, relay, keys, owner, { newDevice })
        val remote = FakeMlsApplicationRemote(alice, groupId)
        val canSend: suspend (String, String) -> Boolean = { _, _ -> false }
        val service = MlsApplicationMessages(newStore, remote,
            MlsApplicationDelivery(newStore, remote, owner, canSend), owner, backgroundScope,
            canSend, archive = archive)
        val timelines = mutableListOf<MessageTimeline>()
        backgroundScope.launch {
            service.observe(ConversationId(chat), MutableSharedFlow<Unit>(), MutableStateFlow(true)).collect { result ->
                if (result is AppResult.Success) timelines += result.data
            }
        }
        runCurrent()
        val firstPage = timelines.last()
        assertEquals(100, firstPage.messages.size)
        assertTrue(firstPage.hasOlderMessages)
        assertTrue(firstPage.messages.all { it.isRecoveredArchive })
        repeat(5) { step ->
            assertEquals(AppResult.Success(Unit), service.loadOlder(chat))
            runCurrent()
            assertEquals(minOf(100 * (step + 2), 501), timelines.last().messages.size)
        }
        assertEquals(501, timelines.last().messages.map { it.id.value }.distinct().size)
        assertTrue(!timelines.last().hasOlderMessages)
        assertEquals("archived 0", (timelines.last().messages.last().content as MessageContent.Text).body)
        assertTrue(!newStore.hasLocalGroup(alice, chat), "recovery is not an MLS membership grant")

        // A later Welcome permits live native history, but cannot replace or authorize the
        // already paged pre-join archive. A refresh must retain those 501 read-only rows.
        newStore.localGroup = true
        val latest = "77777777-7777-4777-8777-000000000501"
        newStore.seedCompleted(completed(latest, "new live row", timestamp + 501.seconds)
            .copy(senderDeviceId = newDevice, deliveryOrder = 502))
        service.nativeGroupJoined(alice, chat)
        runCurrent()
        assertEquals(502, timelines.last().messages.size)
        assertEquals(latest, timelines.last().messages.first().id.value)
        assertTrue(!timelines.last().messages.first().isRecoveredArchive)
        assertEquals(501, timelines.last().messages.count { it.isRecoveredArchive })

        // An authenticated first page must NEVER render if any later archive row is withheld.
        relay.rows.remove("77777777-7777-4777-8777-000000000000")
        assertFailsWith<MlsHistoryArchiveRejected> { archive.recover(chat) }
        val nextStore = FakeMlsApplicationStore(alice, newDevice, groupId).apply { localGroup = false }
        val nextArchive = MlsHistoryArchiveCoordinator(nextStore, relay, keys, owner, { newDevice })
        val nextService = MlsApplicationMessages(nextStore, remote,
            MlsApplicationDelivery(nextStore, remote, owner, canSend), owner, backgroundScope,
            canSend, archive = nextArchive)
        val unverified = mutableListOf<MessageTimeline>()
        backgroundScope.launch {
            nextService.observe(ConversationId(chat), MutableSharedFlow<Unit>(), MutableStateFlow(true))
                .collect { if (it is AppResult.Success) unverified += it.data }
        }
        runCurrent()
        assertTrue(unverified.none { it.messages.any { row -> row.isRecoveredArchive } })
    }

    @Test
    fun nativeHideRemovesCachedRecoveryAndColdStartFiltersTheLocalHiddenRecord(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "hide this"))
        source.seedCompleted(completed(second, "keep this", timestamp + 1.seconds)
            .copy(deliveryOrder = 2))
        val relay = Remote()
        val keys = KeyStore()
        val archive = MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice })
        archive.backfill(chat)
        val remote = FakeMlsApplicationRemote(alice, groupId)
        val canSend: suspend (String, String) -> Boolean = { _, _ -> false }
        fun service() = MlsApplicationMessages(source, remote,
            MlsApplicationDelivery(source, remote, owner, canSend), owner, backgroundScope,
            canSend, archive = archive)
        val current = service()
        val timelines = mutableListOf<MessageTimeline>()
        backgroundScope.launch {
            current.observe(ConversationId(chat), MutableSharedFlow<Unit>(), MutableStateFlow(true))
                .collect { if (it is AppResult.Success) timelines += it.data }
        }
        runCurrent()
        assertEquals(setOf(first, second), timelines.last().messages.map { it.id.value }.toSet())
        assertEquals(AppResult.Success(Unit), current.hideForMe(listOf(first)))
        assertTrue(first in relay.tombstones, "Success requires a confirmed backup tombstone")
        runCurrent()
        assertEquals(listOf(second), timelines.last().messages.map { it.id.value })

        // Native masking persists across restarts; the archive erasure is an independent
        // owner-only transaction, so a fresh installation also omits this record.
        val resumed = service()
        val reopened = mutableListOf<MessageTimeline>()
        backgroundScope.launch {
            resumed.observe(ConversationId(chat), MutableSharedFlow<Unit>(), MutableStateFlow(true))
                .collect { if (it is AppResult.Success) reopened += it.data }
        }
        runCurrent()
        assertTrue(reopened.isNotEmpty())
        assertTrue(reopened.all { page -> page.messages.none { it.id.value == first } })
        assertEquals(listOf(second), archive.recover(chat)?.map { it.messageId })
        assertTrue(first in relay.tombstones)
        val fresh = MlsHistoryArchiveCoordinator(FakeMlsApplicationStore(alice, newDevice, groupId)
            .apply { localGroup = false }, relay, keys, owner, { newDevice })
        assertEquals(listOf(second), fresh.recover(chat)?.map { it.messageId })
    }

    @Test
    fun existingManifestWithWithheldServerKeyCannotMintANewRecoveryKey(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "preserve the old key"))
        val relay = Remote()
        MlsHistoryArchiveCoordinator(source, relay, KeyStore(), owner, { senderDevice }).backfill(chat)
        val replacement = KeyStore()
        relay.hideKeyId = true
        assertFailsWith<MlsHistoryArchiveUnavailable> {
            MlsHistoryArchiveCoordinator(source, relay, replacement, owner, { senderDevice }).backfill(chat)
        }
        assertNull(replacement.key)
        assertEquals(1, relay.manifestRow?.recordCount)
    }

    @Test
    fun offlineHideCommitsLocallyButReportsPendingUntilForegroundTombstone(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "offline hide"))
        val relay = Remote()
        val keys = KeyStore()
        val archive = MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice })
        archive.backfill(chat)
        val remote = FakeMlsApplicationRemote(alice, groupId)
        val canSend: suspend (String, String) -> Boolean = { _, _ -> false }
        val service = MlsApplicationMessages(source, remote,
            MlsApplicationDelivery(source, remote, owner, canSend), owner, backgroundScope,
            canSend, archive = archive)
        backgroundScope.launch {
            service.observe(ConversationId(chat), MutableSharedFlow<Unit>(), MutableStateFlow(true)).collect { }
        }
        runCurrent()

        assertEquals(AppResult.Failure(MessageError.ArchiveErasurePending),
            service.hideForMe(listOf(first), remoteAvailable = false))
        assertTrue(source.authenticatedRecord(alice, chat, first)?.isHidden == true)
        assertTrue(relay.tombstones.isEmpty(), "Local hide is not remote confirmation")
        assertTrue(first in relay.rows)
        assertEquals(HistoryErasureStatus.Pending, archive.erasureStatus(chat, online = false))
        assertEquals(HistoryErasureStatus.Pending, archive.erasureStatus(chat, online = true))
        val restarted = MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice })
        assertEquals(HistoryErasureStatus.Pending, restarted.erasureStatus(chat, online = false),
            "The pending status comes from the native flag, not an in-memory UI cache")
        restarted.backfill(chat) // Simulated foreground pass after reconnect/restart.
        assertEquals(HistoryErasureStatus.ServerConfirmed, archive.erasureStatus(chat, online = true))
        assertEquals(HistoryErasureStatus.Pending, archive.erasureStatus(chat, online = false),
            "An offline check cannot renew the earlier server confirmation")
        assertTrue(first in relay.tombstones)
        assertTrue(first !in relay.rows)
        val fresh = MlsHistoryArchiveCoordinator(FakeMlsApplicationStore(alice, newDevice, groupId)
            .apply { localGroup = false }, relay, keys, owner, { newDevice })
        assertTrue(fresh.recover(chat)?.isEmpty() == true)
    }

    @Test
    fun rejectedDeleteIsPendingAfterLocalMaskAndCanRetryOnNextForeground(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "temporary server outage"))
        val relay = Remote()
        val archive = MlsHistoryArchiveCoordinator(source, relay, KeyStore(), owner, { senderDevice })
        archive.backfill(chat)
        val remote = FakeMlsApplicationRemote(alice, groupId)
        val canSend: suspend (String, String) -> Boolean = { _, _ -> false }
        val service = MlsApplicationMessages(source, remote,
            MlsApplicationDelivery(source, remote, owner, canSend), owner, backgroundScope,
            canSend, archive = archive)
        backgroundScope.launch {
            service.observe(ConversationId(chat), MutableSharedFlow<Unit>(), MutableStateFlow(true)).collect { }
        }
        runCurrent()

        relay.refuseDeletes = 3
        assertEquals(AppResult.Failure(MessageError.ArchiveErasurePending),
            service.hideForMe(listOf(first)))
        assertTrue(source.authenticatedRecord(alice, chat, first)?.isHidden == true)
        assertTrue(first in relay.rows && first !in relay.tombstones)
        assertEquals(HistoryErasureStatus.Pending, archive.erasureStatus(chat, online = true))
        archive.backfill(chat)
        assertEquals(HistoryErasureStatus.ServerConfirmed, archive.erasureStatus(chat, online = true))
        assertTrue(first in relay.tombstones && first !in relay.rows)
    }

    @Test
    fun accountSwitchWhileCheckingTombstonesCannotDeleteUnderOtherAccount(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "account switching"))
        val relay = Remote()
        val archive = MlsHistoryArchiveCoordinator(source, relay, KeyStore(), owner, { senderDevice })
        archive.backfill(chat)
        val remote = FakeMlsApplicationRemote(alice, groupId)
        val canSend: suspend (String, String) -> Boolean = { _, _ -> false }
        val service = MlsApplicationMessages(source, remote,
            MlsApplicationDelivery(source, remote, owner, canSend), owner, backgroundScope,
            canSend, archive = archive)
        backgroundScope.launch {
            service.observe(ConversationId(chat), MutableSharedFlow<Unit>(), MutableStateFlow(true)).collect { }
        }
        runCurrent()
        relay.onRead = { owner.userId.value = bob }

        assertFailsWith<CancellationException> { service.hideForMe(listOf(first)) }
        assertTrue(source.authenticatedRecord(alice, chat, first)?.isHidden == true)
        assertTrue(relay.tombstones.isEmpty())
        assertTrue(first in relay.rows)
    }

    @Test
    fun emptyChatHasNoBackupErasureStatusEvenWithoutAnInstallationIdentifier(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        val relay = Remote()
        val archive = MlsHistoryArchiveCoordinator(source, relay, KeyStore(), owner,
            deviceId = { error("Installation identity unavailable") })
        source.localGroup = false
        assertEquals(HistoryErasureStatus.NotApplicable, archive.erasureStatus(chat, online = true))
        source.localGroup = true
        assertEquals(HistoryErasureStatus.NotApplicable, archive.erasureStatus(chat, online = true))
        source.seedCompleted(completed(first, "to hide"))
        source.hideForMe(alice, chat, listOf(first))
        assertFailsWith<IllegalStateException> { archive.erasureStatus(chat, online = true) }
        assertTrue(relay.tombstones.isEmpty(), "A missing device ID must not confirm a real erasure")
    }

    @Test
    fun erasureStatusNeedsAProtectedHideAndRejectsPartialServerReadback(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "first"))
        source.seedCompleted(completed(second, "second", timestamp + 1.seconds).copy(deliveryOrder = 2))
        val relay = Remote()
        val archive = MlsHistoryArchiveCoordinator(source, relay, KeyStore(), owner, { senderDevice })
        assertEquals(HistoryErasureStatus.NotApplicable, archive.erasureStatus(chat, online = true))
        source.hideForMe(alice, chat, listOf(first, second))
        assertEquals(HistoryErasureStatus.Pending, archive.erasureStatus(chat, online = false))
        relay.tombstones += first // Simulate an incomplete multi-row server acknowledgement.
        assertEquals(HistoryErasureStatus.Pending, archive.erasureStatus(chat, online = true))
        relay.tombstones += second
        assertEquals(HistoryErasureStatus.ServerConfirmed, archive.erasureStatus(chat, online = true))
        relay.rows[first] = MlsHistoryBackupRecordDto(first, timestamp, "nonce", "old ciphertext")
        assertEquals(HistoryErasureStatus.Pending, archive.erasureStatus(chat, online = true),
            "A tombstone plus a still-readable current record is not confirmation")
    }

    @Test
    fun statusReadDuringAccountSwitchNeverConfirmsThePreviousOwnersErase(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "owner switch before status"))
        source.hideForMe(alice, chat, listOf(first))
        val relay = Remote().apply { tombstones += first }
        val archive = MlsHistoryArchiveCoordinator(source, relay, KeyStore(), owner, { senderDevice })
        val remote = FakeMlsApplicationRemote(alice, groupId)
        val canSend: suspend (String, String) -> Boolean = { _, _ -> false }
        val service = MlsApplicationMessages(source, remote,
            MlsApplicationDelivery(source, remote, owner, canSend), owner, backgroundScope,
            canSend, archive = archive)
        relay.onRead = { owner.userId.value = bob }

        assertEquals(HistoryErasureStatus.Unavailable,
            service.historyErasureStatus(chat, online = true))
        assertEquals(bob, owner.userId.value)
    }

    @Test
    fun anUnhiddenOrUnknownNativeIdCannotEraseOwnerArchiveHistory(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "still visible"))
        val relay = Remote()
        val archive = MlsHistoryArchiveCoordinator(source, relay, KeyStore(), owner, { senderDevice })
        archive.backfill(chat)
        val existing = assertNotNull(relay.manifestRow)
        assertFailsWith<MlsHistoryArchiveRejected> { archive.eraseHidden(chat, listOf(first)) }
        assertFailsWith<MlsHistoryArchiveRejected> { archive.eraseHidden(chat, listOf(second)) }
        assertTrue(relay.tombstones.isEmpty())
        assertEquals(existing, relay.manifestRow)
        assertEquals(setOf(first), relay.rows.keys)
    }

    @Test
    fun hideBeforeFirstBackupIsTombstonedWithoutCreatingAnArchiveKey(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "hide before backup"))
        source.seedCompleted(completed(second, "keep", timestamp + 1.seconds))
        val relay = Remote()
        val keys = KeyStore()
        val archive = MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice })
        source.hideForMe(alice, chat, listOf(first))
        archive.eraseHidden(chat, listOf(first))
        assertNull(relay.savedKeyId)
        assertNull(keys.key)
        assertTrue(first in relay.tombstones)
        archive.backfill(chat)
        assertEquals(setOf(second), relay.rows.keys)
        assertEquals(listOf(second), archive.recover(chat)?.map { it.messageId })
    }

    @Test
    fun hidingFinalRowPublishesAnAuthenticatedEmptyManifest(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "last row"))
        val relay = Remote()
        val keys = KeyStore()
        val archive = MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice })
        archive.backfill(chat)
        source.hideForMe(alice, chat, listOf(first))
        archive.eraseHidden(chat, listOf(first))
        assertTrue(relay.rows.isEmpty())
        assertEquals(0, relay.manifestRow?.recordCount)
        assertNull(relay.manifestRow?.invalidatedAt)
        assertEquals(emptyList(), archive.recover(chat))
        assertEquals(emptyList(), MlsHistoryArchiveCoordinator(
            FakeMlsApplicationStore(alice, newDevice, groupId).apply { localGroup = false },
            relay, keys, owner, { newDevice },
        ).recover(chat))
    }

    @Test
    fun offlineLastRowHideRetriesFromNativeIndexAndLostDeleteReplyIsReadBack(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "hide offline"))
        val relay = Remote()
        val keys = KeyStore()
        val archive = MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice })
        archive.backfill(chat)
        source.hideForMe(alice, chat, listOf(first))
        relay.refuseDeletes = 3
        assertFailsWith<Exception> { archive.eraseHidden(chat, listOf(first)) }
        assertTrue(first in relay.rows)
        assertEquals(1, relay.manifestRow?.recordCount)
        relay.loseDeleteReplyOnce = true
        archive.backfill(chat) // Even with zero visible native rows, the durable hide is retried.
        assertTrue(first in relay.tombstones)
        assertEquals(0, relay.manifestRow?.recordCount)
        assertEquals(emptyList(), archive.recover(chat))
    }

    @Test
    fun missingArchiveKeyInvalidatesRecoveryUntilKeyHolderRepairs(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "remove"))
        source.seedCompleted(completed(second, "retain", timestamp + 1.seconds))
        val relay = Remote()
        val keys = KeyStore()
        val archive = MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice })
        archive.backfill(chat)
        source.hideForMe(alice, chat, listOf(first))
        MlsHistoryArchiveCoordinator(source, relay, KeyStore(), owner, { senderDevice })
            .eraseHidden(chat, listOf(first))
        assertTrue(first in relay.tombstones)
        assertNotNull(relay.manifestRow?.invalidatedAt)
        val fresh = MlsHistoryArchiveCoordinator(FakeMlsApplicationStore(alice, newDevice, groupId)
            .apply { localGroup = false }, relay, keys, owner, { newDevice })
        assertFailsWith<MlsHistoryArchiveRejected> { fresh.recover(chat) }
        archive.backfill(chat)
        assertNull(relay.manifestRow?.invalidatedAt)
        assertEquals(listOf(second), fresh.recover(chat)?.map { it.messageId })
    }

    @Test
    fun maliciousReplayOfAnOldValidManifestStillNeedsAnIndependentFreshnessCheckpoint(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "old ciphertext"))
        val relay = Remote()
        val keys = KeyStore()
        val archive = MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice })
        archive.backfill(chat)
        val oldManifest = assertNotNull(relay.manifestRow)
        val oldRow = relay.rows.getValue(first)
        source.hideForMe(alice, chat, listOf(first))
        archive.eraseHidden(chat, listOf(first))
        assertEquals(emptyList(), archive.recover(chat))
        // A compromised relay can replay BOTH older authenticated bytes. The tombstone and
        // SQL CAS protect honest-server erasure, NOT a server that lies about past state.
        relay.rows[first] = oldRow
        relay.manifestRow = oldManifest
        val fresh = MlsHistoryArchiveCoordinator(FakeMlsApplicationStore(alice, newDevice, groupId)
            .apply { localGroup = false }, relay, keys, owner, { newDevice })
        assertEquals(listOf(first), fresh.recover(chat)?.map { it.messageId },
            "R04 remains open until a separate monotonic freshness checkpoint exists")
    }

    @Test
    fun anAlreadyOpenFreshDeviceDropsCachedHistoryAfterAnotherDeviceInvalidatesIt(): Unit = runTest {
        val owner = FakeLocalDataOwner(alice)
        val source = FakeMlsApplicationStore(alice, senderDevice, groupId)
        source.seedCompleted(completed(first, "remove remotely"))
        val relay = Remote()
        val keys = KeyStore()
        val old = MlsHistoryArchiveCoordinator(source, relay, keys, owner, { senderDevice })
        old.backfill(chat)
        val newStore = FakeMlsApplicationStore(alice, newDevice, groupId).apply { localGroup = false }
        val fresh = MlsHistoryArchiveCoordinator(newStore, relay, keys, owner, { newDevice })
        val remote = FakeMlsApplicationRemote(alice, groupId)
        val canSend: suspend (String, String) -> Boolean = { _, _ -> false }
        val service = MlsApplicationMessages(newStore, remote,
            MlsApplicationDelivery(newStore, remote, owner, canSend), owner, backgroundScope,
            canSend, archive = fresh)
        val timelines = mutableListOf<MessageTimeline>()
        backgroundScope.launch {
            service.observe(ConversationId(chat), MutableSharedFlow<Unit>(), MutableStateFlow(true))
                .collect { if (it is AppResult.Success) timelines += it.data }
        }
        runCurrent()
        assertEquals(listOf(first), timelines.last().messages.map { it.id.value })
        source.hideForMe(alice, chat, listOf(first))
        MlsHistoryArchiveCoordinator(source, relay, KeyStore(), owner, { senderDevice })
            .eraseHidden(chat, listOf(first))
        assertNotNull(relay.manifestRow?.invalidatedAt)
        advanceTimeBy(45_000)
        runCurrent()
        assertTrue(timelines.last().messages.isEmpty(), "Invalidated cache must not remain visible")
        old.backfill(chat)
        assertEquals(0, relay.manifestRow?.recordCount)
        advanceTimeBy(45_000)
        runCurrent()
        assertTrue(timelines.last().messages.isEmpty())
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
