@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

class MlsReceiveRecoveryStartupTest {

    @Test
    fun emptyJournalBecomesReadyWithoutReleasingAnyMessage() = runTest {
        val startup = startup(MlsRecoveryRun.Completed(emptyList()))

        val state = startup.runAtStartup(provider())

        assertEquals(MlsStartupRecoveryState.Ready(repaired = 0, rolledBack = 0), state)
        assertEquals(state, startup.state.value)
        assertTrue(startup.canAcceptReceives())
    }

    @Test
    fun blockedRecoveryNeverReportsReady() = runTest {
        val blockedReason = MlsRecoveryBlockReason.ProviderStateDiverged
        val startup = startup(
            MlsRecoveryRun.Completed(
                listOf(
                    MlsRecoveryOutcome.Blocked(
                        key = key(),
                        reason = blockedReason,
                    ),
                ),
            ),
        )

        val state = startup.runAtStartup(provider())
        val blocked = assertIs<MlsStartupRecoveryState.Blocked>(state)

        assertEquals(1, blocked.count)
        assertEquals(listOf(blockedReason), blocked.reasons)
        assertTrue(startup.state.value !is MlsStartupRecoveryState.Ready)
        assertFalse(startup.canAcceptReceives())
    }

    @Test
    fun unavailableJournalAndUnexpectedFailureRemainTypedAndFailClosed() = runTest {
        val unavailable = startup(MlsRecoveryRun.JournalUnavailable)
        assertIs<MlsStartupRecoveryState.JournalUnavailable>(unavailable.runAtStartup(provider()))

        val failed = MlsReceiveRecoveryStartup(
            recovery = MlsReceiveRecoveryPort { throw IllegalStateException("synthetic") },
        )
        assertIs<MlsStartupRecoveryState.Failed>(failed.runAtStartup(provider()))
        assertIs<MlsStartupRecoveryState.Failed>(failed.state.value)
    }

    @Test
    fun providerUnavailableIsNotReportedAsAnEmptyReadyJournal() = runTest {
        val startup = startup(MlsRecoveryRun.Completed(emptyList()))

        assertIs<MlsStartupRecoveryState.ProviderUnavailable>(startup.markProviderUnavailable())
        assertIs<MlsStartupRecoveryState.ProviderUnavailable>(startup.state.value)
    }

    @Test
    fun anUnavailableProviderProbeStopsRecoveryBeforeTheJournalIsRead() = runTest {
        val port = RecordingPort(MlsRecoveryRun.Completed(emptyList()))
        val startup = MlsReceiveRecoveryStartup(port)
        val unavailable = MlsProviderStateReader { _, _ -> MlsProviderStateRead.Missing }

        assertIs<MlsStartupRecoveryState.ProviderUnavailable>(startup.runAtStartup(unavailable))
        assertEquals(0, port.calls)
        assertFalse(startup.canAcceptReceives())
    }

    @Test
    fun supervisorWaitsForAnOwnerAndResetsWhenTheOwnerLeaves() = runTest {
        val owner = RecoveryFakeOwner()
        val opened = mutableListOf<Pair<String, String>>()
        val startup = startup(MlsRecoveryRun.Completed(emptyList()))
        val dispatcher = StandardTestDispatcher(testScheduler)
        val supervisor = MlsReceiveRecoverySupervisor(
            owner = owner,
            identity = RecoveryFakeDeviceIdentity,
            providerFactory = MlsProviderStateReaderFactory { ownerId, deviceId ->
                opened += ownerId to deviceId
                null
            },
            startup = startup,
            applicationScope = this,
            ioDispatcher = dispatcher,
        )

        try {
            advanceUntilIdle()
            assertIs<MlsStartupRecoveryState.NotStarted>(startup.state.value)

            owner.userId.value = "owner-a"
            advanceUntilIdle()
            assertEquals(listOf("owner-a" to "device-a"), opened)
            assertIs<MlsStartupRecoveryState.ProviderUnavailable>(startup.state.value)

            owner.userId.value = null
            advanceUntilIdle()
            assertIs<MlsStartupRecoveryState.NotStarted>(startup.state.value)
        } finally {
            supervisor.job.cancelAndJoin()
        }
    }

    @Test
    fun supervisorRunsRecoveryOnlyAfterTheOwnerIsPublished() = runTest {
        val owner = RecoveryFakeOwner()
        val startup = startup(MlsRecoveryRun.Completed(emptyList()))
        val dispatcher = StandardTestDispatcher(testScheduler)
        val supervisor = MlsReceiveRecoverySupervisor(
            owner = owner,
            identity = RecoveryFakeDeviceIdentity,
            providerFactory = MlsProviderStateReaderFactory { _, _ -> provider() },
            startup = startup,
            applicationScope = this,
            ioDispatcher = dispatcher,
        )

        try {
            advanceUntilIdle()
            assertIs<MlsStartupRecoveryState.NotStarted>(startup.state.value)

            owner.userId.value = "owner-a"
            advanceUntilIdle()

            assertEquals(MlsStartupRecoveryState.Ready(0, 0), startup.state.value)
            assertTrue(startup.canAcceptReceives())
        } finally {
            supervisor.job.cancelAndJoin()
        }
    }

    @Test
    fun concurrentStartupTriggersAreSerialized() = runTest {
        val port = RecordingPort(MlsRecoveryRun.Completed(emptyList()))
        val startup = MlsReceiveRecoveryStartup(port)

        val first = async { startup.runAtStartup(provider()) }
        yield()
        val second = async { startup.runAtStartup(provider()) }

        assertEquals(MlsStartupRecoveryState.Ready(0, 0), first.await())
        assertEquals(MlsStartupRecoveryState.Ready(0, 0), second.await())
        assertEquals(2, port.calls)
        assertEquals(1, port.maximumActive)
    }

    private fun startup(result: MlsRecoveryRun): MlsReceiveRecoveryStartup =
        MlsReceiveRecoveryStartup(RecordingPort(result))

    private fun provider(): MlsProviderStateReader = object : MlsProviderStateReader {
        override suspend fun read(localDeviceId: String, groupId: ByteArray): MlsProviderStateRead =
            MlsProviderStateRead.Unavailable

        override suspend fun checkAvailability(): MlsProviderStateAvailability =
            MlsProviderStateAvailability.Available
    }

    private fun key() = MlsCommitJournalKey(
        localDeviceId = "device-a",
        groupId = byteArrayOf(1, 2, 3),
        canonicalId = "canonical-1",
    )
}

private class RecoveryFakeOwner : LocalDataOwner {
    override val userId: MutableStateFlow<String?> = MutableStateFlow(null)
}

private object RecoveryFakeDeviceIdentity : DeviceIdentity {
    override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
        deviceId = "device-a",
        deviceName = "test-device",
        platform = DevicePlatform.ANDROID,
    )
}

private class RecordingPort(
    private val result: MlsRecoveryRun,
) : MlsReceiveRecoveryPort {
    var calls: Int = 0
    var active: Int = 0
    var maximumActive: Int = 0

    override suspend fun recover(provider: MlsProviderStateReader): MlsRecoveryRun {
        calls++
        active++
        maximumActive = maxOf(maximumActive, active)
        yield()
        active--
        return result
    }
}
