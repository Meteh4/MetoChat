@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedWireDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

internal class MlsApplicationDeliveryTest {
    private val userId = "33333333-3333-3333-3333-333333333333"
    private val clientId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
    private val messageId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
    private val conversationId = "11111111-1111-1111-1111-111111111111"
    private val prepared = MlsPreparedWireDto(
        conversationId = conversationId,
        clientId = clientId,
        senderDeviceId = "alice-phone-01",
        groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ=",
        epoch = 4,
        membershipRevision = 6,
        wireVersion = 1,
        roster = listOf(MlsWireRecipientDto(userId, 1, "alice-phone-01", "pinned-key", "identity")),
        wire = "previously-committed-native-wire",
    )
    private val owner = FakeLocalDataOwner(userId)
    private val outbox = FakeProtectedOutbox(MlsProtectedAttempt(userId, prepared))
    private val remote = FakeRemote()
    private var verified = true
    private val delivery = MlsApplicationDelivery(outbox, remote, owner) { user, chat ->
        verified && user == userId && chat == conversationId
    }

    @Test
    fun preparedWireIsSentOnceAndAcknowledgedOnlyOnExactResponse() = runTest {
        assertEquals(MlsDeliveryOutcome.Confirmed(messageId), delivery.sendCommitted(clientId))
        assertEquals(listOf(prepared), remote.sent)
        assertEquals(listOf(clientId to messageId), outbox.acknowledgements)
        assertEquals(1L, outbox.lastDeliveryOrder, "The native sender ACK must keep relay order")
    }

    @Test
    fun exactServerRoleSnapshotReachesTheProtectedOutbox() = runTest {
        remote.response = remote.reply().copy(senderWasGroupAdmin = true)
        assertEquals(MlsDeliveryOutcome.Confirmed(messageId), delivery.sendCommitted(clientId))
        assertEquals(true, outbox.lastAdminAtSend)
    }

    @Test
    fun aDemotedAuthorCanReadBackAnOldExactAckWithoutAnyNewSend() = runTest {
        verified = false
        remote.current = null // The group may have advanced since this historical send.
        remote.confirmed = remote.reply().copy(senderWasGroupAdmin = true)
        assertEquals(MlsDeliveryOutcome.Confirmed(messageId), delivery.confirmCommitted(clientId))
        assertEquals(true, outbox.lastAdminAtSend)
        assertEquals(emptyList(), remote.sent)
    }

    @Test
    fun zeroRelayOrderCannotBeAcknowledgedEvenWithAnExactCiphertext() = runTest {
        remote.response = remote.reply().copy(deliveryOrder = 0)
        assertEquals(MlsDeliveryOutcome.ConfirmationUnknown, delivery.sendCommitted(clientId))
        assertEquals(emptyList(), outbox.acknowledgements)
    }

    @Test
    fun missingRelayRowIsDistinctFromAnInexactAckAndReadbackNeverSends() = runTest {
        assertEquals(MlsDeliveryOutcome.ReadbackMissing, delivery.confirmCommitted(clientId))
        assertEquals(emptyList(), remote.sent)
        assertEquals(emptyList(), outbox.acknowledgements)
    }

    @Test
    fun readOnlyRecoveryNeedsAnExactNativeOutboxAndWire() = runTest {
        remote.confirmed = remote.reply().copy(wire = "different-wire")
        assertEquals(MlsDeliveryOutcome.ConfirmationUnknown, delivery.confirmCommitted(clientId))
        assertEquals(emptyList(), outbox.acknowledgements)
        outbox.attempt = null
        assertEquals(MlsDeliveryOutcome.NoPreparedWire, delivery.confirmCommitted(clientId))
        assertEquals(emptyList(), remote.sent)
    }

    @Test
    fun missingNativeOutboxNeverConstructsWireFromPlaintext() = runTest {
        outbox.attempt = null
        assertEquals(MlsDeliveryOutcome.NoPreparedWire, delivery.sendCommitted(clientId))
        assertEquals(emptyList(), remote.sent)
    }

    @Test
    fun lockedNativeStoreCannotFallBackToPlaintextOrNetwork() = runTest {
        outbox.loadError = true
        assertEquals(MlsDeliveryOutcome.ProtectedStoreUnavailable, delivery.sendCommitted(clientId))
        assertEquals(emptyList(), remote.sent)
    }

    @Test
    fun modeUnavailableAndNetworkErrorNeverFallBackToLegacySend() = runTest {
        remote.current = null
        assertEquals(MlsDeliveryOutcome.NotEnabled, delivery.sendCommitted(clientId))
        remote.current = MlsConversationStateDto(true, prepared.groupId, 4, 6)
        remote.stateError = true
        assertEquals(MlsDeliveryOutcome.RetryExactWire, delivery.sendCommitted(clientId))
        assertEquals(emptyList(), remote.sent)
        assertEquals(emptyList(), outbox.acknowledgements)
    }

    @Test
    fun changedTrustStopsEvenPreviouslyCommittedWireFromBeingTransmitted() = runTest {
        verified = false
        assertEquals(MlsDeliveryOutcome.VerificationRequired, delivery.sendCommitted(clientId))
        assertEquals(emptyList(), remote.sent)
        remote.confirmed = remote.reply()
        assertEquals(MlsDeliveryOutcome.Confirmed(messageId), delivery.sendCommitted(clientId))
        assertEquals(emptyList(), remote.sent) // Read-only exact confirmation is still safe.
    }

    @Test
    fun lostSendResponseConfirmsSameWireWithoutReencrypting() = runTest {
        remote.sendError = true
        remote.confirmed = remote.reply()
        assertEquals(MlsDeliveryOutcome.Confirmed(messageId), delivery.sendCommitted(clientId))
        assertEquals(listOf(prepared), remote.sent)
        assertEquals(listOf(clientId to messageId), outbox.acknowledgements)
    }

    @Test
    fun epochChangeOnlyConfirmsOldWireAndDoesNotPostStaleCiphertext() = runTest {
        remote.current = MlsConversationStateDto(true, prepared.groupId, 5, 6)
        assertEquals(MlsDeliveryOutcome.StaleEpoch, delivery.sendCommitted(clientId))
        remote.confirmError = true
        assertEquals(MlsDeliveryOutcome.RetryExactWire, delivery.sendCommitted(clientId))
        remote.confirmError = false
        remote.confirmed = remote.reply()
        assertEquals(MlsDeliveryOutcome.Confirmed(messageId), delivery.sendCommitted(clientId))
        assertEquals(emptyList(), remote.sent)
        assertEquals(listOf(clientId to messageId), outbox.acknowledgements)
    }

    @Test
    fun pendingGroupTransitionCannotTransmitEvenAnOldMatchingRoster() = runTest {
        remote.current = remote.current?.copy(transitionPending = true)
        assertEquals(MlsDeliveryOutcome.StaleEpoch, delivery.sendCommitted(clientId))
        assertEquals(emptyList(), remote.sent)
        remote.confirmed = remote.reply()
        assertEquals(MlsDeliveryOutcome.Confirmed(messageId), delivery.sendCommitted(clientId))
        assertEquals(emptyList(), remote.sent, "only an exact prior acceptance may be read back")
    }

    @Test
    fun changedOrMissingRosterAtTheSameEpochOnlyConfirmsExactOldWire() = runTest {
        remote.current = remote.current?.copy(roster = prepared.roster.map { member ->
            member.copy(signatureKey = "substituted-key")
        })
        assertEquals(MlsDeliveryOutcome.StaleEpoch, delivery.sendCommitted(clientId))
        assertEquals(emptyList(), remote.sent)
        remote.current = remote.current?.copy(roster = emptyList())
        assertEquals(MlsDeliveryOutcome.StaleEpoch, delivery.sendCommitted(clientId))
        assertEquals(emptyList(), remote.sent)
        remote.confirmed = remote.reply()
        assertEquals(MlsDeliveryOutcome.Confirmed(messageId), delivery.sendCommitted(clientId))
        assertEquals(emptyList(), remote.sent)
        assertEquals(listOf(clientId to messageId), outbox.acknowledgements)
    }

    @Test
    fun dishonestOrMismatchedRelayResponseCannotConfirmOutbox() = runTest {
        remote.response = remote.reply().copy(wire = "different-wire")
        assertEquals(MlsDeliveryOutcome.ConfirmationUnknown, delivery.sendCommitted(clientId))
        assertEquals(emptyList(), outbox.acknowledgements)
        remote.sendError = true
        remote.confirmed = remote.reply().copy(roster = emptyList())
        assertEquals(MlsDeliveryOutcome.ConfirmationUnknown, delivery.sendCommitted(clientId))
        assertEquals(emptyList(), outbox.acknowledgements)
    }

    @Test
    fun accountSwitchWhileSendingDoesNotAcknowledgeAnotherOwnersOutbox() = runTest {
        remote.onSend = { owner.userId.value = "44444444-4444-4444-4444-444444444444" }
        assertEquals(MlsDeliveryOutcome.SessionChanged, delivery.sendCommitted(clientId))
        assertEquals(emptyList(), outbox.acknowledgements)
    }

    private inner class FakeProtectedOutbox(initial: MlsProtectedAttempt) : MlsProtectedOutbox {
        var attempt: MlsProtectedAttempt? = initial
        var loadError = false
        val acknowledgements = mutableListOf<Pair<String, String>>()
        var lastAdminAtSend: Boolean? = null
        var lastDeliveryOrder: Long? = null
        override suspend fun load(clientId: String): MlsProtectedAttempt? {
            if (loadError) error("encrypted store unavailable")
            return attempt?.takeIf { it.prepared.clientId == clientId }
        }

        override suspend fun acknowledge(clientId: String, messageId: String, createdAt: Instant,
            deliveryOrder: Long, senderWasGroupAdmin: Boolean) {
            acknowledgements += clientId to messageId
            lastDeliveryOrder = deliveryOrder
            lastAdminAtSend = senderWasGroupAdmin
        }
    }

    private inner class FakeRemote : MlsApplicationRemoteDataSource {
        var current: MlsConversationStateDto? = MlsConversationStateDto(true, prepared.groupId, 4, 6,
            prepared.roster)
        var stateError = false
        var sendError = false
        var confirmError = false
        var confirmed: MlsApplicationMessageDto? = null
        var response: MlsApplicationMessageDto? = null
        var onSend: () -> Unit = {}
        val sent = mutableListOf<MlsPreparedWireDto>()

        fun reply(): MlsApplicationMessageDto = MlsApplicationMessageDto(
            id = messageId,
            conversationId = prepared.conversationId,
            senderId = userId,
            senderDeviceId = prepared.senderDeviceId,
            clientId = prepared.clientId,
            groupId = prepared.groupId,
            epoch = prepared.epoch,
            membershipRevision = prepared.membershipRevision,
            wireVersion = prepared.wireVersion,
            wire = prepared.wire,
            roster = prepared.roster,
            createdAt = Instant.parse("2026-12-03T12:00:00Z"),
            deliveryOrder = 1,
        )

        override suspend fun state(conversationId: String): MlsConversationStateDto? {
            if (stateError) error("transport failed")
            return current
        }

        override suspend fun send(prepared: MlsPreparedWireDto): MlsApplicationMessageDto {
            sent += prepared
            onSend()
            if (sendError) error("response lost")
            return response ?: reply()
        }

        override suspend fun confirm(conversationId: String, clientId: String): MlsApplicationMessageDto? {
            if (confirmError) error("confirmation request failed")
            return confirmed
        }

        override suspend fun fetch(
            conversationId: String,
            beforeCreatedAt: Instant?,
            beforeId: String?,
            limit: Int,
        ): List<MlsApplicationMessageDto> = emptyList()
        override suspend fun fetchAfter(
            conversationId: String, afterDeliveryOrder: Long?, limit: Int,
        ): List<MlsApplicationMessageDto> = emptyList()
    }
}
