@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.domain.message.repository.MlsReadBoundary
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

internal class NativeMlsNotificationActionsTest {
    private val ownerId = UserId("11111111-1111-1111-1111-111111111111")
    private val otherId = UserId("22222222-2222-2222-2222-222222222222")
    private val chat = ConversationId("33333333-3333-3333-3333-333333333333")
    private val message = MessageId("44444444-4444-4444-4444-444444444444")
    private val order = 7L

    @Test
    fun replyRefusesChangedOwnerAndNeverCallsTheSenderForAnotherAccount() = runTest {
        val owner = FakeLocalDataOwner(ownerId.value)
        var sends = 0
        val actions = NativeMlsNotificationActions(owner,
            enqueueMls = { _, _, _ -> sends++; AppResult.Success(Unit) },
            nativeBoundary = { _, _, _, _ -> MlsReadBoundary.Unavailable },
            markMlsRemote = { _, _ -> error("must not read") },
        )
        assertEquals(AppResult.Failure(MessageError.SessionExpired),
            actions.queueReply(chat, otherId, "private reply"))
        assertEquals(0, sends)
        assertEquals(AppResult.Success(Unit), actions.queueReply(chat, ownerId, "private reply"))
        assertEquals(1, sends)
        owner.userId.value = otherId.value
        assertEquals(AppResult.Failure(MessageError.SessionExpired),
            actions.queueReply(chat, ownerId, "private reply"))
        assertEquals(1, sends)
    }

    @Test
    fun readRequiresExactNativeMessageOrderAndRemoteConfirmation() = runTest {
        val owner = FakeLocalDataOwner(ownerId.value)
        val committed = mutableListOf<Long>()
        var nativeChecks = 0
        var remoteCalls = 0
        var native: MlsReadBoundary = MlsReadBoundary.Ready(message, order)
        var remoteOrder = order
        val actions = NativeMlsNotificationActions(owner,
            enqueueMls = { _, _, _ -> error("read must not send") },
            nativeBoundary = { conversation, id, recipient, requested ->
                nativeChecks++
                assertEquals(chat.value, conversation)
                assertEquals(message.value, id)
                assertEquals(ownerId.value, recipient)
                assertEquals(order, requested)
                native
            },
            markMlsRemote = { conversation, id ->
                remoteCalls++
                assertEquals(chat.value, conversation)
                assertEquals(message.value, id)
                remoteOrder
            },
            readCommitted = { _, _, confirmed -> committed += confirmed },
        )
        assertEquals(AppResult.Failure(ConversationError.SessionExpired),
            actions.markRead(chat, message, otherId, order))
        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable),
            actions.markRead(chat, message, ownerId, 0))
        assertEquals(0, nativeChecks)
        native = MlsReadBoundary.Unavailable
        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable),
            actions.markRead(chat, message, ownerId, order))
        native = MlsReadBoundary.Ready(MessageId("another-message"), order)
        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable),
            actions.markRead(chat, message, ownerId, order))
        native = MlsReadBoundary.Ready(message, order + 1)
        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable),
            actions.markRead(chat, message, ownerId, order))
        assertEquals(0, remoteCalls)
        native = MlsReadBoundary.Ready(message, order)
        remoteOrder = 0
        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable),
            actions.markRead(chat, message, ownerId, order))
        remoteOrder = order + 1
        assertEquals(AppResult.Failure(ConversationError.EncryptionUnavailable),
            actions.markRead(chat, message, ownerId, order))
        assertEquals(emptyList(), committed)
        remoteOrder = order
        assertEquals(AppResult.Success(Unit), actions.markRead(chat, message, ownerId, order))
        assertEquals(listOf(order), committed)
    }

    @Test
    fun remoteReadFailureDoesNotNotifyTheReadCommitListener() = runTest {
        var callbacks = 0
        val actions = NativeMlsNotificationActions(FakeLocalDataOwner(ownerId.value),
            enqueueMls = { _, _, _ -> error("read must not send") },
            nativeBoundary = { _, _, _, _ -> MlsReadBoundary.Ready(message, order) },
            markMlsRemote = { _, _ -> error("simulated network failure") },
            readCommitted = { _, _, _ -> callbacks++ },
        )
        val result = actions.markRead(chat, message, ownerId, order)
        kotlin.test.assertTrue(result is AppResult.Failure)
        assertEquals(0, callbacks)
    }

    @Test
    fun ownerSwitchDuringReadCannotCommitANotificationCursor() = runTest {
        val owner = FakeLocalDataOwner(ownerId.value)
        var callbacks = 0
        val actions = NativeMlsNotificationActions(owner,
            enqueueMls = { _, _, _ -> AppResult.Success(Unit) },
            nativeBoundary = { _, _, _, _ -> MlsReadBoundary.Ready(message, order) },
            markMlsRemote = { _, _ -> owner.userId.value = otherId.value; order },
            readCommitted = { _, _, _ -> callbacks++ },
        )
        assertEquals(AppResult.Failure(ConversationError.SessionExpired),
            actions.markRead(chat, message, ownerId, order))
        assertEquals(0, callbacks)
    }
}
