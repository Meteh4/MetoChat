@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest

class MlsForkRecoveryTest {
    private val peer = "account-b" to "device-b"
    private val suspicion = MlsForkSuspicion(CONVERSATION, epoch = 6, divergentPeerDevices = setOf(peer))

    @Test
    fun aKnownSmallDivergentSetIsReaddedAndAnythingElseIsRebooted() {
        val small = (1..MlsForkReaddMaxDevices).map { "account" to "device-$it" }.toSet()
        val large = (0..MlsForkReaddMaxDevices).map { "account" to "device-$it" }.toSet()

        assertEquals(MlsForkRecoveryPlan.Readd(small), MlsForkRecoveryPlanner.plan(suspicion.copy(divergentPeerDevices = small)))
        assertEquals(MlsForkRecoveryPlan.Reboot, MlsForkRecoveryPlanner.plan(suspicion.copy(divergentPeerDevices = large)))
        assertEquals(MlsForkRecoveryPlan.Reboot, MlsForkRecoveryPlanner.plan(suspicion.copy(divergentPeerDevices = emptySet())))
        assertEquals(
            MlsForkRecoveryPlan.Stop,
            MlsForkRecoveryPlanner.plan(suspicion.copy(recoveryAttemptsStarted = MlsForkRecoveryAttemptLimit)),
        )
    }

    @Test
    fun withoutANativeHelperNothingIsAttemptedAndNoAttemptIsSpent() = runTest {
        val store = InMemoryMlsForkSuspicionStore().also { it.record(DEVICE, suspicion) }

        val result = coordinator(store, UnavailableMlsForkRecoveryExecutor).recoverAfterUserConfirmation(CONVERSATION)

        assertEquals(MlsForkRecoveryResult.Unavailable, result)
        assertEquals(0, (store.read(DEVICE, CONVERSATION) as MlsForkSuspicionRead.Suspected).suspicion.recoveryAttemptsStarted)
    }

    @Test
    fun twoFailedAttemptsStopRecoveryEvenAcrossARestart() = runTest {
        val vault = RecoveryFakeVault()
        val firstStore = ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER }).also { it.record(DEVICE, suspicion) }
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Failed)

        val first = coordinator(firstStore, executor).recoverAfterUserConfirmation(CONVERSATION)
        val restartedStore = ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER })
        val second = coordinator(restartedStore, executor).recoverAfterUserConfirmation(CONVERSATION)
        val third = coordinator(ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER }), executor)
            .recoverAfterUserConfirmation(CONVERSATION)

        assertEquals(MlsForkRecoveryResult.Failed(MlsForkRecoveryPlan.Readd(setOf(peer)), 1), first)
        assertEquals(MlsForkRecoveryResult.Failed(MlsForkRecoveryPlan.Readd(setOf(peer)), 2), second)
        assertEquals(MlsForkRecoveryResult.Stopped, third)
        assertEquals(2, executor.calls, "the helper never runs a third time")
        assertIs<MlsForkSuspicionRead.Suspected>(restartedStore.read(DEVICE, CONVERSATION), "a failed recovery keeps the block")
    }

    @Test
    fun aSuccessfulRecoveryLiftsTheSuspicion() = runTest {
        val store = InMemoryMlsForkSuspicionStore().also { it.record(DEVICE, suspicion) }
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Recovered)

        val result = coordinator(store, executor).recoverAfterUserConfirmation(CONVERSATION)

        assertEquals(MlsForkRecoveryResult.Recovered(MlsForkRecoveryPlan.Readd(setOf(peer))), result)
        assertEquals(MlsForkSuspicionRead.None, store.read(DEVICE, CONVERSATION))
        assertEquals(listOf("readd"), executor.procedures)
    }

    @Test
    fun aBroadDivergenceUsesReboot() = runTest {
        val broad = (0..MlsForkReaddMaxDevices).map { "account" to "device-$it" }.toSet()
        val store = InMemoryMlsForkSuspicionStore().also { it.record(DEVICE, suspicion.copy(divergentPeerDevices = broad)) }
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Failed)

        val result = coordinator(store, executor).recoverAfterUserConfirmation(CONVERSATION)

        assertEquals(MlsForkRecoveryResult.Failed(MlsForkRecoveryPlan.Reboot, 1), result)
        assertEquals(listOf("reboot"), executor.procedures)
    }

    @Test
    fun aConversationWithoutASuspicionIsNotTouched() = runTest {
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Recovered)

        val result = coordinator(InMemoryMlsForkSuspicionStore(), executor).recoverAfterUserConfirmation(CONVERSATION)

        assertEquals(MlsForkRecoveryResult.NotSuspected, result)
        assertEquals(0, executor.calls)
    }

    @Test
    fun anAttemptThatCannotBePersistedIsNeverRun() = runTest {
        val vault = RecoveryFakeVault()
        val store = ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER }).also { it.record(DEVICE, suspicion) }
        vault.refuseWrites = true
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Recovered)

        val result = coordinator(store, executor).recoverAfterUserConfirmation(CONVERSATION)

        assertEquals(MlsForkRecoveryResult.Unavailable, result)
        assertEquals(0, executor.calls)
    }

    @Test
    fun aHelperThatThrowsLeavesAnUncertainAttemptBlocked() = runTest {
        val store = InMemoryMlsForkSuspicionStore().also { it.record(DEVICE, suspicion) }
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Recovered, throws = true)

        val result = coordinator(store, executor).recoverAfterUserConfirmation(CONVERSATION)

        assertEquals(MlsForkRecoveryResult.Unavailable, result)
        val saved = assertIs<MlsForkSuspicionRead.Suspected>(store.read(DEVICE, CONVERSATION)).suspicion
        assertEquals(1, saved.recoveryAttemptsStarted)
        assertEquals(true, saved.recoveryInFlight)
        assertEquals(MlsForkRecoveryResult.Unavailable, coordinator(store, executor).recoverAfterUserConfirmation(CONVERSATION))
        assertEquals(1, executor.calls)
    }

    @Test
    fun unknownOutcomeRemainsBlockedAfterStoreAndCoordinatorRestart() = runTest {
        val vault = RecoveryFakeVault()
        val initial = ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER })
        assertEquals(true, initial.record(DEVICE, suspicion))
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Uncertain)

        assertEquals(MlsForkRecoveryResult.Unavailable, coordinator(initial, executor).recoverAfterUserConfirmation(CONVERSATION))
        repeat(2) {
            val reopened = ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER })
            val saved = assertIs<MlsForkSuspicionRead.Suspected>(reopened.read(DEVICE, CONVERSATION)).suspicion
            assertEquals(1, saved.recoveryAttemptsStarted)
            assertEquals(true, saved.recoveryInFlight)
            assertEquals(MlsForkRecoveryResult.Unavailable, coordinator(reopened, executor).recoverAfterUserConfirmation(CONVERSATION))
        }
        assertEquals(1, executor.calls)
    }

    @Test
    fun crashAfterReservationBlocksAnotherAttemptAcrossRestart() = runTest {
        val vault = RecoveryFakeVault()
        val initial = ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER })
        assertEquals(true, initial.record(DEVICE, suspicion))
        assertEquals(1, initial.reserveRecoveryAttempt(DEVICE, CONVERSATION, MlsForkRecoveryAttemptLimit))
        val reopened = ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER })
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Recovered)

        assertEquals(MlsForkRecoveryResult.Unavailable, coordinator(reopened, executor).recoverAfterUserConfirmation(CONVERSATION))
        assertEquals(0, executor.calls)
        assertEquals(null, reopened.reserveRecoveryAttempt(DEVICE, CONVERSATION, MlsForkRecoveryAttemptLimit))
        assertEquals(false, reopened.finishUnsubmittedAttempt(DEVICE, CONVERSATION, 2))
        assertEquals(true, assertIs<MlsForkSuspicionRead.Suspected>(reopened.read(DEVICE, CONVERSATION)).suspicion.recoveryInFlight)
    }

    @Test
    fun aFailedBarrierClearLeavesTheAttemptBlocked() = runTest {
        val vault = RecoveryFakeVault()
        val store = ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER })
        assertEquals(true, store.record(DEVICE, suspicion))
        val executor = object : MlsForkRecoveryExecutor {
            override val available = true
            override fun supports(plan: MlsForkRecoveryPlan) = true
            override suspend fun readd(
                accountId: String, deviceId: String, conversationId: String, devices: Set<Pair<String, String>>,
            ): MlsForkRecoveryOutcome {
                vault.refuseWrites = true
                return MlsForkRecoveryOutcome.Failed
            }
            override suspend fun reboot(accountId: String, deviceId: String, conversationId: String) =
                MlsForkRecoveryOutcome.Failed
        }

        assertEquals(MlsForkRecoveryResult.Unavailable, coordinator(store, executor).recoverAfterUserConfirmation(CONVERSATION))
        vault.refuseWrites = false
        val reopened = ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER })
        val saved = assertIs<MlsForkSuspicionRead.Suspected>(reopened.read(DEVICE, CONVERSATION)).suspicion
        assertEquals(true, saved.recoveryInFlight)
        assertEquals(1, saved.recoveryAttemptsStarted)
        assertEquals(MlsForkRecoveryResult.Unavailable, coordinator(reopened, executor).recoverAfterUserConfirmation(CONVERSATION))
    }

    @Test
    fun cancellationAfterReservationKeepsTheBarrier() = runTest {
        val vault = RecoveryFakeVault()
        val store = ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER })
        assertEquals(true, store.record(DEVICE, suspicion))
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Recovered, cancels = true)

        assertFailsWith<CancellationException> { coordinator(store, executor).recoverAfterUserConfirmation(CONVERSATION) }
        val reopened = ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER })
        assertEquals(true, assertIs<MlsForkSuspicionRead.Suspected>(reopened.read(DEVICE, CONVERSATION)).suspicion.recoveryInFlight)
        assertEquals(MlsForkRecoveryResult.Unavailable, coordinator(reopened, executor).recoverAfterUserConfirmation(CONVERSATION))
        assertEquals(1, executor.calls)
    }

    @Test
    fun legacyStartedAttemptIsBlockedAndUntouchedVerdictRemainsUsable() = runTest {
        for (attempts in 0..1) {
            val vault = RecoveryFakeVault()
            vault.seedLegacy(OWNER, DEVICE, CONVERSATION, attempts)
            val store = ProtectedMlsForkSuspicionStore(vault, ownerId = { OWNER })
            val saved = assertIs<MlsForkSuspicionRead.Suspected>(store.read(DEVICE, CONVERSATION)).suspicion
            assertEquals(attempts > 0, saved.recoveryInFlight)
            val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Failed)
            val result = coordinator(store, executor).recoverAfterUserConfirmation(CONVERSATION)
            if (attempts == 0) {
                assertEquals(MlsForkRecoveryResult.Failed(MlsForkRecoveryPlan.Readd(setOf(peer)), 1), result)
                assertEquals(1, executor.calls)
            } else {
                assertEquals(MlsForkRecoveryResult.Unavailable, result)
                assertEquals(0, executor.calls)
                assertEquals(false, store.finishUnsubmittedAttempt(DEVICE, CONVERSATION, attempts))
            }
        }
    }

    @Test
    fun anUnreadableRecordIsNotTreatedAsRecoverable() = runTest {
        val unreadable = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String) = MlsForkSuspicionRead.Unavailable
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Recovered)

        assertEquals(MlsForkRecoveryResult.Unavailable, coordinator(unreadable, executor).recoverAfterUserConfirmation(CONVERSATION))
        assertEquals(0, executor.calls)
    }

    @Test
    fun identityCancellationPropagatesBeforeRecoveryReservation() = runTest {
        val store = InMemoryMlsForkSuspicionStore().also { it.record(DEVICE, suspicion) }
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Recovered)
        val identity = object : DeviceIdentity {
            override fun deviceInfo(): LocalDeviceInfo = throw CancellationException("identity cancelled")
        }
        assertFailsWith<CancellationException> {
            coordinator(store, executor, identity).recoverAfterUserConfirmation(CONVERSATION)
        }
        val saved = assertIs<MlsForkSuspicionRead.Suspected>(store.read(DEVICE, CONVERSATION)).suspicion
        assertEquals(0, saved.recoveryAttemptsStarted)
        assertEquals(false, saved.recoveryInFlight)
        assertEquals(0, executor.calls)
    }

    @Test
    fun identityFailureRefusesWithoutRecoveryReservation() = runTest {
        val store = InMemoryMlsForkSuspicionStore().also { it.record(DEVICE, suspicion) }
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Recovered)
        val identity = object : DeviceIdentity {
            override fun deviceInfo(): LocalDeviceInfo = error("identity unavailable")
        }
        assertEquals(MlsForkRecoveryResult.Unavailable, coordinator(store, executor, identity).recoverAfterUserConfirmation(CONVERSATION))
        val saved = assertIs<MlsForkSuspicionRead.Suspected>(store.read(DEVICE, CONVERSATION)).suspicion
        assertEquals(0, saved.recoveryAttemptsStarted)
        assertEquals(false, saved.recoveryInFlight)
        assertEquals(0, executor.calls)
    }

    private fun coordinator(
        store: MlsForkSuspicionStore,
        executor: MlsForkRecoveryExecutor,
        deviceIdentity: DeviceIdentity = object : DeviceIdentity {
            override fun deviceInfo() = LocalDeviceInfo(DEVICE, "recovery-test", DevicePlatform.ANDROID)
        },
    ) = MlsForkRecoveryCoordinator(
            suspicions = store,
            executor = executor,
            owner = object : LocalDataOwner {
                override val userId = MutableStateFlow<String?>(OWNER)
            },
            identity = deviceIdentity,
        )

    private class ScriptedExecutor(
        private val outcome: MlsForkRecoveryOutcome,
        private val throws: Boolean = false,
        private val cancels: Boolean = false,
    ) : MlsForkRecoveryExecutor {
        override val available: Boolean = true
        override fun supports(plan: MlsForkRecoveryPlan): Boolean = plan != MlsForkRecoveryPlan.Stop
        val procedures = mutableListOf<String>()
        val calls: Int get() = procedures.size

        override suspend fun readd(
            accountId: String,
            deviceId: String,
            conversationId: String,
            devices: Set<Pair<String, String>>,
        ): MlsForkRecoveryOutcome {
            procedures += "readd"
            if (cancels) throw CancellationException("cancelled during recovery")
            if (throws) error("native helper crashed")
            return outcome
        }

        override suspend fun reboot(accountId: String, deviceId: String, conversationId: String): MlsForkRecoveryOutcome {
            procedures += "reboot"
            if (cancels) throw CancellationException("cancelled during recovery")
            if (throws) error("native helper crashed")
            return outcome
        }
    }

    private class RecoveryFakeVault : ProtectedSecretVault {
        private val rows = linkedMapOf<String, ByteArray>()
        var refuseWrites = false

        fun seedLegacy(owner: String, device: String, conversation: String, attempts: Int) {
            val json = """{"ownerId":"$owner","deviceId":"$device","conversations":[{"conversationId":"$conversation","epoch":6,"divergentPeers":[{"accountId":"account-b","deviceId":"device-b"}],"recoveryAttemptsStarted":$attempts}]}"""
            rows["mls-fork-suspicion-v1$owner:$device"] = json.encodeToByteArray()
        }

        override suspend fun read(name: String): ProtectedSecretRead =
            rows[name]?.let { ProtectedSecretRead.Available(SecretMaterial(it)) } ?: ProtectedSecretRead.Absent

        override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
            if (refuseWrites) return ProtectedSecretWrite.Refused(VaultState.Locked)
            rows[name] = material.bytes()
            return ProtectedSecretWrite.Stored
        }

        override suspend fun delete(name: String) {
            rows.remove(name)?.fill(0)
        }
    }

    private companion object {
        const val OWNER = "owner-a"
        const val DEVICE = "device-a"
        const val CONVERSATION = "conversation-a"
    }
}
