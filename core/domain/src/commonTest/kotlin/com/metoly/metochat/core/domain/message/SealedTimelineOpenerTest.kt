@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.usecase.OpeningKeyState
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/**
 * The sealed rows of a timeline are opened once and then drawn from what was opened (ADR 0048).
 *
 * The regression this guards: an emission that decrypted nothing new — the common case, since the
 * timeline emits on every reaction, read cursor and send — used to come back **sealed**, and every
 * bubble in the chat fell back to the "needs a newer version" label while a message was on its way.
 */
class SealedTimelineOpenerTest {

    @Test
    fun anEmissionThatOnlyReusesOpenedMessagesStillCarriesTheirPlaintext() = runTest {
        var decryptions = 0
        val opener = SealedTimelineOpener(
            decryptMessage = { messageId ->
                decryptions += 1
                AppResult.Success(MessageContent.Text("opened ${messageId.value}"))
            },
        )
        val sealed = timeline(sealedMessage("message-1", ciphertext = "ciphertext-1"))

        val first = opener.open(sealed)
        // The same timeline again: nothing new to decrypt, and the plaintext must still be there.
        val second = opener.open(sealed)

        assertEquals(MessageContent.Text("opened message-1"), first.messages.single().content)
        assertEquals(MessageContent.Text("opened message-1"), second.messages.single().content)
        // One message, one decryption: the second emission came from what was opened.
        assertEquals(1, decryptions)
    }

    @Test
    fun anEditedRowIsOpenedAgainSoTheOldPlaintextCannotBeShown() = runTest {
        var plaintext = "before the edit"
        val opener = SealedTimelineOpener(decryptMessage = { AppResult.Success(MessageContent.Text(plaintext)) })
        opener.open(timeline(sealedMessage("message-1", ciphertext = "ciphertext-1")))

        plaintext = "after the edit"
        val edited = opener.open(timeline(sealedMessage("message-1", ciphertext = "ciphertext-2")))

        assertEquals(MessageContent.Text("after the edit"), edited.messages.single().content)
    }

    @Test
    fun aRowThatCannotBeOpenedStaysSealedAndIsReportedOnce() = runTest {
        val failures = mutableListOf<MessageError>()
        val opener = SealedTimelineOpener(
            decryptMessage = { AppResult.Failure(MessageError.DecryptionFailed) },
            onFailure = { _, error -> failures += error },
        )
        val sealed = timeline(sealedMessage("message-1", ciphertext = "ciphertext-1"))

        opener.open(sealed)
        val again = opener.open(sealed)

        assertIs<MessageContent.Encrypted>(again.messages.single().content)
        assertEquals<List<MessageError>>(listOf(MessageError.DecryptionFailed), failures)
    }

    @Test
    fun aMissingFirstKeyIsRetriedOnTheNextReadinessEmissionWithoutAcceptingAnyPlaintext() = runTest {
        var available = false
        var attempts = 0
        val opener = SealedTimelineOpener(decryptMessage = {
            attempts++
            if (available) AppResult.Success(MessageContent.Text("opened"))
            else AppResult.Failure(MessageError.KeyUnavailable)
        })
        val sealed = timeline(sealedMessage("message-1", ciphertext = "ciphertext-1"))

        val first = opener.openWithFailures(sealed)
        assertIs<MessageContent.Encrypted>(first.timeline.messages.single().content)
        assertEquals(mapOf(MessageId("message-1") to MessageError.KeyUnavailable), first.failures)

        available = true
        val second = opener.openWithFailures(sealed)
        assertEquals(MessageContent.Text("opened"), second.timeline.messages.single().content)
        assertEquals(emptyMap(), second.failures)
        assertEquals(2, attempts)
        assertEquals(second.timeline, opener.open(sealed))
        assertEquals(2, attempts)
    }

    @Test
    fun openingKeepsIndividualFailureReasonsWithoutShowingUntrustedContent() = runTest {
        val opener = SealedTimelineOpener(decryptMessage = { id ->
            AppResult.Failure(if (id.value == "message-1") MessageError.KeyUntrusted else MessageError.DecryptionFailed)
        })
        val result = opener.openWithFailures(timeline(
            sealedMessage("message-1", ciphertext = "ciphertext-1"),
            sealedMessage("message-2", ciphertext = "ciphertext-2"),
        ))

        assertEquals(2, result.failures.size)
        assertEquals(MessageError.KeyUntrusted, result.failures[MessageId("message-1")])
        assertEquals(MessageError.DecryptionFailed, result.failures[MessageId("message-2")])
        result.timeline.messages.forEach { assertIs<MessageContent.Encrypted>(it.content) }
    }

    @Test
    fun aChangedLocalIdentityOrPeerPinCannotReusePreviouslyOpenedPlaintext() = runTest {
        var keyState = OpeningKeyState("original-device", "original-pin", false)
        var allowDecrypt = true
        var attempts = 0
        val opener = SealedTimelineOpener(
            decryptMessage = {
                attempts++
                if (allowDecrypt) AppResult.Success(MessageContent.Text("original plaintext"))
                else AppResult.Failure(MessageError.DecryptionFailed)
            },
            currentKeyState = { keyState },
        )
        val sealed = timeline(sealedMessage("message-1", ciphertext = "ciphertext-1"))
        assertEquals(MessageContent.Text("original plaintext"), opener.open(sealed).messages.single().content)

        allowDecrypt = false
        keyState = keyState.copy(localIdentityKeyId = "replacement-device")
        assertIs<MessageContent.Encrypted>(opener.open(sealed).messages.single().content)
        keyState = keyState.copy(pinnedPeerKey = "replacement-pin")
        assertIs<MessageContent.Encrypted>(opener.open(sealed).messages.single().content)
        assertEquals(3, attempts)
    }

    @Test
    fun aChangedParticipantOrRejectedPinCannotReuseOpenedPlaintext() = runTest {
        var keyState = OpeningKeyState("device", "pin", false, "me", "peer")
        var canOpen = true
        var attempts = 0
        val opener = SealedTimelineOpener(
            decryptMessage = {
                attempts++
                if (canOpen) AppResult.Success(MessageContent.Text("opened"))
                else AppResult.Failure(MessageError.KeyUnavailable)
            },
            currentKeyState = { keyState },
        )
        val sealed = timeline(sealedMessage("message-1", ciphertext = "ciphertext-1"))
        assertEquals(MessageContent.Text("opened"), opener.open(sealed).messages.single().content)

        canOpen = false
        keyState = keyState.copy(peerAccountId = null)
        assertIs<MessageContent.Encrypted>(opener.open(sealed).messages.single().content)
        canOpen = true
        keyState = keyState.copy(peerAccountId = "peer")
        assertEquals(MessageContent.Text("opened"), opener.open(sealed).messages.single().content)

        canOpen = false
        keyState = keyState.copy(isPinUntrusted = true)
        assertIs<MessageContent.Encrypted>(opener.open(sealed).messages.single().content)
        assertEquals(4, attempts)
    }

    @Test
    fun aFailedTrustReadDoesNotReturnCachedPlaintext() = runTest {
        var readable = true
        val opener = SealedTimelineOpener(
            decryptMessage = { AppResult.Success(MessageContent.Text("opened")) },
            currentKeyState = {
                if (!readable) throw IllegalStateException("local trust store unavailable")
                OpeningKeyState("identity", "pin", false)
            },
        )
        val sealed = timeline(sealedMessage("message-1", ciphertext = "ciphertext-1"))
        opener.open(sealed)

        readable = false
        val result = opener.openWithFailures(sealed)
        assertIs<MessageContent.Encrypted>(result.timeline.messages.single().content)
        assertEquals(MessageError.KeyUnavailable, result.failures[MessageId("message-1")])
    }

    @Test
    fun plaintextMessagesAreLeftExactlyAsTheyCame() = runTest {
        val opener = SealedTimelineOpener(
            decryptMessage = { error("a plaintext timeline must not be decrypted") },
        )
        val plain = MessageTimeline(
            viewerId = UserId(USER),
            messages = listOf(message("message-1", MessageContent.Text("hello"))),
            isLoaded = true,
        )

        assertEquals(plain, opener.open(plain))
    }

    private fun timeline(vararg messages: Message) = MessageTimeline(
        viewerId = UserId(USER),
        messages = messages.toList(),
        isLoaded = true,
    )

    private fun sealedMessage(id: String, ciphertext: String) = message(
        id = id,
        content = MessageContent.Encrypted(ciphertext = ciphertext, nonce = "nonce", senderKeyId = "key"),
    )

    private fun message(id: String, content: MessageContent) = Message(
        id = MessageId(id),
        clientId = ClientMessageId("client-$id"),
        conversationId = ConversationId(CHAT),
        senderId = UserId(PEER),
        content = content,
        sentAt = SENT_AT,
    )

    private companion object {
        const val USER = "user-me"
        const val PEER = "user-peer"
        const val CHAT = "conversation-1"
        val SENT_AT: Instant = Instant.parse("2026-10-26T10:00:00Z")
    }
}
