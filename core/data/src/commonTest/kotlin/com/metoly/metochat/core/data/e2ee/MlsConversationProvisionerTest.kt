@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationCreationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedWireDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/** These fake stores exercise ordering only. They do not implement MLS or establish device trust. */
internal class MlsConversationProvisionerTest {
    private val fixture = MlsWelcomeTestFixture
    private val owner = FakeLocalDataOwner(fixture.alice)
    private val creation = FakeCreation()
    private val directory = FakeMlsDirectory()
    private val welcome = FakeMlsWelcomeRemote()
    private val initial = FakeMlsNativeStore()
    private val native = FakeMlsSessionStore(initial,
        FakeMlsApplicationStore(fixture.alice, fixture.aliceDevice, fixture.groupId))
    private val application = FakeActivationState()
    private val intents = FakeMlsBootstrapIntentStore()
    private val identity = object : DeviceIdentity {
        override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
            fixture.aliceDevice, "Test phone", DevicePlatform.ANDROID,
        )
    }

    private fun provisioner(
        store: MlsNativeSessionStore? = native,
        withCoordinators: Boolean = true,
    ) = MlsConversationProvisioner(
        creation = creation,
        native = store,
        creator = if (store != null && withCoordinators) MlsInitialGroupCreator(
            directory, welcome, store, intents, owner,
        ) else null,
        activation = if (store != null && withCoordinators) MlsInitialActivation(
            welcome, application, store, owner,
        ) else null,
        intents = intents, owner = owner, identity = identity,
        ioDispatcher = kotlinx.coroutines.Dispatchers.Default,
    )

    @Test
    fun missingOrLockedNativeStoreNeverCreatesAConversation() = runTest {
        assertEquals(MlsCreationOutcome.Unavailable, provisioner(store = null).createDirect(fixture.bob))
        native.enrolled = false
        assertEquals(MlsCreationOutcome.Unavailable, provisioner().createDirect(fixture.bob))
        native.enrolled = true
        assertEquals(MlsCreationOutcome.Unavailable,
            provisioner(withCoordinators = false).createDirect(fixture.bob))
        assertEquals(emptyList(), creation.requests)
        assertEquals(emptyList(), welcome.claims)
    }

    @Test
    fun pendingWelcomeDoesNotReportASendableConversation() = runTest {
        welcome.onPublish = { welcome.confirmed = welcome.row(requireNotNull(initial.existing).prepared) }
        assertEquals(MlsCreationOutcome.WaitingForOtherDevices(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(listOf(fixture.bob), creation.requests)
        assertEquals(listOf(fixture.tablet, fixture.bobDevice), welcome.claims)
        assertEquals(1, initial.prepareCalls)
        assertEquals(1, welcome.activated.size)
        // Retrying an idempotent born-MLS conversation must reuse its durable Welcome.
        assertEquals(MlsCreationOutcome.WaitingForOtherDevices(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(1, initial.prepareCalls)
        assertEquals(2, welcome.claims.size)
    }

    @Test
    fun exactPublishedAndActivatedNativeGroupMayOpenComposer() = runTest {
        welcome.onPublish = { welcome.confirmed = welcome.row(requireNotNull(initial.existing).prepared) }
        welcome.onActivate = {
            application.current = MlsConversationStateDto(true, fixture.groupId, 1, 4,
                requireNotNull(initial.existing).prepared.roster)
        }
        assertEquals(MlsCreationOutcome.Ready(fixture.conversation),
            provisioner().createDirect(fixture.bob))
        assertEquals(3, initial.loadCalls) // Creation, activation, and post-activation reopen.
        assertEquals(2, welcome.claims.size)
        assertEquals(1, initial.prepareCalls)
        assertEquals(null, intents.saved) // No redundant activation attempts on cold start.
    }

    @Test
    fun directWelcomeCannotIncludeAnUnrequestedThirdPerson() = runTest {
        val third = "55555555-5555-5555-5555-555555555555"
        directory.rows = fixture.rows + fixture.row(third, "third-phone-01", 1)
        assertEquals(MlsCreationOutcome.Unavailable, provisioner().createDirect(fixture.bob))
        assertEquals(emptyList(), welcome.claims)
        assertEquals(0, initial.prepareCalls)
        assertEquals(1, intents.reservations) // Only a public retry ID; no package was claimed.
    }

    @Test
    fun untrustedDevicePinsPreventAnyKeyPackageClaim() = runTest {
        native.enrolled = true
        initial.trusted = false
        assertEquals(MlsCreationOutcome.UntrustedDirectory,
            provisioner().createDirect(fixture.bob))
        assertEquals(listOf(fixture.bob), creation.requests) // Empty MLS-only ID, never legacy.
        assertEquals(emptyList(), welcome.claims)
        assertEquals(emptyList(), welcome.published)
    }

    @Test
    fun ownerChangeBeforeRpcCannotCreateAnotherAccountsChat() = runTest {
        native.onEnrollment = { owner.userId.value = fixture.bob }
        assertEquals(MlsCreationOutcome.SessionChanged,
            provisioner().createDirect(fixture.bob))
        assertEquals(emptyList(), creation.requests)
    }

    private inner class FakeCreation : MlsConversationCreationRemoteDataSource {
        val requests = mutableListOf<String>()
        override suspend fun createDirect(friendId: String): String {
            requests += friendId
            return fixture.conversation
        }
        override suspend fun createGroup(memberIds: List<String>): String = error("Not used by direct creation")
        override suspend fun createNamedGroup(conversationId: String, memberIds: List<String>): String =
            error("Not used by direct creation")
    }

    private class FakeActivationState : MlsApplicationRemoteDataSource {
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
