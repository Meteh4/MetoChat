@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import com.metoly.metochat.core.database.LocalDatabaseAvailability
import com.metoly.metochat.core.database.LocalDatabaseState
import com.metoly.metochat.core.database.LocalSchemaProbe
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/**
 * P01-037's gate: one value answers "may the app be used", and every way of not being usable has its own message.
 *
 * The case that matters most is the boring one — a measured, healthy database produces **no** block — because a gate that fires on a healthy start is worse than no gate.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LocalBlockedStateTest {

    @Test
    fun aHealthyDatabaseAndAnActiveOwnerBlockNothing() = runTest {
        val gate = gate(database = LocalDatabaseState.Ready, ownerState = LocalOwnerState.Active(OWNER))

        assertNull(gate.reason.value, "a healthy start was blocked: ${gate.reason.value}")
    }

    @Test
    fun anUnmeasuredDatabaseDoesNotBlockButDoesNotClaimSuccessEither() = runTest {
        // `null` from the probe means "not measured": the gate shows nothing, and nothing it shows says "verified".
        val gate = gate(database = null, ownerState = LocalOwnerState.Inactive)

        assertNull(gate.reason.value, "an unmeasured database produced a block: ${gate.reason.value}")
    }

    @Test
    fun aNewerSchemaIsIncompatibleAndNamesBothVersions() = runTest {
        val gate = gate(
            database = LocalDatabaseState.Incompatible(storedVersion = 22, supportedVersion = 21),
            ownerState = LocalOwnerState.Inactive,
        )

        assertEquals(
            BlockedReason.SchemaIncompatible(storedVersion = 22, supportedVersion = 21),
            gate.reason.value,
        )
    }

    @Test
    fun anUnreadableFileIsItsOwnReasonRatherThanAVersionMismatch() = runTest {
        val gate = gate(database = LocalDatabaseState.Corrupt(detail = "file is not a database"), ownerState = LocalOwnerState.Inactive)

        assertEquals(BlockedReason.StorageUnreadable(detail = "file is not a database"), gate.reason.value)
    }

    @Test
    fun aFailedEraseBlocksWithTheAccountItWasHandingTheDeviceTo() = runTest {
        val gate = gate(database = LocalDatabaseState.Ready, ownerState = LocalOwnerState.EraseFailed(to = OTHER))

        assertEquals(BlockedReason.EraseUnfinished(target = OTHER), gate.reason.value)
    }

    @Test
    fun theRetryIsTheOwnersRetryAndAnUnchangedBlockAnswersFalse() = runTest {
        val owner = TestOwner(LocalOwnerState.EraseFailed(to = OTHER), retryResult = false)
        val gate = gate(database = LocalDatabaseState.Ready, owner = owner)

        assertFalse(gate.retry(), "a retry that changed nothing reported the block as gone")
        assertTrue(owner.retried, "the gate did not ask the owner to retry")
    }

    private fun TestScope.gate(
        database: LocalDatabaseState?,
        ownerState: LocalOwnerState = LocalOwnerState.Inactive,
        owner: TestOwner = TestOwner(ownerState),
    ): LocalBlockedState {
        // A `null` measurement is expressed as a probe that never answers: the gate must read that as "not measured", not as a failure.
        val availability = LocalDatabaseAvailability(
            probe = LocalSchemaProbe {
                if (database == null) CompletableDeferred<LocalDatabaseState>().await() else database
            },
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
        return LocalBlockedState(
            availability = availability,
            owner = owner,
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )
    }

    private class TestOwner(
        initial: LocalOwnerState,
        private val retryResult: Boolean = true,
    ) : LocalDataOwner {

        private val current = MutableStateFlow(initial)

        var retried = false

        override val userId: StateFlow<String?> = MutableStateFlow<String?>(null).asStateFlow()

        override val state: StateFlow<LocalOwnerState> = current

        override suspend fun retryErase(): Boolean {
            retried = true
            return retryResult
        }
    }

    private companion object {
        const val OWNER = "owner"
        const val OTHER = "somebody-else"
    }
}
