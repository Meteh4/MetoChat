@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class MlsPastEpochSecretCleanupTest {

    @Test
    fun aSuccessfulCatchUpRunsTheNativeMaintenanceBoundary() = runTest {
        val cleanup = RecordingCleanup()
        val coordinator = coordinator(cleanup)

        coordinator.afterCatchUp("device-a", byteArrayOf(1, 2, 3))

        assertEquals(1, cleanup.calls.size)
        assertTrue(cleanup.calls.single().contentEquals(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun foregroundRunsSelfUpdateCadenceOnlyAfterStartupIsReady() = runTest {
        val cleanup = RecordingCleanup()
        val live = FakeLiveUpdates()
        val runs = mutableListOf<String>()
        val coordinator = coordinator(cleanup, live, selfUpdateDue = { runs += "run" })
        runCurrent()

        live.foreground.value = true
        runCurrent()
        assertEquals(listOf("run"), runs)
    }

    @Test
    fun foregroundRegistryIsBoundedAndDoesNotGrowWithStaleInput() = runTest {
        val cleanup = RecordingCleanup()
        val live = FakeLiveUpdates()
        val owner = CleanupFakeOwner("owner-a")
        val startup = readyStartup()
        val coordinator = coordinator(cleanup, live, owner, startup)
        runCurrent()

        repeat(300) { index ->
            coordinator.registerGroup(byteArrayOf((index ushr 8).toByte(), index.toByte()))
        }
        live.foreground.value = true
        runCurrent()

        assertEquals(256, cleanup.calls.size)
        assertTrue(cleanup.calls.first().contentEquals(byteArrayOf(0, 44)))
        assertTrue(cleanup.calls.last().contentEquals(byteArrayOf(1, 43)))
    }

    private suspend fun TestScope.coordinator(
        cleanup: RecordingCleanup,
        live: FakeLiveUpdates = FakeLiveUpdates(),
        owner: CleanupFakeOwner = CleanupFakeOwner("owner-a"),
        startup: MlsReceiveRecoveryStartup? = null,
        selfUpdateDue: suspend () -> Unit = {},
    ): MlsPastEpochSecretCleanupCoordinator {
        val resolvedStartup = startup ?: readyStartup()
        return MlsPastEpochSecretCleanupCoordinator(
            liveUpdates = live,
            startup = resolvedStartup,
            owner = owner,
            identity = CleanupFakeDeviceIdentity,
            cleanup = cleanup,
            applicationScope = backgroundScope,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            selfUpdateDue = selfUpdateDue,
        )
    }

    private suspend fun readyStartup(): MlsReceiveRecoveryStartup =
        MlsReceiveRecoveryStartup(MlsReceiveRecoveryPort { MlsRecoveryRun.Completed(emptyList()) }).also {
            // The coordinator is intentionally tested only after the same explicit Ready state the
            // production supervisor establishes behind the authenticated owner boundary.
            it.runAtStartup(object : MlsProviderStateReader {
                override suspend fun read(localDeviceId: String, groupId: ByteArray): MlsProviderStateRead =
                    MlsProviderStateRead.Missing

                override suspend fun checkAvailability(): MlsProviderStateAvailability =
                    MlsProviderStateAvailability.Available
            })
        }
}

private class RecordingCleanup : MlsPastEpochSecretCleanup {
    val calls = mutableListOf<ByteArray>()

    override suspend fun deletePastEpochSecrets(localDeviceId: String, groupId: ByteArray): Boolean {
        calls += groupId.copyOf()
        return true
    }
}

private class FakeLiveUpdates : LiveUpdatesRepository {
    val foreground = MutableStateFlow(false)
    override val isAppInForeground: StateFlow<Boolean> = foreground

    override fun setAppInForeground(isInForeground: Boolean) {
        foreground.value = isInForeground
    }
}

private class CleanupFakeOwner(initialOwner: String?) : LocalDataOwner {
    override val userId = MutableStateFlow(initialOwner)
}

private object CleanupFakeDeviceIdentity : DeviceIdentity {
    override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
        deviceId = "device-a",
        deviceName = "test-device",
        platform = DevicePlatform.ANDROID,
    )
}
