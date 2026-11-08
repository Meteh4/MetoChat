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
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.SealedContent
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
                AppResult.Success(opened("opened ${messageId.value}"))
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
    fun aProgressOnlyEmissionReusesTheOpenedFrameWithoutWalkingMessagesAgain() = runTest {
        val rows = CountingMessages(listOf(sealedMessage("message-1", ciphertext = "ciphertext-1")))
        var decryptions = 0
        val opener = SealedTimelineOpener(
            decryptMessage = { messageId ->
                decryptions++
                AppResult.Success(opened("opened ${messageId.value}"))
            },
        )
        val source = MessageTimeline(viewerId = UserId(USER), messages = rows, isLoaded = true)
        val outgoing = OutgoingMessage(
            clientId = ClientMessageId("client-upload"),
            conversationId = ConversationId(CHAT),
            content = MessageContent.Text("upload"),
            createdAt = SENT_AT,
            status = OutgoingMessageStatus.Uploading(0.4f),
        )

        val first = opener.openWithFailures(source)
        val readsAfterFirst = rows.reads
        val next = opener.openWithFailures(
            source.copy(outgoing = listOf(outgoing.copy(status = OutgoingMessageStatus.Uploading(0.65f)))),
        )

        assertEquals(1, decryptions)
        assertEquals(readsAfterFirst, rows.reads)
        assertEquals(MessageContent.Text("opened message-1"), next.timeline.messages.single().content)
        assertEquals(0.65f, (next.timeline.outgoing.single().status as OutgoingMessageStatus.Uploading).progress)
        assertEquals(first.failures, next.failures)
    }

    @Test
    fun invalidateClearsTheWholeFrameAndPerMessagePlaintext() = runTest {
        var decryptions = 0
        val opener = SealedTimelineOpener(decryptMessage = {
            decryptions++
            AppResult.Success(opened("opened"))
        })
        val sealed = timeline(sealedMessage("message-1", ciphertext = "ciphertext-1"))

        opener.open(sealed)
        opener.invalidate()
        opener.open(sealed)

        assertEquals(2, decryptions)
    }

    @Test
    fun anEditedRowIsOpenedAgainSoTheOldPlaintextCannotBeShown() = runTest {
        var plaintext = "before the edit"
        val opener = SealedTimelineOpener(decryptMessage = { AppResult.Success(opened(plaintext)) })
        opener.open(timeline(sealedMessage("message-1", ciphertext = "ciphertext-1")))

        plaintext = "after the edit"
        val edited = opener.open(timeline(sealedMessage("message-1", ciphertext = "ciphertext-2")))

        assertEquals(MessageContent.Text("after the edit"), edited.messages.single().content)
    }

    @Test
    fun aChangedGroupSignatureOrEpochCannotReuseACachedQuote() = runTest {
        val quote = ReplyPreview(MessageId("quoted"), UserId(PEER), MessageKind.Text, "private")
        var canOpen = true
        var attempts = 0
        val opener = SealedTimelineOpener(decryptMessage = {
            attempts++
            if (canOpen) AppResult.Success(opened("answer", quote))
            else AppResult.Failure(MessageError.DecryptionFailed)
        })
        val signed = sealedMessage("reply", "ciphertext").copy(
            content = MessageContent.Encrypted("ciphertext", "nonce", "key", signature = "valid", groupEpoch = 1),
            replyTo = quote.copy(text = ""),
        )
        assertEquals(quote, opener.open(timeline(signed)).messages.single().replyTo)

        canOpen = false
        val tampered = signed.copy(content = (signed.content as MessageContent.Encrypted).copy(signature = "wrong"))
        val result = opener.open(timeline(tampered))
        assertIs<MessageContent.Encrypted>(result.messages.single().content)
        assertEquals("", result.messages.single().replyTo?.text)
        assertEquals(2, attempts)
        val changedEpoch = signed.copy(content = (signed.content as MessageContent.Encrypted).copy(groupEpoch = 2))
        assertIs<MessageContent.Encrypted>(opener.open(timeline(changedEpoch)).messages.single().content)
        assertEquals(3, attempts)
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
            if (available) AppResult.Success(opened("opened"))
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
                if (allowDecrypt) AppResult.Success(opened("original plaintext"))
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
                if (canOpen) AppResult.Success(opened("opened"))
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
            decryptMessage = { AppResult.Success(opened("opened")) },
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
    fun aSealedQuoteSurvivesCacheHitsAndReopeningWithoutTheQuotedMessageOnThePage() = runTest {
        val generic = ReplyPreview(MessageId("quoted"), UserId(PEER), MessageKind.Text)
        val sealed = generic.copy(text = "What time is it?")
        var decryptions = 0
        val opener = SealedTimelineOpener(decryptMessage = {
            decryptions++
            AppResult.Success(opened("At seven", sealed))
        })
        val row = sealedMessage("reply", "ciphertext").copy(replyTo = generic)

        assertEquals(sealed, opener.open(timeline(row)).messages.single().replyTo)
        assertEquals(sealed, opener.open(timeline(row)).messages.single().replyTo)
        assertEquals(1, decryptions)
        // A server deletion must hide the old quote even if the reply ciphertext was cached.
        val deleted = generic.copy(kind = MessageKind.Deleted)
        assertEquals(deleted, opener.open(timeline(row.copy(replyTo = deleted))).messages.single().replyTo)
    }

    @Test
    fun aServerLinkToAnotherMessageCannotDisplayTheSealedPreview() = runTest {
        val generic = ReplyPreview(MessageId("other"), UserId(PEER), MessageKind.Text)
        val sealed = generic.copy(messageId = MessageId("quoted"), text = "secret")
        val opener = SealedTimelineOpener(decryptMessage = { AppResult.Success(opened("answer", sealed)) })
        val row = sealedMessage("reply", "ciphertext").copy(replyTo = generic)

        assertEquals(null, opener.open(timeline(row)).messages.single().replyTo)
        assertEquals(null, opener.open(timeline(row)).messages.single().replyTo)
    }

    @Test
    fun aQuotedMessageOnThePageUsesItsNewlyOpenedContentAfterAnEdit() = runTest {
        val generic = ReplyPreview(MessageId("quoted"), UserId(PEER), MessageKind.Text)
        val oldQuote = generic.copy(text = "old text")
        val opener = SealedTimelineOpener(decryptMessage = { id ->
            AppResult.Success(opened(if (id.value == "quoted") "edited text" else "answer", oldQuote))
        })
        val row = sealedMessage("reply", "ciphertext").copy(replyTo = generic)
        val target = sealedMessage("quoted", "target-ciphertext")

        val result = opener.open(timeline(row, target))
        assertEquals("edited text", result.messages.first().replyTo?.text)
    }

    @Test
    fun anUnreadableReplyDoesNotBorrowAQuotedMessagesPlaintext() = runTest {
        val generic = ReplyPreview(MessageId("quoted"), UserId(PEER), MessageKind.Text)
        val opener = SealedTimelineOpener(decryptMessage = { id ->
            if (id.value == "reply") AppResult.Failure(MessageError.DecryptionFailed)
            else AppResult.Success(opened("quoted secret"))
        })
        val row = sealedMessage("reply", "bad-ciphertext").copy(replyTo = generic)

        assertEquals(generic, opener.open(timeline(row, sealedMessage("quoted", "good-ciphertext"))).messages.first().replyTo)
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

    @Test
    fun aTimelineWithoutQuotesKeepsEveryOpenedMessageAndNeedsNoIndex() = runTest {
        val opener = SealedTimelineOpener(
            decryptMessage = { id -> AppResult.Success(opened("opened ${id.value}")) },
        )
        val rows = (1..8).map { sealedMessage("message-$it", "ciphertext-$it") }

        val first = opener.open(timeline(*rows.toTypedArray()))
        val second = opener.open(timeline(*rows.toTypedArray()))

        assertEquals(
            (1..8).map { MessageContent.Text("opened message-$it") },
            first.messages.map { it.content },
        )
        assertEquals(List(8) { null }, first.messages.map { it.replyTo })
        // A repeated emission with no quotes must produce exactly the same opened timeline.
        assertEquals(first, second)
    }

    @Test
    fun onlyRowsQuotedOnThisPageAreRewrittenWhenTheTimelineIsLong() = runTest {
        val quote = ReplyPreview(MessageId("target"), UserId(PEER), MessageKind.Text)
        val opener = SealedTimelineOpener(
            decryptMessage = { id ->
                AppResult.Success(opened(if (id.value == "target") "quoted plaintext" else "answer"))
            },
        )
        val reply = sealedMessage("reply", "reply-ciphertext").copy(replyTo = quote)
        val target = sealedMessage("target", "target-ciphertext")
        val others = (1..12).map { sealedMessage("other-$it", "ciphertext-$it") }

        val result = opener.open(timeline(reply, target, *others.toTypedArray()))

        // The quote still resolves to the freshly opened content even though the index now holds
        // only the ids that were actually quoted, not every row on the page.
        assertEquals("quoted plaintext", result.messages.first().replyTo?.text)
        assertEquals(List(12) { null }, result.messages.drop(2).map { it.replyTo })
        assertEquals(
            List(12) { MessageContent.Text("answer") },
            result.messages.drop(2).map { it.content },
        )
    }

    private class CountingMessages(private val rows: List<Message>) : AbstractList<Message>() {
        var reads: Int = 0
            private set

        override val size: Int get() = rows.size

        override fun get(index: Int): Message {
            reads++
            return rows[index]
        }
    }

    private fun opened(text: String, replyTo: ReplyPreview? = null) =
        SealedContent.Opened.Content(MessageContent.Text(text), replyTo)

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
