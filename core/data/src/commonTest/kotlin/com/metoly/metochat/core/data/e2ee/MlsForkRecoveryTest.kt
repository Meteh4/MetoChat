@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
    fun aHelperThatThrowsCountsAsAFailedAttempt() = runTest {
        val store = InMemoryMlsForkSuspicionStore().also { it.record(DEVICE, suspicion) }
        val executor = ScriptedExecutor(MlsForkRecoveryOutcome.Recovered, throws = true)

        val result = coordinator(store, executor).recoverAfterUserConfirmation(CONVERSATION)

        assertEquals(MlsForkRecoveryResult.Failed(MlsForkRecoveryPlan.Readd(setOf(peer)), 1), result)
        assertIs<MlsForkSuspicionRead.Suspected>(store.read(DEVICE, CONVERSATION))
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

    private fun coordinator(store: MlsForkSuspicionStore, executor: MlsForkRecoveryExecutor) =
        MlsForkRecoveryCoordinator(
            suspicions = store,
            executor = executor,
            owner = object : LocalDataOwner {
                override val userId = MutableStateFlow<String?>(OWNER)
            },
            identity = object : DeviceIdentity {
                override fun deviceInfo() = LocalDeviceInfo(DEVICE, "recovery-test", DevicePlatform.ANDROID)
            },
        )

    private class ScriptedExecutor(
        private val outcome: MlsForkRecoveryOutcome,
        private val throws: Boolean = false,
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
            if (throws) error("native helper crashed")
            return outcome
        }

        override suspend fun reboot(accountId: String, deviceId: String, conversationId: String): MlsForkRecoveryOutcome {
            procedures += "reboot"
            if (throws) error("native helper crashed")
            return outcome
        }
    }

    private class RecoveryFakeVault : ProtectedSecretVault {
        private val rows = linkedMapOf<String, ByteArray>()
        var refuseWrites = false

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
