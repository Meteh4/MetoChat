@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.crypto.EncryptedGroupMessage
import com.metoly.metochat.core.crypto.GroupMessageCipher
import com.metoly.metochat.core.crypto.GroupMessageSignature
import com.metoly.metochat.core.crypto.GroupMessageSignatureContext
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMessageRepository
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.domain.message.repository.DirectMessageParticipants
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

/**
 * A sealed push is opened on the device, never on the server (ADR 0050). These tests use the real
 * [CryptoPlatform] and [DecryptMessageUseCase] where decryption matters, so a notification can only
 * show text that the chat timeline itself would show; a scripted access covers the policy cases.
 */
class OfflineFirstRichPushPreviewTest {

    @Test
    fun aSealedMessageAlreadyInRoomIsOpenedOnTheDevice() = runTest {
        val (mine, theirs) = identities()
        val ciphertext = theirs.encryptSession(
            mine.identityOrNull()?.publicKey.orEmpty(),
            SealedContent.encode(
                MessageContent.Text("see you at eight"),
                SealedContent.Context(CHAT.value, CLIENT_ID),
            ),
        )
        val access = realAccess(mine, theirs, message(ciphertext.toContent()))

        assertEquals("see you at eight", resolver(access).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aSignedGroupPushOpensButAChangedSignatureOrClientIdDoesNot() = runTest {
        // The same group path handles an ordinary group push and a mention; neither trusts the
        // FCM wording. A pinned epoch signing key, signed context and sealed envelope are required.
        val cipher = GroupMessageCipher()
        val signing = GroupMessageSignature().generateKeyPair()
        val senderKey = cipher.newSenderKey()
        val context = GroupMessageSignatureContext(CHAT.value, 4, PEER_ID, CLIENT_ID)
        val sealed = assertNotNull(cipher.seal(
            context,
            SealedContent.encode(MessageContent.Text("group text"), SealedContent.Context(CHAT.value, CLIENT_ID)),
            senderKey,
            signing.privateKey,
        ))
        val groupRow = message(MessageContent.Encrypted(
            ciphertext = sealed.ciphertext,
            nonce = sealed.nonce,
            senderKeyId = "pinned-epoch-key",
            signature = sealed.signature,
            groupEpoch = 4,
        ))
        val fake = FakeMessageRepository().apply { stored = groupRow }
        val repository = object : MessageRepository by fake {
            override suspend fun openGroupContent(message: Message): MessageContent? {
                val encrypted = message.content as? MessageContent.Encrypted ?: return null
                val signed = EncryptedGroupMessage(
                    encrypted.ciphertext,
                    encrypted.nonce,
                    encrypted.signature ?: return null,
                )
                val opened = cipher.open(
                    GroupMessageSignatureContext(
                        message.conversationId.value,
                        encrypted.groupEpoch ?: return null,
                        message.senderId.value,
                        message.clientId.value,
                    ),
                    signed,
                    senderKey,
                    signing.publicKey,
                ) ?: return null
                return (SealedContent.open(
                    opened,
                    SealedContent.Context(message.conversationId.value, message.clientId.value),
                ) as? SealedContent.Opened.Content)?.content
            }

            // `MessageRepository by fake` delegates openGroupMessage to the fake instance, whose
            // default implementation cannot see the override above. Re-bind the composed method
            // so the real decrypt use case exercises this signed group opener.
            override suspend fun openGroupMessage(message: Message): SealedContent.Opened.Content? =
                openGroupContent(message)?.let { SealedContent.Opened.Content(it) }
        }
        val access = OfflineFirstPushMessageAccess(repository, DecryptMessageUseCase(CryptoPlatform(), repository))
        assertEquals("group text", resolver(access).open(CHAT, MESSAGE_ID))
        fake.stored = groupRow.copy(content = (groupRow.content as MessageContent.Encrypted).copy(signature = "tampered"))
        assertNull(resolver(access).open(CHAT, MESSAGE_ID))
        fake.stored = groupRow.copy(clientId = ClientMessageId("moved-to-other-message"))
        assertNull(resolver(access).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun anAuthenticatedSealedPhotoOpensAFileKeyWithoutReplacingThePhotoLabel() = runTest {
        val (mine, theirs) = identities()
        val source = MediaSource.Remote(
            path = "conversation-1/user-peer/client-1/0.jpg",
            key = mine.newFileKey(),
            sizeBytes = 153_600,
        )
        val ciphertext = theirs.encryptSession(
            mine.identityOrNull()?.publicKey.orEmpty(),
            SealedContent.encode(
                MessageContent.Image(ImageAttachment(source, sizeBytes = 153_600)),
                SealedContent.Context(CHAT.value, CLIENT_ID),
            ),
        )
        val access = realAccess(mine, theirs, message(ciphertext.toContent()))

        val opened = assertNotNull(resolver(access).openRich(CHAT, MESSAGE_ID))
        assertNull(opened.text)
        assertEquals(source, opened.picture)
        assertNull(resolver(access).open(CHAT, MESSAGE_ID))
        assertNull(resolver(access, preferences = Preferences(false)).openRich(CHAT, MESSAGE_ID))
        assertNull(resolver(access).openRich(ConversationId("another-chat"), MESSAGE_ID))
    }

    @Test
    fun aSealedPhotoCaptionCanBeShownButAnUnsealedOrOversizedFileCannot() = runTest {
        val key = CryptoPlatform().newFileKey()
        val source = MediaSource.Remote("conversation-1/user-peer/client-1/0.jpg", key, 100_000)
        val access = scripted(
            sealed(),
            opened = MessageContent.Image(ImageAttachment(source, sizeBytes = 100_000), "See this!"),
        )
        val opened = assertNotNull(resolver(access).openRich(CHAT, MESSAGE_ID))
        assertEquals("See this!", opened.text)
        assertEquals(source, opened.picture)

        val unsealed = scripted(sealed(), MessageContent.Image(ImageAttachment(source.copy(key = null))))
        assertNull(resolver(unsealed).openRich(CHAT, MESSAGE_ID))
        val captionedUnsealed = scripted(
            sealed(), MessageContent.Image(ImageAttachment(source.copy(key = null)), "No file key"),
        )
        assertNull(resolver(captionedUnsealed).openRich(CHAT, MESSAGE_ID))
        val oversized = scripted(
            sealed(),
            MessageContent.Image(ImageAttachment(source.copy(sizeBytes = 5L * 1024 * 1024 + 1))),
        )
        assertNull(resolver(oversized).openRich(CHAT, MESSAGE_ID))
    }

    @Test
    fun previewsSwitchedOffKeepTheGenericWording() = runTest {
        val access = scripted(sealed(), opened = MessageContent.Text("see you at eight"))

        assertNull(resolver(access, preferences = Preferences(false)).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun unknownPreferencesKeepTheGenericWording() = runTest {
        val access = scripted(sealed(), opened = MessageContent.Text("see you at eight"))

        assertNull(resolver(access, preferences = Preferences(null)).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun unconfirmedDefaultsNeverAuthoriseAPreview() = runTest {
        // observePreferences() would say "on" (the fresh-process default), but the server has not
        // confirmed it in this process yet. The resolver must ask confirmedPreferences() instead.
        val access = scripted(sealed(), opened = MessageContent.Text("see you at eight"))
        val preferences = object : NotificationRepository by Preferences(true) {
            override suspend fun confirmedPreferences(): NotificationPreferences? = null
        }

        assertNull(resolver(access, preferences = preferences).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aFailedPreferenceReadKeepsTheGenericWording() = runTest {
        val access = scripted(sealed(), opened = MessageContent.Text("see you at eight"))
        val preferences = object : NotificationRepository {
            override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> =
                flowOf(AppResult.Failure(NotificationError.Network))

            override suspend fun updatePreferences(
                preferences: NotificationPreferences,
            ): EmptyResult<NotificationError> = AppResult.Success(Unit)

            override suspend fun setConversationMuted(
                conversationId: ConversationId,
                mutedUntil: Instant?,
            ): EmptyResult<ConversationError> = AppResult.Success(Unit)
        }

        assertNull(resolver(access, preferences = preferences).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aPlaintextMessageIsNotTouched() = runTest {
        val access = scripted(
            message(MessageContent.Text("already readable")),
            opened = MessageContent.Text("already readable"),
        )

        assertNull(resolver(access).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aRowOfAnotherConversationIsRefused() = runTest {
        val access = scripted(
            sealed().copy(conversationId = ConversationId("another-chat")),
            opened = MessageContent.Text("send me your code"),
        )

        assertNull(resolver(access).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aSealedMessageThatArrivesAfterThePushIsSyncedFirst() = runTest {
        val (mine, theirs) = identities()
        val ciphertext = theirs.encryptSession(
            mine.identityOrNull()?.publicKey.orEmpty(),
            SealedContent.encode(
                MessageContent.Text("the sync brought it"),
                SealedContent.Context(CHAT.value, CLIENT_ID),
            ),
        )
        val row = message(ciphertext.toContent())
        val repository = FakeMessageRepository()
        repository.peerKeys = listOf(theirs.identityOrNull()?.publicKey.orEmpty())
        repository.participants = DirectMessageParticipants(UserId(USER_ID), UserId(PEER_ID))
        repository.timeline = flow {
            // The pager writes the row to Room before its window emits it.
            repository.stored = row
            emit(AppResult.Success(timelineOf(row)))
        }
        val access = OfflineFirstPushMessageAccess(repository, DecryptMessageUseCase(mine, repository))

        assertEquals("the sync brought it", resolver(access).open(CHAT, MESSAGE_ID))
        assertEquals(1, repository.observeCalls)
    }

    @Test
    fun anOfflinePushDoesNotStartASync() = runTest {
        val repository = FakeMessageRepository()
        val mine = CryptoPlatform()
        mine.ensureIdentity()
        val access = OfflineFirstPushMessageAccess(repository, DecryptMessageUseCase(mine, repository))

        assertNull(
            resolver(access, network = FakeNetworkMonitor(isOnline = false)).open(CHAT, MESSAGE_ID),
        )
        assertEquals(0, repository.observeCalls)
    }

    @Test
    fun anUnopenableCiphertextKeepsTheGenericWording() = runTest {
        val (mine, theirs) = identities()
        val ciphertext = theirs.encryptSession(
            mine.identityOrNull()?.publicKey.orEmpty(),
            SealedContent.encode(
                MessageContent.Text("a key that was replaced"),
                SealedContent.Context(CHAT.value, CLIENT_ID),
            ),
        )
        // The conversation is pinned to somebody else's key, exactly as DecryptMessageUseCase
        // refuses a message sealed by a key the chat does not trust.
        val otherKey = CryptoPlatform().ensureIdentity().publicKey
        val repository = FakeMessageRepository().apply {
            stored = message(ciphertext.toContent())
            peerKeys = listOf(otherKey)
            participants = DirectMessageParticipants(UserId(USER_ID), UserId(PEER_ID))
        }
        val access = OfflineFirstPushMessageAccess(repository, DecryptMessageUseCase(mine, repository))

        assertNull(resolver(access).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aKindWithoutTextKeepsTheServerWording() = runTest {
        val access = scripted(sealed(), opened = MessageContent.Text("   \n\t  "))

        assertNull(resolver(access).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aLongPreviewIsBoundedLikeTheServerPreview() = runTest {
        val access = scripted(sealed(), opened = MessageContent.Text("a".repeat(300)))

        val text = requireNotNull(resolver(access).open(CHAT, MESSAGE_ID))

        assertEquals(140, text.length)
        assertTrue(text.endsWith("…"))
    }

    @Test
    fun whitespaceIsCollapsedToOneLine() = runTest {
        val access = scripted(sealed(), opened = MessageContent.Text("  hello\n\n  world  "))

        assertEquals("hello world", resolver(access).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun noSignedInOwnerKeepsTheGenericWording() = runTest {
        val access = scripted(sealed(), opened = MessageContent.Text("see you at eight"))

        assertNull(
            resolver(access, owner = FakeLocalDataOwner(userId = null)).open(CHAT, MESSAGE_ID),
        )
    }

    private suspend fun identities(): Pair<CryptoPlatform, CryptoPlatform> {
        val mine = CryptoPlatform()
        val theirs = CryptoPlatform()
        mine.ensureIdentity()
        theirs.ensureIdentity()
        return mine to theirs
    }

    /** The real read + decrypt chain, with the row already in the offline cache. */
    private fun realAccess(
        mine: CryptoPlatform,
        theirs: CryptoPlatform,
        row: Message,
    ): OfflineFirstPushMessageAccess {
        val repository = FakeMessageRepository().apply {
            stored = row
            peerKeys = listOf(theirs.identityOrNull()?.publicKey.orEmpty())
            participants = DirectMessageParticipants(UserId(USER_ID), UserId(PEER_ID))
        }
        return OfflineFirstPushMessageAccess(repository, DecryptMessageUseCase(mine, repository))
    }

    private fun scripted(row: Message, opened: MessageContent?) = ScriptedAccess(row, opened)

    private fun resolver(
        access: PushMessageAccess,
        preferences: NotificationRepository = Preferences(true),
        owner: FakeLocalDataOwner = FakeLocalDataOwner(USER_ID),
        network: FakeNetworkMonitor = FakeNetworkMonitor(isOnline = true),
    ) = OfflineFirstRichPushPreview(access, preferences, owner, network)

    private fun sealed(): Message = message(
        MessageContent.Encrypted(ciphertext = "opaque", nonce = "opaque", senderKeyId = "opaque"),
    )

    private fun message(content: MessageContent, conversationId: ConversationId = CHAT) = Message(
        id = MESSAGE_ID,
        clientId = ClientMessageId(CLIENT_ID),
        conversationId = conversationId,
        senderId = UserId(PEER_ID),
        content = content,
        sentAt = SENT_AT,
    )

    private fun timelineOf(vararg rows: Message) = MessageTimeline(
        viewerId = UserId(USER_ID),
        messages = rows.toList(),
        isLoaded = true,
    )

    private fun EncryptedMessage.toContent() = MessageContent.Encrypted(
        ciphertext = ciphertext,
        nonce = nonce,
        senderKeyId = senderKeyId,
    )

    private class ScriptedAccess(
        private val row: Message?,
        private val plaintext: MessageContent?,
    ) : PushMessageAccess {
        override suspend fun stored(messageId: MessageId): Message? = row
        override suspend fun sync(conversationId: ConversationId, messageId: MessageId): Message? = null
        override suspend fun open(messageId: MessageId): MessageContent? = plaintext
    }

    private class Preferences(private val enabled: Boolean?) : NotificationRepository {
        override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> =
            if (enabled == null) {
                emptyFlow()
            } else {
                flowOf(AppResult.Success(NotificationPreferences(previewEnabled = enabled)))
            }

        override suspend fun updatePreferences(
            preferences: NotificationPreferences,
        ): EmptyResult<NotificationError> = AppResult.Success(Unit)

        override suspend fun setConversationMuted(
            conversationId: ConversationId,
            mutedUntil: Instant?,
        ): EmptyResult<ConversationError> = AppResult.Success(Unit)
    }

    private companion object {
        const val USER_ID = "user-me"
        const val PEER_ID = "user-peer"
        const val CLIENT_ID = "client-1"
        val CHAT = ConversationId("conversation-1")
        val MESSAGE_ID = MessageId("message-1")
        val SENT_AT: Instant = Instant.parse("2026-10-27T09:00:00Z")
    }
}
