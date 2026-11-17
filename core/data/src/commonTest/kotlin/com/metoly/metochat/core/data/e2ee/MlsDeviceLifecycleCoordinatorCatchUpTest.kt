@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.device.DeviceDirectoryEntry
import com.metoly.metochat.core.data.device.DeviceKeyHistoryEntry
import com.metoly.metochat.core.data.device.KeyHistoryRepository
import com.metoly.metochat.core.data.device.KeyHistoryStorage
import com.metoly.metochat.core.data.device.MlsDeviceDirectorySource
import com.metoly.metochat.core.data.device.MlsGroupCommitEvent
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/**
 * P03-103's second witness: what the group-commit catch-up does when the page it is served cannot move
 * it forward.
 *
 * The guarantee under test is the refusal, not the absence of a crash. [MlsDeviceLifecycleCoordinator]
 * derives its read position from the native epoch it already holds (P03-051 refused to store one), and the
 * loop that walks the event log may only read an *empty* page as "caught up". A page of rows at or below
 * the held epoch means the cursor cannot advance, and the next round would re-read the same page forever —
 * so the round has to end as a refusal. A silent `return true` there is how an unsyncable member looks
 * healthy: it never joins the new epoch, never decrypts, and reports no failure.
 *
 * These cases deliberately pin more than the boolean. The refusal is also what a failed join produces
 * (both `return false`), so the assertions include the cursors the pager was asked for and how many times
 * the epoch was read: those distinguish "the loop advanced, then refused to spin" from "the loop never
 * got anywhere", which the return value alone cannot.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MlsDeviceLifecycleCoordinatorCatchUpTest {

    private val groupIdText = Base64.Default.encode("group-under-test".encodeToByteArray())
    private val conversationId = "conv-1"
    private val accountId = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3"
    private val myDeviceId = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"

    // ---------------------------------------------------------------------------------------------
    // The witness
    // ---------------------------------------------------------------------------------------------

    @Test
    fun aPageThatCannotAdvanceTheCursorIsRefusedRatherThanReportedAsCaughtUp() = runTest {
        // The server answers every request with the same row, at an epoch this device already holds. This
        // is not a hypothetical: the projection can hand back an event at or below the vault's epoch (a
        // redacted or re-delivered Commit), and the only correct reading of that is "I cannot move".
        val stalled = listOf(commitEvent(epoch = 1L))
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler)) { cursor -> stalled }

        assertFalse(
            h.coordinator.synchronizeAcceptedEvents(conversationId),
            "a page that cannot move the cursor must not be reported as caught up",
        )
        // Exactly two reads: one at the derived start position, one more at the advanced cursor. Three would
        // mean the loop is spinning — the failure mode the refusal exists to prevent — and one would mean it
        // never reached the stall check at all, i.e. the page was rejected earlier for another reason.
        assertEquals(listOf(0L, 1L), h.directory.requestedCursors)
        // Once for the start position, once per event processed: both rows were handed to the join path, so
        // the refusal below is the stall and not a rejected Commit.
        assertEquals(3, h.native.epochReads)
    }

    @Test
    fun theSamePageWithAMovingCursorIsFollowedToTheEndAndReportedAsCaughtUp() = runTest {
        // The control case, and the reason the assertion above is worth anything. Identical fixture, one
        // difference: each page carries a row above the cursor the client asked for. The loop must then walk
        // every page and end `true` on the empty one.
        val all = listOf(commitEvent(epoch = 1L), commitEvent(epoch = 2L))
        val h = harness(dispatcher = UnconfinedTestDispatcher(testScheduler)) { cursor ->
            all.filter { it.epoch > cursor }.take(1)
        }

        assertTrue(
            h.coordinator.synchronizeAcceptedEvents(conversationId),
            "rows above the held epoch must be walked, not refused",
        )
        // One page per epoch plus the empty terminator: the cursor moved after each non-empty page.
        assertEquals(listOf(0L, 1L, 2L), h.directory.requestedCursors)
    }

    @Test
    fun theCatchUpStartsAtTheHeldEpochRatherThanAtZero() = runTest {
        // P03-051's whole claim is that the position comes from committed local state. So the first page this
        // device asks for must be bounded by the epoch the vault holds — never a full replay from 0, and
        // never a stored cursor either.
        val held = 5L
        val h = harness(
            dispatcher = UnconfinedTestDispatcher(testScheduler),
            heldEpoch = MlsNativeGroupEpoch.Present(held),
        ) {
            emptyList()
        }

        assertTrue(h.coordinator.synchronizeAcceptedEvents(conversationId))
        assertEquals(listOf(held), h.directory.requestedCursors)
    }

    // ---------------------------------------------------------------------------------------------
    // Fakes
    // ---------------------------------------------------------------------------------------------

    /**
     * A Commit addressed to a *different* installation. That is deliberate: with no local group, the join
     * path short-circuits to a successful no-op, which is the only way to keep this witness about the
     * cursor loop rather than about signature verification.
     */
    private fun commitEvent(epoch: Long) = MlsGroupCommitEvent(
        receiptId = "receipt-$epoch",
        groupId = groupIdText,
        epoch = epoch,
        commit = "commit-$epoch",
        commitHash = "aa${epoch}bb",
        welcome = "",
        senderAccountId = "9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d",
        senderDeviceId = "device-sender",
        recipientDeviceIds = listOf("device-someone-else"),
        acceptedAt = "2026-11-16T00:00:00Z",
    )

    /** Records every cursor the coordinator asks for, which is what makes the two cases distinguishable. */
    private class FakeDirectory(
        private val groupIdText: String,
        private val pageFor: (Long) -> List<MlsGroupCommitEvent>,
    ) : MlsDeviceDirectorySource {
        val requestedCursors = mutableListOf<Long>()

        override suspend fun loadDirectory(accountId: String): AppResult<List<DeviceDirectoryEntry>, String> =
            AppResult.Failure("not read by catch-up")

        override suspend fun loadHistory(deviceId: String): AppResult<List<DeviceKeyHistoryEntry>, String> =
            AppResult.Failure("not read by catch-up")

        override suspend fun loadOrCreateGroupId(conversationId: String): AppResult<String, String> =
            AppResult.Success(groupIdText)

        override suspend fun loadGroupCommitEventPage(
            conversationId: String,
            afterEpoch: Long,
        ): AppResult<List<MlsGroupCommitEvent>, String> {
            requestedCursors += afterEpoch
            return AppResult.Success(pageFor(afterEpoch))
        }
    }

    /** The vault epoch. Counted, so a witness can tell "processed two events" from "gave up on one". */
    private class FakeNative(private val heldEpoch: MlsNativeGroupEpoch) : MlsNativeOutgoingAdapter {
        var epochReads: Int = 0
            private set

        override val enabled: Boolean get() = true

        override suspend fun currentGroupEpoch(
            accountId: String,
            deviceId: String,
            groupId: ByteArray,
        ): MlsNativeGroupEpoch {
            epochReads++
            groupId.fill(0)
            return heldEpoch
        }

        override suspend fun prepare(
            accountId: String,
            conversationId: String,
            localDeviceId: String,
            clientMessageId: String,
            groupId: ByteArray,
            plaintext: ByteArray,
        ): MlsNativeOutgoingCandidate? = null

        override suspend fun commit(operationId: String): Boolean = false

        override suspend fun confirmCommitted(groupId: ByteArray, serializedGroupState: ByteArray): Boolean = false

        override suspend fun discard(operationId: String): Boolean = false
    }

    private class FakeOwner(accountId: String?) : LocalDataOwner {
        override val userId: MutableStateFlow<String?> = MutableStateFlow(accountId)
    }

    private class FakeIdentity(private val deviceId: String) : DeviceIdentity {
        override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
            deviceId = deviceId,
            deviceName = "catch-up witness",
            platform = DevicePlatform.ANDROID,
        )
    }

    /** Empty queue: nothing to retry, nothing staged, so the catch-up loop is what actually runs. */
    private object EmptyAcknowledgementQueue : MlsWelcomeAcknowledgementStore {
        override suspend fun enqueue(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation =
            MlsWelcomeAcknowledgementMutation.Applied

        override suspend fun markJoined(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation =
            MlsWelcomeAcknowledgementMutation.Applied

        override suspend fun pending(): MlsWelcomeAcknowledgementPending =
            MlsWelcomeAcknowledgementPending.Available(emptyList())

        override suspend fun delete(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation =
            MlsWelcomeAcknowledgementMutation.Applied
    }

    private class InMemoryKeyHistoryStorage : KeyHistoryStorage {
        private var text: String? = null
        override fun read(): String? = text
        override fun write(text: String) {
            this.text = text
        }
    }

    /**
     * `MlsDeviceLifecycleCoordinator` has never had a test of its own — the DI graph at
     * `DataModule.kt:262` is its only construction site — so this harness is the first. It wires the
     * narrowest set that keeps the catch-up loop reachable: a directory that records cursors, a vault
     * with a chosen epoch, an empty acknowledgement queue, and no durable store beyond a scratch key
     * history. The `UnavailableMlsLeafProcessingStore` default stays default: a store that cannot write
     * must not change what the cursor loop decides, and if it ever does, this witness is the box to open.
     */
    private fun harness(
        dispatcher: CoroutineDispatcher,
        heldEpoch: MlsNativeGroupEpoch = MlsNativeGroupEpoch.Missing,
        pageFor: (Long) -> List<MlsGroupCommitEvent>,
    ): Harness {
        val directory = FakeDirectory(groupIdText = groupIdText, pageFor = pageFor)
        val native = FakeNative(heldEpoch)
        val coordinator = MlsDeviceLifecycleCoordinator(
            source = directory,
            native = native,
            owner = FakeOwner(accountId),
            identity = FakeIdentity(myDeviceId),
            keyHistory = KeyHistoryRepository(InMemoryKeyHistoryStorage()),
            acknowledgements = EmptyAcknowledgementQueue,
            ioDispatcher = dispatcher,
        )
        return Harness(coordinator, directory, native)
    }

    private class Harness(
        val coordinator: MlsDeviceLifecycleCoordinator,
        val directory: FakeDirectory,
        val native: FakeNative,
    )
}
