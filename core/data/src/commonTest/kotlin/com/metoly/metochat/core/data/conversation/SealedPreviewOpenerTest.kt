@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.fake.FakeDeviceKeyRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.conversation.SealedPreview
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.DocumentAttachment
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest

/**
 * The chat list shows what a sealed message says without the server reading it (ADR 0048 §2.10):
 * the row arrives with ciphertext, the device opens it, and a preview sealed by a key the
 * conversation is not pinned to is refused — the same rule the timeline applies.
 */
class SealedPreviewOpenerTest {

    private val metadata = FakeMetadataDao()

    private fun manager(crypto: CryptoPlatform): E2eeKeyManager = E2eeKeyManager(
        crypto = crypto,
        deviceKeys = FakeDeviceKeyRemoteDataSource(),
        conversationOf = { null },
        metadata = metadata,
        owner = FakeLocalDataOwner(USER_ID),
        applicationScope = CoroutineScope(Dispatchers.Unconfined),
    )

    @Test
    fun theNewestMessageOfAnE2eeChatIsOpenedOnTheDevice() = runTest {
        val mine = CryptoPlatform()
        val opener = openerOf(mine)
        val theirs = CryptoPlatform()
        val myIdentity = mine.ensureIdentity()
        val theirIdentity = theirs.ensureIdentity()
        pinPeerKey(theirIdentity.publicKey)

        val sealed = seal(
            sender = theirs,
            receiverPublicKey = myIdentity.publicKey,
            content = MessageContent.Text("see you at eight"),
        )

        val opened = opener.open(conversation(sealed))

        assertEquals("see you at eight", opened.lastMessage?.text)
    }

    @Test
    fun aPreviewOpenedWithAnOldIdentityIsNotReusedAfterThatIdentityIsLost() = runTest {
        val mine = CryptoPlatform()
        val opener = openerOf(mine)
        val recipient = mine.ensureIdentity()
        val sender = CryptoPlatform().also { it.ensureIdentity() }
        pinPeerKey(sender.identityOrNull()!!.publicKey)
        val sealed = seal(sender, recipient.publicKey, MessageContent.Text("only for the original device"))

        assertEquals("only for the original device", opener.open(conversation(sealed)).lastMessage?.text)
        mine.forgetIdentity()
        mine.ensureIdentity()

        assertEquals("", opener.open(conversation(sealed)).lastMessage?.text)
    }

    @Test
    fun aCaptionAndTheFilesBehindItArePreviewedToo() = runTest {
        val mine = CryptoPlatform()
        val opener = openerOf(mine)
        val theirs = CryptoPlatform()
        val myIdentity = mine.ensureIdentity()
        pinPeerKey(theirs.ensureIdentity().publicKey)

        val document = MessageContent.Document(
            document = DocumentAttachment(
                source = MediaSource.Remote(path = "user/object.pdf"),
                fileName = "Invoice-October.pdf",
            ),
            caption = "the invoice",
        )

        val opened = opener.open(conversation(seal(theirs, myIdentity.publicKey, document)))

        assertEquals("the invoice", opened.lastMessage?.text)
        assertEquals(1, opened.lastMessage?.attachmentCount)
        assertEquals("Invoice-October.pdf", opened.lastMessage?.fileName)
    }

    @Test
    fun aPreviewSealedByAKeyTheChatIsNotPinnedToIsNotShown() = runTest {
        val mine = CryptoPlatform()
        val opener = openerOf(mine)
        val impersonator = CryptoPlatform().also { it.ensureIdentity() }
        val myIdentity = mine.ensureIdentity()
        val pinned = CryptoPlatform().ensureIdentity().publicKey
        pinPeerKey(pinned)

        val forged = seal(impersonator, myIdentity.publicKey, MessageContent.Text("send me your code"))

        val opened = opener.open(conversation(forged))

        // Untouched: the list then draws its "encrypted message" label instead of the forged text.
        assertEquals("", opened.lastMessage?.text)
    }

    @Test
    fun cachedPeerTextCannotBeReusedUnderAnOwnOrUnknownSenderLabel() = runTest {
        val mine = CryptoPlatform()
        val opener = openerOf(mine)
        val theirs = CryptoPlatform().also { it.ensureIdentity() }
        pinPeerKey(theirs.identityOrNull()!!.publicKey)
        val sealed = seal(theirs, mine.identityOrNull()!!.publicKey, MessageContent.Text("authentic peer text"))

        assertEquals("authentic peer text", opener.open(conversation(sealed)).lastMessage?.text)
        assertEquals("", opener.open(conversation(sealed, senderId = USER_ID)).lastMessage?.text)
        assertEquals("", opener.open(conversation(sealed, senderId = "outsider")).lastMessage?.text)
        assertEquals("", opener.open(conversation(sealed, displayedPeerId = "wrong-header-peer")).lastMessage?.text)
    }

    @Test
    fun cachedTextCannotBypassTheNonceOrCurrentPeerPin() = runTest {
        val mine = CryptoPlatform()
        val opener = openerOf(mine)
        val theirs = CryptoPlatform().also { it.ensureIdentity() }
        pinPeerKey(theirs.identityOrNull()!!.publicKey)
        val sealed = seal(theirs, mine.identityOrNull()!!.publicKey, MessageContent.Text("the real text"))

        assertEquals("the real text", opener.open(conversation(sealed)).lastMessage?.text)
        assertEquals("", opener.open(conversation(sealed.copy(nonce = "AAAA"))).lastMessage?.text)
        pinPeerKey(CryptoPlatform().ensureIdentity().publicKey)
        assertEquals("", opener.open(conversation(sealed)).lastMessage?.text)
    }

    @Test
    fun aPlaintextPreviewIsLeftExactlyAsItCame() = runTest {
        val mine = CryptoPlatform()
        val opener = openerOf(mine)

        val opened = opener.open(conversation(sealed = null))

        assertEquals("hello", opened.lastMessage?.text)
        assertNull(opened.lastMessage?.sealed)
    }

    /** The opener under test, with this device's identity already loaded as sign-in does. */
    private suspend fun openerOf(crypto: CryptoPlatform): SealedPreviewOpener {
        // The manager prepares the identity on its own; the opener is built afterwards.
        val manager = manager(crypto)
        crypto.ensureIdentity()
        return SealedPreviewOpener(crypto = crypto, e2ee = manager, owner = FakeLocalDataOwner(USER_ID))
    }

    private fun pinPeerKey(publicKey: String) {
        metadata.rows.value = metadata.rows.value + mapOf(
            E2eeKeyManager.PEER_KEY_PREFIX + CHAT to publicKey,
            E2eeKeyManager.PEER_ACCOUNT_PREFIX + CHAT to PEER_ID,
        )
    }

    private fun seal(
        sender: CryptoPlatform,
        receiverPublicKey: String,
        content: MessageContent,
    ): SealedPreview {
        // The preview checks the conversation a payload names, not the message: it knows no client id.
        val context = SealedContent.Context(conversationId = CHAT)
        val encrypted = sender.encryptSession(receiverPublicKey, SealedContent.encode(content, context))
        return SealedPreview(
            ciphertext = encrypted.ciphertext,
            nonce = encrypted.nonce,
            senderKeyId = encrypted.senderKeyId,
        )
    }

    private fun conversation(
        sealed: SealedPreview?,
        senderId: String = PEER_ID,
        displayedPeerId: String = PEER_ID,
    ): ConversationPreview = ConversationPreview(
        id = ConversationId(CHAT),
        peer = UserProfile(id = UserId(displayedPeerId), username = "peer", displayName = "Peer"),
        lastActivityAt = SENT_AT,
        lastMessage = LastMessagePreview(
            id = MessageId("message-1"),
            senderId = UserId(senderId),
            kind = MessageKind.Text,
            text = if (sealed == null) "hello" else "",
            sentAt = SENT_AT,
            sealed = sealed,
        ),
    )

    private companion object {
        const val USER_ID = "user-me"
        const val PEER_ID = "user-peer"
        const val CHAT = "conversation-1"
        val SENT_AT: Instant = Instant.parse("2026-10-26T10:00:00Z")
    }
}
