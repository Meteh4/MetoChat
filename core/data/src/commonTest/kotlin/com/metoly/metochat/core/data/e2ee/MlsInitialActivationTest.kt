@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedWireDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

internal class MlsInitialActivationTest {
    private val fixture = MlsWelcomeTestFixture
    private val owner = FakeLocalDataOwner(fixture.alice)
    private val native = FakeMlsNativeStore()
    private val welcome = FakeMlsWelcomeRemote()
    private val application = FakeApplication()
    private val activation = MlsInitialActivation(welcome, application, native, owner)
    private val prepared = fixture.prepared()

    init {
        native.existing = MlsProtectedWelcome(fixture.alice, prepared)
        welcome.confirmed = welcome.row(prepared)
    }

    @Test
    fun receiptPendingDoesNotEnableOrBypassNativeGroup() = runTest {
        assertEquals(MlsInitialActivationOutcome.RetryActivation,
            activation.activate(fixture.conversation, fixture.aliceDevice))
        assertEquals(listOf(fixture.aliceDevice), welcome.activated)
        assertEquals(1, application.reads)
        assertEquals(emptyList(), welcome.revisionRepairs,
            "Direct chats and general activation never request the named-group repair")
    }

    @Test
    fun namedGroupRepairNeedsTheExactNativeWelcomeAndNeverForgesAReceipt() = runTest {
        assertEquals(MlsInitialActivationOutcome.RetryActivation,
            activation.activate(fixture.conversation, fixture.aliceDevice,
                repairNamedGroupRevision = true))
        assertEquals(listOf(Triple(fixture.conversation, prepared.bootstrapId, fixture.aliceDevice)),
            welcome.revisionRepairs)
        assertEquals(listOf(fixture.aliceDevice), welcome.activated)
        assertEquals(2, application.reads) // Check prior state, then confirm actual activation.
        application.current = state()
        assertEquals(MlsInitialActivationOutcome.Enabled(prepared.groupId),
            activation.activate(fixture.conversation, fixture.aliceDevice,
                repairNamedGroupRevision = true))
        assertEquals(1, welcome.revisionRepairs.size,
            "An already activated group must not roll back its membership revision")
    }

    @Test
    fun unsafeOrUntrustedGroupRevisionNeverInvokesActivation() = runTest {
        welcome.rejectRevisionRepair = true
        assertEquals(MlsInitialActivationOutcome.RetryActivation,
            activation.activate(fixture.conversation, fixture.aliceDevice,
                repairNamedGroupRevision = true))
        assertEquals(emptyList(), welcome.activated)
        native.trusted = false
        assertEquals(MlsInitialActivationOutcome.UntrustedDirectory,
            activation.activate(fixture.conversation, fixture.aliceDevice,
                repairNamedGroupRevision = true))
        assertEquals(1, welcome.revisionRepairs.size)
        native.trusted = true
        welcome.confirmed = welcome.row(prepared).copy(welcomeWire = "forged")
        assertEquals(MlsInitialActivationOutcome.PublicationConflict,
            activation.activate(fixture.conversation, fixture.aliceDevice,
                repairNamedGroupRevision = true))
        assertEquals(1, welcome.revisionRepairs.size)
    }

    @Test
    fun exactCommittedGroupMustBeReloadedBeforeReportingEnabled() = runTest {
        application.current = state()
        assertEquals(MlsInitialActivationOutcome.Enabled(prepared.groupId),
            activation.activate(fixture.conversation, fixture.aliceDevice))
        assertEquals(1, native.verifyCalls)
        assertEquals(2, native.loadCalls) // Initial load and post-cutover native reopen.
    }

    @Test
    fun lostActivationResponseOnlySucceedsAfterExactStateRead() = runTest {
        welcome.onActivate = { error("timeout after server commit") }
        application.current = state()
        assertEquals(MlsInitialActivationOutcome.Enabled(prepared.groupId),
            activation.activate(fixture.conversation, fixture.aliceDevice))
        application.current = state().copy(groupId = "unexpected")
        assertEquals(MlsInitialActivationOutcome.ConfirmationUnknown,
            activation.activate(fixture.conversation, fixture.aliceDevice))
        application.current = state().copy(roster = prepared.roster.dropLast(1))
        assertEquals(MlsInitialActivationOutcome.ConfirmationUnknown,
            activation.activate(fixture.conversation, fixture.aliceDevice))
        application.current = state().copy(transitionPending = true)
        assertEquals(MlsInitialActivationOutcome.ConfirmationUnknown,
            activation.activate(fixture.conversation, fixture.aliceDevice))
    }

    @Test
    fun missingNativeGroupAndUntrustedPinsNeverCallRelay() = runTest {
        native.existing = null
        assertEquals(MlsInitialActivationOutcome.NoPreparedWelcome,
            activation.activate(fixture.conversation, fixture.aliceDevice))
        native.existing = MlsProtectedWelcome(fixture.alice, prepared)
        native.trusted = false
        assertEquals(MlsInitialActivationOutcome.UntrustedDirectory,
            activation.activate(fixture.conversation, fixture.aliceDevice))
        assertEquals(emptyList(), welcome.activated)
    }

    @Test
    fun conflictingOrUnpublishedWelcomeCannotActivate() = runTest {
        welcome.confirmed = welcome.row(prepared).copy(welcomeWire = "different wire")
        assertEquals(MlsInitialActivationOutcome.PublicationConflict,
            activation.activate(fixture.conversation, fixture.aliceDevice))
        welcome.confirmed = null
        assertEquals(MlsInitialActivationOutcome.PublicationUnconfirmed,
            activation.activate(fixture.conversation, fixture.aliceDevice))
        assertEquals(emptyList(), welcome.activated)
    }

    @Test
    fun switchOfOwnerDuringRelayCannotReportEnabledForPreviousAccount() = runTest {
        application.current = state()
        welcome.onActivate = { owner.userId.value = fixture.bob }
        assertEquals(MlsInitialActivationOutcome.SessionChanged,
            activation.activate(fixture.conversation, fixture.aliceDevice))
        assertEquals(0, application.reads)
    }

    private fun state() = MlsConversationStateDto(true, prepared.groupId, 1,
        prepared.membershipRevision, prepared.roster)

    private inner class FakeApplication : MlsApplicationRemoteDataSource {
        var current: MlsConversationStateDto? = null
        var reads = 0
        override suspend fun state(conversationId: String): MlsConversationStateDto? {
            reads++
            return current
        }
        override suspend fun send(prepared: MlsPreparedWireDto): MlsApplicationMessageDto = error("unused")
        override suspend fun confirm(conversationId: String, clientId: String): MlsApplicationMessageDto? =
            error("unused")
        override suspend fun fetch(
            conversationId: String, beforeCreatedAt: Instant?, beforeId: String?, limit: Int,
        ): List<MlsApplicationMessageDto> = error("unused")
        override suspend fun fetchAfter(
            conversationId: String, afterDeliveryOrder: Long?, limit: Int,
        ): List<MlsApplicationMessageDto> = error("unused")
    }
}
