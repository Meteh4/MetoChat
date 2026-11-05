package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.fake.FakeMessageRepository
import com.metoly.metochat.core.domain.message.repository.DirectMessageParticipants
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/** A missing directory pin must never make the timeline display unauthenticated peer text. */
class DecryptMessageUseCaseSecurityTest {

    @Test
    fun aPeerMessageIsNotOpenedUntilTheConversationHasAPin() = runTest {
        val receiver = CryptoPlatform().also { it.ensureIdentity() }
        val sender = CryptoPlatform().also { it.ensureIdentity() }
        val row = sealedRow(sender, receiver, senderId = UserId("peer"))
        val repository = FakeMessageRepository().apply {
            stored = row
            participants = DirectMessageParticipants(UserId("me"), UserId("peer"))
        }
        val decrypt = DecryptMessageUseCase(receiver, repository)

        // A failed first key lookup or an offline device yields an empty list. Previously this
        // silently disabled the sender-key check and displayed the message as the peer's text.
        assertEquals(AppResult.Failure(MessageError.KeyUnavailable), decrypt(row.id))

        repository.peerKeys = listOf(sender.identityOrNull()!!.publicKey)
        assertEquals(AppResult.Success(MessageContent.Text("hello")), decrypt(row.id))
    }

    @Test
    fun aRecipientOpensTheQuotedSnapshotWithoutTrustingTheServersPlaintextPreview() = runTest {
        val receiver = CryptoPlatform().also { it.ensureIdentity() }
        val sender = CryptoPlatform().also { it.ensureIdentity() }
        val reply = ReplyPreview(MessageId("original"), UserId("me"), MessageKind.Text, "Private question?")
        val context = SealedContent.Context(CHAT.value, CLIENT_ID.value)
        val cipher = sender.encryptSession(
            requireNotNull(receiver.identityOrNull()).publicKey,
            SealedContent.encode(MessageContent.Text("Private answer"), context, reply),
        )
        val row = Message(
            id = MESSAGE_ID,
            clientId = CLIENT_ID,
            conversationId = CHAT,
            senderId = UserId("peer"),
            content = MessageContent.Encrypted(cipher.ciphertext, cipher.nonce, cipher.senderKeyId),
            sentAt = Instant.parse("2026-10-31T12:00:00Z"),
            replyTo = reply.copy(text = ""),
        )
        val repository = FakeMessageRepository().apply {
            stored = row
            participants = DirectMessageParticipants(UserId("me"), UserId("peer"))
            peerKeys = listOf(requireNotNull(sender.identityOrNull()).publicKey)
        }
        val decrypt = DecryptMessageUseCase(receiver, repository)

        assertEquals(
            AppResult.Success(SealedContent.Opened.Content(MessageContent.Text("Private answer"), reply)),
            decrypt.openWithReply(row.id),
        )
        assertEquals(AppResult.Success(MessageContent.Text("Private answer")), decrypt(row.id))
        repository.peerKeys = emptyList()
        assertEquals(AppResult.Failure(MessageError.KeyUnavailable), decrypt.openWithReply(row.id))
    }

    @Test
    fun aRejectedExistingPinIsReportedAsUntrustedNotAsFirstContactPreparation() = runTest {
        val receiver = CryptoPlatform().also { it.ensureIdentity() }
        val sender = CryptoPlatform().also { it.ensureIdentity() }
        val row = sealedRow(sender, receiver, senderId = UserId("peer"))
        val repository = FakeMessageRepository().apply {
            stored = row
            participants = DirectMessageParticipants(UserId("me"), UserId("peer"))
            peerKeyUntrusted = true
        }

        assertEquals(
            AppResult.Failure(MessageError.KeyUntrusted),
            DecryptMessageUseCase(receiver, repository)(row.id),
        )
    }

    @Test
    fun aPeerMessageFromAnotherKeyIsNotOpenedAfterPinning() = runTest {
        val receiver = CryptoPlatform().also { it.ensureIdentity() }
        val impostor = CryptoPlatform().also { it.ensureIdentity() }
        val pinned = CryptoPlatform().also { it.ensureIdentity() }
        val row = sealedRow(impostor, receiver, senderId = UserId("peer"))
        val repository = FakeMessageRepository().apply {
            stored = row
            participants = DirectMessageParticipants(UserId("me"), UserId("peer"))
            peerKeys = listOf(pinned.identityOrNull()!!.publicKey)
        }

        assertEquals(
            AppResult.Failure(MessageError.KeyUntrusted),
            DecryptMessageUseCase(receiver, repository)(row.id),
        )
    }

    @Test
    fun theSendersOwnCopyStillOpensWhileThePeerPinIsUnavailable() = runTest {
        val sender = CryptoPlatform().also { it.ensureIdentity() }
        val peer = CryptoPlatform().also { it.ensureIdentity() }
        val row = sealedRow(sender, peer, senderId = UserId("me"))
        val repository = FakeMessageRepository().apply {
            stored = row
            participants = DirectMessageParticipants(UserId("me"), UserId("peer"))
        }

        assertEquals(
            AppResult.Success(MessageContent.Text("hello")),
            DecryptMessageUseCase(sender, repository)(row.id),
        )
    }

    @Test
    fun aCiphertextForAnotherInstallationIsNotMisdiagnosedAsANeedToScanThePeerQr() = runTest {
        val recipient = CryptoPlatform().also { it.ensureIdentity() }
        val otherInstallation = CryptoPlatform().also { it.ensureIdentity() }
        val sender = CryptoPlatform().also { it.ensureIdentity() }
        val row = sealedRow(sender, recipient, senderId = UserId("peer"))
        val repository = FakeMessageRepository().apply {
            stored = row
            participants = DirectMessageParticipants(UserId("me"), UserId("peer"))
            peerKeys = listOf(sender.identityOrNull()!!.publicKey)
        }

        assertEquals(
            AppResult.Failure(MessageError.DecryptionFailed),
            DecryptMessageUseCase(otherInstallation, repository)(row.id),
        )
    }

    @Test
    fun anUnloadedLocalIdentityIsDifferentFromADamagedCiphertext() = runTest {
        val recipient = CryptoPlatform().also { it.ensureIdentity() }
        val sender = CryptoPlatform().also { it.ensureIdentity() }
        val row = sealedRow(sender, recipient, senderId = UserId("peer"))
        val repository = FakeMessageRepository().apply {
            stored = row
            participants = DirectMessageParticipants(UserId("me"), UserId("peer"))
            peerKeys = listOf(sender.identityOrNull()!!.publicKey)
        }

        assertEquals(
            AppResult.Failure(MessageError.KeyUnavailable),
            DecryptMessageUseCase(CryptoPlatform(), repository)(row.id),
        )
    }

    @Test
    fun aPeerCiphertextCannotBeRelabelledAsAnOwnMessage() = runTest {
        val mine = CryptoPlatform().also { it.ensureIdentity() }
        val peer = CryptoPlatform().also { it.ensureIdentity() }
        val row = sealedRow(peer, mine, senderId = UserId("me"))
        val repository = FakeMessageRepository().apply {
            stored = row
            participants = DirectMessageParticipants(UserId("me"), UserId("peer"))
            peerKeys = listOf(peer.identityOrNull()!!.publicKey)
        }

        assertEquals(AppResult.Failure(MessageError.KeyUntrusted), DecryptMessageUseCase(mine, repository)(row.id))
    }

    @Test
    fun anOwnCopyCannotBeRelabelledAsAPeerMessage() = runTest {
        val mine = CryptoPlatform().also { it.ensureIdentity() }
        val peer = CryptoPlatform().also { it.ensureIdentity() }
        val row = sealedRow(mine, peer, senderId = UserId("peer"))
        val repository = FakeMessageRepository().apply {
            stored = row
            participants = DirectMessageParticipants(UserId("me"), UserId("peer"))
            peerKeys = listOf(peer.identityOrNull()!!.publicKey)
        }

        assertEquals(AppResult.Failure(MessageError.KeyUntrusted), DecryptMessageUseCase(mine, repository)(row.id))
    }

    @Test
    fun unknownOrConflictingParticipantsCannotAuthoriseTheRowLabel() = runTest {
        val mine = CryptoPlatform().also { it.ensureIdentity() }
        val peer = CryptoPlatform().also { it.ensureIdentity() }
        val row = sealedRow(peer, mine, senderId = UserId("peer"))
        val repository = FakeMessageRepository().apply {
            stored = row
            peerKeys = listOf(peer.identityOrNull()!!.publicKey)
        }

        assertEquals(AppResult.Failure(MessageError.KeyUnavailable), DecryptMessageUseCase(mine, repository)(row.id))
        repository.participants = DirectMessageParticipants(UserId("me"), UserId("me"))
        assertEquals(AppResult.Failure(MessageError.KeyUntrusted), DecryptMessageUseCase(mine, repository)(row.id))
    }

    private fun sealedRow(sender: CryptoPlatform, recipient: CryptoPlatform, senderId: UserId): Message {
        val plaintext = SealedContent.encode(
            MessageContent.Text("hello"),
            SealedContent.Context(conversationId = CHAT.value, clientId = CLIENT_ID.value),
        )
        val sealed = sender.encryptSession(recipient.identityOrNull()!!.publicKey, plaintext)
        return Message(
            id = MESSAGE_ID,
            clientId = CLIENT_ID,
            conversationId = CHAT,
            senderId = senderId,
            content = MessageContent.Encrypted(sealed.ciphertext, sealed.nonce, sealed.senderKeyId),
            sentAt = Instant.parse("2026-10-31T12:00:00Z"),
        )
    }

    private companion object {
        val CHAT = ConversationId("conversation")
        val CLIENT_ID = ClientMessageId("client")
        val MESSAGE_ID = MessageId("message")
    }
}
