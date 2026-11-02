@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedWireDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest

/** Lifecycle tests only: fake native stores do not establish cryptographic correctness. */
internal class MlsWelcomeLifecycleTest {
    private val fixture = MlsWelcomeTestFixture
    private val owner = FakeLocalDataOwner(fixture.bob)
    private val remote = FakeMlsWelcomeRemote()
    private val initial = FakeMlsNativeStore()
    private val intents = FakeMlsBootstrapIntentStore()
    private val application = FakeApplication()
    private val network = FakeNetworkMonitor(true)
    private val foreground = object : LiveUpdatesRepository {
        override val isAppInForeground: StateFlow<Boolean> = MutableStateFlow(true)
        override fun setAppInForeground(isInForeground: Boolean) = Unit
    }
    private val deviceId get() = if (owner.userId.value == fixture.bob) fixture.bobDevice else fixture.aliceDevice
    private val identity = object : DeviceIdentity {
        override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
            deviceId, "Test phone", DevicePlatform.ANDROID,
        )
    }
    private val native get() = FakeMlsSessionStore(initial,
        FakeMlsApplicationStore(owner.userId.value.orEmpty(), deviceId, fixture.groupId),
        owner.userId.value.orEmpty(), deviceId)

    private fun lifecycle(store: MlsNativeSessionStore) = MlsWelcomeLifecycle(
        native = store,
        receiver = MlsInitialWelcomeReceiver(remote, store, owner),
        activation = MlsInitialActivation(remote, application, store, owner),
        intents = intents, owner = owner, identity = identity, network = network,
        liveUpdates = foreground, ioDispatcher = Dispatchers.Default,
    )

    @Test
    fun recipientOnlyAcknowledgesAfterNativeJoinAndRetriesAnUnknownReceipt() = runTest {
        val row = fixture.prepared()
        remote.inbox = listOf(fixture.received(row, row.recipients.last()))
        val coordinator = lifecycle(native)
        remote.rejectAck = true
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(1, initial.acceptCalls)
        remote.rejectAck = false
        assertEquals(true, coordinator.synchronizeOnce())
        assertEquals(listOf(fixture.bobDevice, fixture.bobDevice), remote.acknowledgements)
        assertEquals(2, initial.acceptCalls)
    }

    @Test
    fun originalSenderRetriesExactDurableBootstrapAfterOtherDevicesJoin() = runTest {
        owner.userId.value = fixture.alice
        val prepared = fixture.prepared()
        initial.existing = MlsProtectedWelcome(fixture.alice, prepared)
        intents.saved = MlsBootstrapIntent(fixture.alice, fixture.aliceDevice, fixture.bootstrap)
        remote.confirmed = remote.row(prepared)
        val coordinator = lifecycle(native)
        assertEquals(true, coordinator.synchronizeOnce())
        assertEquals(fixture.bootstrap, intents.saved?.bootstrapId) // Other devices not ready.
        application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4, prepared.roster)
        assertEquals(true, coordinator.synchronizeOnce())
        assertEquals(null, intents.saved)
        assertEquals(emptyList(), remote.claims) // No re-encryption, no new KeyPackage claim.
        assertEquals(emptyList(), remote.published)
    }

    @Test
    fun invalidIncomingWelcomeDoesNotBlockSeparateSenderActivation() = runTest {
        owner.userId.value = fixture.alice
        val prepared = fixture.prepared()
        initial.existing = MlsProtectedWelcome(fixture.alice, prepared)
        intents.saved = MlsBootstrapIntent(fixture.alice, fixture.aliceDevice, fixture.bootstrap)
        remote.confirmed = remote.row(prepared)
        remote.inbox = listOf(fixture.received(prepared, prepared.recipients.last())) // Not for Alice.
        application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4, prepared.roster)
        assertEquals(false, lifecycle(native).synchronizeOnce())
        assertEquals(null, intents.saved) // Independent owner/device activation still progresses.
        assertEquals(emptyList(), remote.acknowledgements)
    }

    @Test
    fun missingEnrollmentOrNetworkNeverProcessesInboxOrActivates() = runTest {
        val row = fixture.prepared()
        remote.inbox = listOf(fixture.received(row, row.recipients.last()))
        val store = native
        store.enrolled = false
        val coordinator = lifecycle(store)
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(emptyList(), remote.acknowledgements)
        store.enrolled = true
        network.isOnline.value = false
        assertEquals(false, coordinator.synchronizeOnce())
        assertEquals(0, initial.acceptCalls)
    }

    private class FakeApplication : MlsApplicationRemoteDataSource {
        var current: MlsConversationStateDto? = null
        override suspend fun state(conversationId: String): MlsConversationStateDto? = current
        override suspend fun send(prepared: MlsPreparedWireDto): MlsApplicationMessageDto = error("unused")
        override suspend fun confirm(conversationId: String, clientId: String): MlsApplicationMessageDto? = error("unused")
        override suspend fun fetch(
            conversationId: String, beforeCreatedAt: Instant?, beforeId: String?, limit: Int,
        ): List<MlsApplicationMessageDto> = error("unused")
        override suspend fun fetchAfter(
            conversationId: String, afterDeliveryOrder: Long?, limit: Int,
        ): List<MlsApplicationMessageDto> = error("unused")
    }
}
