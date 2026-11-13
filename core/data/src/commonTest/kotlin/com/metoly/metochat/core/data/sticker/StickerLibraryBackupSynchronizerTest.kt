@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import com.metoly.metochat.core.database.entity.StickerPackEntity
import com.metoly.metochat.core.database.entity.StickerPackItemEntity
import com.metoly.metochat.core.model.sticker.StickerBackupDelayReason
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import com.metoly.metochat.core.network.sticker.StickerPackBackupDto
import com.metoly.metochat.core.network.sticker.StickerPackItemBackupDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The synchronizer's behaviour that the status policy cannot describe: which call goes out in which
 * order, what a second device receives, and what happens to a row that cannot be read.
 *
 * The pull timer is one minute here instead of five, so a "device left open" scenario is one
 * `advanceTimeBy` instead of a long wait. Virtual time is advanced in explicit steps — never with
 * `advanceUntilIdle`, which would spin the synchronizer's periodic loop forever.
 */
class StickerLibraryBackupSynchronizerTest {

    private val dispatcher = StandardTestDispatcher()
    private val dao = FakeStickerLibraryDao()
    private val files = FakeLocalFileStore()
    private val remote = FakeStickerLibraryBackupRemote()
    private val owner = FakeLocalDataOwner(FakeLocalDataOwner.USER)
    private val network = FakeNetworkMonitor()
    private val liveUpdates = FakeLiveUpdates()

    @Test
    fun aRemovedStickerWritesItsTombstoneAndLeavesTheObjectToTheServer() = runTest(dispatcher) {
        dao.upsertPack(pack())
        dao.upsertItem(sticker(isDeleted = true, backupPending = true))
        remote.packs[PACK_ID] = packDto()
        remote.items[STICKER_ID] = stickerDto()
        remote.objects[OBJECT_PATH] = bytes

        start()
        runCurrent()

        // P06-062: the tombstone is the deletion. The server drops the item's reference in the same
        // transaction, so the client must not erase the object: doing that is what left registry rows
        // claiming `uploaded` for bytes that were already gone.
        assertEquals(emptyList<String>(), remote.calls.filter { it.startsWith("delete:") })
        assertTrue(remote.deleted.isEmpty(), "a tombstone deletes no object: ${remote.deleted}")
        assertTrue(remote.uploaded.isEmpty(), "a deleted sticker uploads nothing")
        assertTrue(remote.items.getValue(STICKER_ID).isDeleted, "the tombstone reached the backup")
        assertEquals(false, dao.item?.backupPending, "nothing waits for the backup any more")
        assertTrue(
            remote.calls.contains("upsertItem:$STICKER_ID"),
            "the tombstone must still be written: ${remote.calls}",
        )
    }

    @Test
    fun anEvictedStickerFileIsRestoredFromTheBackupInsteadOfBeingUploadedAgain() = runTest(dispatcher) {
        dao.upsertPack(pack())
        // The row says the file is on this device; the file system says it is not.
        dao.upsertItem(sticker(updatedAtMillis = 10L, backupPending = true))
        remote.packs[PACK_ID] = packDto()
        remote.items[STICKER_ID] = stickerDto(updatedAtMillis = 5L)
        remote.objects[OBJECT_PATH] = bytes

        start()
        runCurrent()

        assertEquals(listOf(OBJECT_PATH), remote.downloaded)
        assertTrue(remote.uploaded.isEmpty(), "the account already had these bytes")
        val restored = assertNotNull(dao.item)
        assertTrue(files.contains(restored.uri), "the restored file is on this device")
        assertEquals(bytes.size.toLong(), restored.sizeBytes)
        assertEquals(false, restored.backupPending)
    }

    @Test
    fun aRowOutsideTheAccountIsSkippedWithoutFailingTheWholePass() = runTest(dispatcher) {
        remote.packs[PACK_ID] = packDto()
        remote.items[STICKER_ID] = stickerDto(storagePath = "another-user/$PACK_ID/$STICKER_ID.png")
        remote.objects["another-user/$PACK_ID/$STICKER_ID.png"] = bytes

        start()
        runCurrent()
        // A failure would come back after the two-second retry pause; a skip does not.
        advanceTimeBy(5.seconds)
        runCurrent()

        assertEquals(1, remote.fetchPacksCount, "the pass ran once and succeeded")
        assertTrue(remote.downloaded.isEmpty(), "a path outside the account is never requested")
        assertEquals(null, dao.item)
    }

    @Test
    fun aFailedAttemptIsReportedAsDelayedAndRetriedWithAPause() = runTest(dispatcher) {
        remote.failing = true
        dao.upsertPack(pack(backupPending = true))

        val synchronizer = start()
        runCurrent()
        assertEquals(1, remote.fetchPacksCount)
        assertEquals(
            StickerBackupStatus.Delayed(pendingChanges = 1, reason = StickerBackupDelayReason.Retrying),
            synchronizer.observeBackupStatus().first(),
        )

        advanceTimeBy(2.seconds + 100.milliseconds)
        runCurrent()
        assertEquals(2, remote.fetchPacksCount, "the pause ended in another attempt")
    }

    @Test
    fun anOfflineDeviceReportsItsWaitingChangesAndAsksNothingOfTheServer() = runTest(dispatcher) {
        network.current.value = false
        dao.upsertPack(pack(backupPending = true))
        dao.upsertItem(sticker(backupPending = true))

        val synchronizer = start()
        advanceTimeBy(30.seconds)
        runCurrent()

        assertEquals(0, remote.fetchPacksCount)
        assertEquals(
            StickerBackupStatus.Delayed(pendingChanges = 2, reason = StickerBackupDelayReason.Offline),
            synchronizer.observeBackupStatus().first(),
        )
    }

    @Test
    fun aDeviceLeftOpenReceivesWhatWasChangedOnAnotherOne() = runTest(dispatcher) {
        liveUpdates.current.value = true
        dao.upsertPack(pack())

        start()
        runCurrent()
        assertEquals(1, remote.fetchPacksCount, "initial foreground state must not repeat the start-up pull")

        // Another device adds a sticker; this one is not touched, and nothing else changes here.
        remote.items[STICKER_ID] = stickerDto(updatedAtMillis = 20L)
        remote.objects[OBJECT_PATH] = bytes

        advanceTimeBy(61.seconds)
        runCurrent()

        assertEquals(2, remote.fetchPacksCount, "the periodic pull ran")
        val arrived = assertNotNull(dao.item, "the sticker arrived without a local change")
        assertTrue(files.contains(arrived.uri))
    }

    @Test
    fun aNewOwnerAndAReconnectionEachStartAReconcileExactlyOnce() = runTest(dispatcher) {
        owner.current.value = null

        start()
        runCurrent()
        assertEquals(0, remote.fetchPacksCount, "there is no library to back up while signed out")

        owner.current.value = FakeLocalDataOwner.USER
        runCurrent()
        assertEquals(1, remote.fetchPacksCount)

        network.current.value = false
        runCurrent()
        network.current.value = true
        runCurrent()
        assertEquals(2, remote.fetchPacksCount, "coming back online reconciles once")
    }

    @Test
    fun aPassIsAbandonedWhenTheAccountItWasBackingUpSignsOut() = runTest(dispatcher) {
        dao.upsertPack(pack(backupPending = true))
        val gate = CompletableDeferred<Unit>()
        remote.gate = gate

        val synchronizer = start()
        runCurrent()
        assertEquals(1, remote.fetchPacksCount, "the pass is in flight, waiting for the server")

        // The session ends: the owner is published as null, and the erase follows. The pass must
        // not come back from the network call and write a row that outlives it.
        owner.current.value = null
        runCurrent()

        gate.complete(Unit)
        runCurrent()

        assertTrue(remote.calls.isEmpty(), "nothing reached the account after the sign-out")
        assertEquals(true, dao.pack?.backupPending, "the local row was left exactly as it was")
        assertEquals(
            StickerBackupStatus.BackingUp(pendingChanges = 1),
            synchronizer.observeBackupStatus().first(),
            "an abandoned pass is not a failure: nothing is reported as delayed",
        )

        // The next account picks up where this one stopped, with its own pass.
        remote.gate = null
        owner.current.value = FakeLocalDataOwner.USER
        runCurrent()
        assertEquals(2, remote.fetchPacksCount, "signing back in reconciles again")
        assertEquals(false, dao.pack?.backupPending, "and the pass that is allowed to run finishes")
    }

    @Test
    fun theTimerOnlyTicksWhileTheAppIsInTheForeground() = runTest(dispatcher) {
        dao.upsertPack(pack())

        start()
        runCurrent()
        assertEquals(1, remote.fetchPacksCount, "the start-up pass ran once")

        advanceTimeBy(11.minutes)
        runCurrent()
        assertEquals(1, remote.fetchPacksCount, "a backgrounded app does not wake up to poll")

        liveUpdates.current.value = true
        runCurrent()
        assertEquals(2, remote.fetchPacksCount, "coming to the foreground reconciles once")

        advanceTimeBy(61.seconds)
        runCurrent()
        assertEquals(3, remote.fetchPacksCount, "an app the user keeps open keeps polling")

        liveUpdates.current.value = false
        runCurrent()
        advanceTimeBy(11.minutes)
        runCurrent()
        assertEquals(3, remote.fetchPacksCount, "leaving the foreground stops the timer again")
    }

    @Test
    fun theStatusIsAlreadyCurrentWhenAScreenStartsObserving() = runTest(dispatcher) {
        val synchronizer = start()
        runCurrent()

        // One shared, hot status: the picker, the profile and the sign-out guard read the value
        // this instance already holds instead of each starting their own count query.
        val status = assertIs<StateFlow<StickerBackupStatus>>(synchronizer.observeBackupStatus())

        dao.upsertPack(pack(backupPending = true))
        runCurrent()

        assertEquals(StickerBackupStatus.BackingUp(pendingChanges = 1), status.value)
    }

    @Test
    fun aRetryTurnsTheCardBackToBackingUpBeforeTheAttemptEnds() = runTest(dispatcher) {
        remote.failing = true
        dao.upsertPack(pack(backupPending = true))
        val synchronizer = start()
        runCurrent()
        assertEquals(
            StickerBackupStatus.Delayed(pendingChanges = 1, reason = StickerBackupDelayReason.Retrying),
            synchronizer.observeBackupStatus().first(),
        )

        // The next pass stops at its first read, so what the user sees on the tap can be inspected
        // while the attempt is still running.
        remote.failing = false
        val gate = CompletableDeferred<Unit>()
        remote.gate = gate
        synchronizer.requestBackup()
        runCurrent()

        assertEquals(
            StickerBackupStatus.BackingUp(pendingChanges = 1),
            synchronizer.observeBackupStatus().first(),
            "the card answers the tap instead of looking inert until the attempt is over",
        )

        gate.complete(Unit)
        runCurrent()
        assertEquals(StickerBackupStatus.UpToDate, synchronizer.observeBackupStatus().first())
    }

    @Test
    fun aStickerUnderADeletedPackIsTombstonedWithIt() = runTest(dispatcher) {
        dao.upsertPack(pack(updatedAtMillis = 5L, backupPending = true, isDeleted = true))
        dao.upsertItem(sticker(updatedAtMillis = 1L, backupPending = false))

        start()
        runCurrent()

        // The pack's deletion cascades as a local change: the sticker becomes a pending tombstone
        // whose timestamp is not older than the pack's, so the cloud cannot resurrect it.
        val tombstone = assertNotNull(dao.item)
        assertTrue(tombstone.isDeleted, "the sticker is deleted with its pack")
        assertEquals(5L, tombstone.updatedAtMillis)
        assertEquals(false, tombstone.backupPending, "the tombstone was accepted by the backup")
        assertTrue(assertNotNull(remote.items[STICKER_ID]).isDeleted, "the tombstone reached the backup")
    }

    @Test
    fun aTombstoneWrittenElsewhereNeedsNoStorageCall() = runTest(dispatcher) {
        remote.packs[PACK_ID] = packDto()
        remote.items[STICKER_ID] = stickerDto().copy(isDeleted = true)

        start()
        runCurrent()
        advanceTimeBy(5.seconds)
        runCurrent()

        // Nothing to delete, nothing to download, and no failure to retry: a tombstone in the
        // account means its object is gone already.
        assertTrue(remote.calls.none { it.startsWith("delete:") }, "no storage request: ${remote.calls}")
        assertTrue(remote.downloaded.isEmpty())
        assertEquals(1, remote.fetchPacksCount)
        assertEquals(null, dao.item)
    }

    @Test
    fun aFormatThisBuildCannotShowIsSkippedWithoutFailingThePass() = runTest(dispatcher) {
        remote.packs[PACK_ID] = packDto()
        remote.items[STICKER_ID] = stickerDto().copy(mimeType = "image/avif")
        remote.objects[OBJECT_PATH] = bytes

        start()
        runCurrent()
        advanceTimeBy(5.seconds)
        runCurrent()

        assertEquals(1, remote.fetchPacksCount, "the pass ran once and succeeded")
        assertTrue(remote.downloaded.isEmpty(), "nothing unreadable is fetched")
        assertEquals(null, dao.item)
    }

    private fun TestScope.start() = StickerLibraryBackupSynchronizer(
        dao = dao,
        files = files,
        remote = remote,
        owner = owner,
        network = network,
        liveUpdates = liveUpdates,
        applicationScope = backgroundScope,
        pullInterval = 1.minutes,
    )

    private fun pack(
        updatedAtMillis: Long = 1L,
        backupPending: Boolean = false,
        isDeleted: Boolean = false,
    ) = StickerPackEntity(
        id = PACK_ID,
        name = "Faces",
        createdAtMillis = 1L,
        updatedAtMillis = updatedAtMillis,
        isDeleted = isDeleted,
        backupPending = backupPending,
    )

    private fun packDto() = StickerPackBackupDto(
        id = PACK_ID,
        userId = FakeLocalDataOwner.USER,
        name = "Faces",
        createdAtMillis = 1L,
        updatedAtMillis = 1L,
        isDeleted = false,
    )

    private fun sticker(
        updatedAtMillis: Long = 1L,
        isDeleted: Boolean = false,
        backupPending: Boolean = false,
    ) = StickerPackItemEntity(
        id = STICKER_ID,
        packId = PACK_ID,
        name = "wave",
        // Deliberately not seeded: the row claims a file the file system does not have.
        uri = "$STICKER_DIRECTORY/$PACK_ID/$STICKER_ID.png",
        mimeType = "image/png",
        sizeBytes = bytes.size.toLong(),
        position = 0,
        updatedAtMillis = updatedAtMillis,
        isDeleted = isDeleted,
        backupPending = backupPending,
    )

    private fun stickerDto(
        updatedAtMillis: Long = 1L,
        storagePath: String = OBJECT_PATH,
    ) = StickerPackItemBackupDto(
        id = STICKER_ID,
        userId = FakeLocalDataOwner.USER,
        packId = PACK_ID,
        name = "wave",
        storagePath = storagePath,
        mimeType = "image/png",
        sizeBytes = bytes.size.toLong(),
        position = 0,
        updatedAtMillis = updatedAtMillis,
        isDeleted = false,
    )

    private companion object {
        const val PACK_ID = "pack-1"
        const val STICKER_ID = "sticker-1"
        const val STICKER_DIRECTORY = "/files/stickers"
        val OBJECT_PATH = "${FakeLocalDataOwner.USER}/$PACK_ID/$STICKER_ID.png"
        val bytes = byteArrayOf(1, 2, 3)
    }
}
