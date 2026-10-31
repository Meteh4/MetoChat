@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.SealedContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
internal class MlsApplicationMessagesTest {
    private val alice = "11111111-1111-1111-1111-111111111111"
    private val bob = "22222222-2222-2222-2222-222222222222"
    private val conversation = "33333333-3333-3333-3333-333333333333"
    private val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
    private val device = "alice-phone-01"
    private val client = "44444444-4444-4444-4444-444444444444"
    private val owner = FakeLocalDataOwner(alice)
    private val native = FakeMlsApplicationStore(alice, device, groupId)
    private val remote = FakeMlsApplicationRemote(alice, groupId)
    private val online = MutableStateFlow(true)
    private val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var verified = true
    private val checkVerified: suspend (String, String) -> Boolean = { user, chat ->
        verified && user == alice && chat == conversation
    }

    private fun TestScope.service(): MlsApplicationMessages = MlsApplicationMessages(
        native = native, remote = remote,
        delivery = MlsApplicationDelivery(native, remote, owner, checkVerified),
        owner = owner, applicationScope = backgroundScope, verifiedForSend = checkVerified,
    )

    private fun TestScope.watch(service: MlsApplicationMessages): MutableList<AppResult<MessageTimeline, MessageError>> {
        val results = mutableListOf<AppResult<MessageTimeline, MessageError>>()
        backgroundScope.launch {
            service.observe(ConversationId(conversation), changes, online).collect { results += it }
        }
        runCurrent()
        return results
    }

    private fun text(id: String, body: String): ByteArray = SealedContent.encode(
        MessageContent.Text(body), SealedContent.Context(conversation, id),
    )

    @Test
    fun textSendUsesNativeProtectedOutboxAndShowsOnlyProtectedHistory() = runTest {
        val service = service()
        val outcome = service.sendText(conversation, client, "secret")
        assertTrue(outcome is MlsTextSendOutcome.Confirmed)
        assertEquals(1, native.prepareCalls)
        assertEquals(1, remote.sent.size)
        assertEquals(null, native.receiveCursor(alice, conversation), "A send ack is not a receive cursor")

        val seen = watch(service)
        assertEquals(listOf("secret"), seen.filterIsInstance<AppResult.Success<MessageTimeline>>()
            .last().data.messages.map { (it.content as MessageContent.Text).body })
        assertEquals(1, native.completed.size, "Own wire is opened in receive order after the ack")
        assertEquals(remote.rows.single().id, native.receiveCursor(alice, conversation)?.messageId)
    }

    @Test
    fun unverifiedMlsGroupCannotAdvanceRatchetOrSendEvenWithActivatedServerState() = runTest {
        verified = false
        val result = service().sendText(conversation, client, "do not transmit")
        assertEquals(MlsTextSendOutcome.Failed(MessageError.VerificationRequired), result)
        assertEquals(0, native.prepareCalls)
        assertTrue(remote.sent.isEmpty())
    }

    @Test
    fun oversizedDraftNeverReachesTheRatchetOrRelay() = runTest {
        val result = service().sendText(conversation, client, "x".repeat(4001))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.TooLong(4000)), result)
        assertEquals(0, native.prepareCalls)
        assertTrue(remote.sent.isEmpty())
    }

    @Test
    fun lostSendResponseRetriesTheSameNativeWireAndRefusesChangedDraft() = runTest {
        val service = service()
        remote.onSend = { error("simulated lost response") }
        assertEquals(MlsTextSendOutcome.Failed(MessageError.Network), service.sendText(conversation, client, "secret"))
        assertEquals(1, native.prepareCalls)
        assertEquals(MlsTextSendOutcome.Failed(MessageError.Network), service.sendText(conversation,
            "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa", "too early"))
        assertEquals(MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown),
            service.sendText(conversation, client, "changed draft"))
        remote.onSend = {}
        assertTrue(service.sendText(conversation, client, "secret") is MlsTextSendOutcome.Confirmed)
        assertEquals(1, native.prepareCalls)
        assertEquals(remote.sent[0], remote.sent.last(), "A retry uses the exact committed wire")
    }

    @Test
    fun committedAttemptSurvivesAReplyLossAndResumesWithoutPlaintextDraft() = runTest {
        val service = service()
        remote.onSend = { error("simulated disconnect") }
        assertEquals(MlsTextSendOutcome.Failed(MessageError.Network), service.sendText(conversation, client, "secret"))
        assertEquals(1, native.pending(alice).size)
        remote.onSend = {}
        service.resumePending()
        assertEquals(1, native.prepareCalls)
        assertTrue(native.pending(alice).isEmpty())
        val stored = native.history(alice, conversation, null, 10).single()
        val opened = SealedContent.openMls(stored.content, SealedContent.Context(conversation, client))
        assertEquals("secret", ((opened as SealedContent.Opened.Content).content as MessageContent.Text).body)
    }

    @Test
    fun offlineBacklogIsReadOldestFirstWithAStableServerCursor() = runTest {
        val service = service()
        val ids = (0..100).map { n -> "55555555-5555-5555-5555-${n.toString().padStart(12, '0')}" }
        ids.forEachIndexed { index, id ->
            val clientId = "66666666-6666-6666-6666-${index.toString().padStart(12, '0')}"
            remote.rows += remote.row(id, clientId, conversation, bob)
            native.incomingContent[id] = text(clientId, "private $index")
        }
        val results = watch(service)
        assertEquals(ids, native.completed)
        assertEquals(listOf(null, 100L), remote.fetchCursors)
        assertEquals(ids.last(), native.receiveCursor(alice, conversation)?.messageId)
        val latest = results.filterIsInstance<AppResult.Success<MessageTimeline>>().last().data
        assertEquals(100, latest.messages.size)
        assertTrue(latest.hasOlderMessages)
        assertEquals(AppResult.Success(Unit), service.loadOlder(conversation))
        runCurrent()
        val expanded = results.filterIsInstance<AppResult.Success<MessageTimeline>>().last().data
        assertEquals(101, expanded.messages.size)
        assertEquals("private 100", (expanded.messages.first().content as MessageContent.Text).body)
        assertFalse(expanded.hasOlderMessages)
    }

    @Test
    fun transactionTimestampsAndRandomIdsCannotReorderRatchetReceives() = runTest {
        val first = remote.row("99999999-9999-9999-9999-999999999998", client, conversation, bob,
            createdAt = Instant.parse("2026-12-08T14:00:00Z"), deliveryOrder = 1L)
        val secondClient = "88888888-8888-8888-8888-888888888888"
        val second = remote.row("00000000-0000-0000-0000-000000000001", secondClient, conversation, bob,
            createdAt = Instant.parse("2026-12-08T12:00:00Z"), deliveryOrder = 2L)
        remote.rows += listOf(first, second)
        native.incomingContent[first.id] = text(client, "first committed")
        native.incomingContent[second.id] = text(secondClient, "second committed")
        watch(service())
        assertEquals(listOf(first.id, second.id), native.completed)
        assertEquals(2L, native.receiveCursor(alice, conversation)?.deliveryOrder)
    }

    @Test
    fun damagedInnerBindingStopsTheFeedWithoutSkippingTheNextWire() = runTest {
        val first = remote.row("77777777-7777-7777-7777-777777777771", client, conversation, bob)
        val nextClient = "88888888-8888-8888-8888-888888888888"
        val second = remote.row("77777777-7777-7777-7777-777777777772", nextClient, conversation, bob,
            deliveryOrder = 2L)
        remote.rows += listOf(first, second)
        native.incomingContent[first.id] = text(nextClient, "replayed under another id")
        native.incomingContent[second.id] = text(nextClient, "valid")
        val service = service()
        val results = watch(service)
        assertTrue(results.contains(AppResult.Failure(MessageError.DecryptionFailed)))
        assertEquals(emptyList(), native.completed)
        assertEquals(null, native.receiveCursor(alice, conversation))

        native.incomingContent[first.id] = text(client, "first")
        changes.emit(Unit)
        runCurrent()
        assertEquals(listOf(first.id, second.id), native.completed)
        assertEquals(second.id, native.receiveCursor(alice, conversation)?.messageId)
    }

    @Test
    fun spoofedRelaySenderCannotBeDisplayedOrAcknowledged() = runTest {
        val row = remote.row("99999999-9999-9999-9999-999999999991", client, conversation, bob)
        remote.rows += row
        native.incomingContent[row.id] = text(client, "not from Bob")
        native.authenticatedSenders[row.id] = alice
        val results = watch(service())
        assertTrue(results.contains(AppResult.Failure(MessageError.DecryptionFailed)))
        assertEquals(emptyList(), native.completed)
        assertEquals(null, native.receiveCursor(alice, conversation))
    }

    @Test
    fun nativeRefusalKeepsTheCursorForAnExactLaterRetry() = runTest {
        val row = remote.row("99999999-9999-9999-9999-999999999992", client, conversation, bob)
        remote.rows += row
        native.incomingContent[row.id] = text(client, "valid")
        native.failNextStage = true
        val service = service()
        val results = watch(service)
        assertTrue(results.contains(AppResult.Failure(MessageError.DecryptionFailed)))
        assertEquals(null, native.receiveCursor(alice, conversation))
        changes.emit(Unit)
        runCurrent()
        assertEquals(listOf(row.id), native.completed)
    }

    @Test
    fun ownerChangeDuringFetchDoesNotCommitAnotherAccountsWire() = runTest {
        val row = remote.row("99999999-9999-9999-9999-999999999993", client, conversation, bob)
        remote.rows += row
        native.incomingContent[row.id] = text(client, "must not show")
        remote.onFetch = { owner.userId.value = bob }
        watch(service())
        assertEquals(emptyList(), native.completed)
        assertEquals(null, native.receiveCursor(alice, conversation))
    }
}
