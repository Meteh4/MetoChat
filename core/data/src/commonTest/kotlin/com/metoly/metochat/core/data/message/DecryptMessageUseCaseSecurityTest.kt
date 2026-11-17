package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.fake.FakeMessageRepository
import com.metoly.metochat.core.domain.message.repository.DirectMessageParticipants
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.GroupEpochAccess
import com.metoly.metochat.core.model.message.ImageAttachment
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

    @Test
    fun aPhotoSealedForAnotherConversationIsNotShownInThisConversation() = runTest {
        val receiver = CryptoPlatform().also { it.ensureIdentity() }
        val sender = CryptoPlatform().also { it.ensureIdentity() }
        // The sender is in both conversations and copied the photo of the other one here. Every field of the manifest is
        // internally consistent and its tag is genuine — for the other conversation. Nothing the downloader checks can
        // notice; only this device, which knows which conversation it is reading, can (P06-014).
        val row = sealedPhotoRow(sender, receiver, photoSealedFor("another-conversation"))
        val repository = FakeMessageRepository().apply {
            stored = row
            participants = DirectMessageParticipants(UserId("me"), UserId("peer"))
            peerKeys = listOf(sender.identityOrNull()!!.publicKey)
        }

        assertEquals(AppResult.Failure(MessageError.DecryptionFailed), DecryptMessageUseCase(receiver, repository)(row.id))
    }

    @Test
    fun aPhotoSealedForThisConversationIsShownWithItsManifestIntact() = runTest {
        val receiver = CryptoPlatform().also { it.ensureIdentity() }
        val sender = CryptoPlatform().also { it.ensureIdentity() }
        val photo = photoSealedFor(CHAT.value)
        val row = sealedPhotoRow(sender, receiver, photo)
        val repository = FakeMessageRepository().apply {
            stored = row
            participants = DirectMessageParticipants(UserId("me"), UserId("peer"))
            peerKeys = listOf(sender.identityOrNull()!!.publicKey)
        }

        // The control for the refusal above: the same path with a manifest that names this conversation opens, and the
        // manifest reaches the viewer unaltered, which is what lets the download verify the object too.
        assertEquals(
            AppResult.Success(SealedContent.Opened.Content(photo)),
            DecryptMessageUseCase(receiver, repository).openWithReply(row.id),
        )
    }

    @Test
    fun aGroupEpochBeforeThisLeafIsHistoryAndIsNeverRetriedIntoAnOpen() = runTest {
        val receiver = CryptoPlatform().also { it.ensureIdentity() }
        val row = groupSealedRow(epoch = 4)
        val repository = FakeMessageRepository().apply {
            stored = row
            epochAccess = GroupEpochAccess.BeforeThisDevice
        }

        // P03-047: a device added after a send gets future epochs only. The row is answered as the
        // history it is, before any open is attempted — no native or legacy work, and no re-encryption
        // of somebody else's past message to make the timeline look complete.
        assertEquals(
            AppResult.Failure(MessageError.HistoryBeforeThisDevice),
            DecryptMessageUseCase(receiver, repository).openWithReply(row.id),
        )
        assertEquals(0, repository.groupOpenAttempts)
    }

    @Test
    fun aReachableGroupEpochStillGoesThroughTheOrdinaryAuthenticatedOpen() = runTest {
        val receiver = CryptoPlatform().also { it.ensureIdentity() }
        val row = groupSealedRow(epoch = 9)
        val opened = SealedContent.Opened.Content(MessageContent.Text("in the group already"))
        val repository = FakeMessageRepository().apply {
            stored = row
            epochAccess = GroupEpochAccess.Openable
            groupOpenedContent = opened
        }

        assertEquals(AppResult.Success(opened), DecryptMessageUseCase(receiver, repository).openWithReply(row.id))
        assertEquals(1, repository.groupOpenAttempts)

        // No leaf ledger to ask means no classification: the ordinary path decides, as before.
        repository.epochAccess = GroupEpochAccess.Unknown
        assertEquals(AppResult.Success(opened), DecryptMessageUseCase(receiver, repository).openWithReply(row.id))
        assertEquals(2, repository.groupOpenAttempts)
    }

    /** An MLS group row: ciphertext with the epoch and signature markers that make it a group message. */
    private fun groupSealedRow(epoch: Long): Message = Message(
        id = MESSAGE_ID,
        clientId = CLIENT_ID,
        conversationId = CHAT,
        senderId = UserId("peer"),
        content = MessageContent.Encrypted(
            ciphertext = "sealed-bytes",
            nonce = "nonce",
            senderKeyId = "sender-key",
            kindHint = MessageKind.Text,
            signature = "signature",
            groupEpoch = epoch,
        ),
        sentAt = Instant.parse("2026-10-31T12:00:00Z"),
    )

    /** A photo whose manifest was built for [conversation], sealed under a fresh key like any uploaded file. */
    private fun photoSealedFor(conversation: String): MessageContent {
        val crypto = CryptoPlatform()
        val key = crypto.newFileKey()
        val bytes = ByteArray(3) { it.toByte() }
        val manifest = crypto.buildAttachmentManifest(
            fileKey = key,
            objectPath = PHOTO_PATH,
            plainSizeBytes = bytes.size.toLong(),
            cipherSha256 = crypto.sha256Hex(bytes),
            context = conversation,
        )
        return MessageContent.Image(
            ImageAttachment(
                source = MediaSource.Remote(
                    path = PHOTO_PATH,
                    key = key,
                    sizeBytes = bytes.size.toLong(),
                    manifest = manifest,
                ),
                sizeBytes = bytes.size.toLong(),
                mimeType = "image/png",
            ),
        )
    }

    private fun sealedPhotoRow(sender: CryptoPlatform, recipient: CryptoPlatform, content: MessageContent): Message {
        val plaintext = SealedContent.encode(
            content,
            SealedContent.Context(conversationId = CHAT.value, clientId = CLIENT_ID.value),
        )
        val sealed = sender.encryptSession(recipient.identityOrNull()!!.publicKey, plaintext)
        return Message(
            id = MESSAGE_ID,
            clientId = CLIENT_ID,
            conversationId = CHAT,
            senderId = UserId("peer"),
            content = MessageContent.Encrypted(sealed.ciphertext, sealed.nonce, sealed.senderKeyId),
            sentAt = Instant.parse("2026-10-31T12:00:00Z"),
        )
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
        const val PHOTO_PATH = "chat/photos/a.png"
    }
}
