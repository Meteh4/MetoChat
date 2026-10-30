@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.GroupMessageCipherSession
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.PerUser
import com.metoly.metochat.core.data.message.previewText
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.conversation.SealedPreview
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.StickerArt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Opens the newest message of an E2EE conversation so the chat list can show what it says
 * (ADR 0048 §2.10).
 *
 * The server holds only ciphertext, so the list row carries it ([SealedPreview]) and this class
 * turns it into a preview on the device: the same `decryptSession` the timeline uses, with the
 * same peer-key pin — a message sealed by a key the conversation is not pinned to is *not* shown,
 * exactly like in the chat. The opened content never leaves memory (a `PerUser` cache, so another
 * account never reads it); the database keeps the ciphertext and the plaintext preview is rebuilt
 * on demand.
 *
 * Every failure — no identity yet, peer key not pinned, a corrupt row — returns the conversation
 * unchanged, which the list draws as the "encrypted message" label. That label is therefore the
 * honest fallback, not the normal state.
 */
internal class SealedPreviewOpener(
    private val crypto: CryptoPlatform,
    private val e2ee: E2eeKeyManager,
    private val owner: LocalDataOwner,
    /** Group sealing (ADR 0057); `null` keeps every group preview a label. */
    private val groupSession: GroupMessageCipherSession? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {

    private val log = Logger.withTag("SealedPreview")

    /** Opened previews of the current database owner; dropped when the account changes. */
    private val caches = PerUser { OpenedPreviews() }

    /**
     * [conversation] with its sealed newest message filled in from its ciphertext.
     *
     * Returns the conversation as it came when the newest message is plaintext, has no ciphertext
     * to open, or could not be opened on this device.
     */
    suspend fun open(conversation: ConversationPreview): ConversationPreview {
        val last = conversation.lastMessage ?: return conversation
        val sealed = last.sealed ?: return conversation
        val content = open(conversation.id, last, sealed) ?: return conversation
        return conversation.copy(
            lastMessage = last.copy(
                text = content.previewText(),
                // A sealed row has no attachment rows on the server (the files travel inside the
                // message), so the count comes from the content that was just opened.
                attachmentCount = maxOf(last.attachmentCount, content.previewAttachmentCount()),
                fileName = last.fileName ?: content.previewFileName(),
                durationMillis = last.durationMillis ?: content.previewDuration(),
            ),
        )
    }

    /** The content inside [sealed], or `null` when this device cannot open it. */
    private suspend fun open(
        conversationId: ConversationId,
        last: LastMessagePreview,
        sealed: SealedPreview,
    ): MessageContent? {
        val userId = owner.userId.value
        val cache = userId?.let { id -> caches[id] }
        cache?.get(sealed)?.let { return it }

        // A group preview is opened with the sender's epoch key, never with a direct-chat key.
        sealed.groupEpoch?.let { epoch ->
            return openGroup(conversationId, last, sealed, epoch)?.also { content -> cache?.put(sealed, content) }
        }

        // Nothing to open with: the identity is created at sign-in, so this is the first moments
        // after a start; the next emission of the list tries again.
        if (crypto.identityOrNull() == null) return null

        // The keys this conversation is pinned to — and, for a chat created by the other side, the
        // moment the pin is fetched. A failure only costs the preview, never the message.
        val peerKeys = runCatching { e2ee.peerKeys(conversationId) }
            .onFailure { error -> log.w(error) { "Resolving the peer key of ${conversationId.value} failed" } }
            .getOrDefault(emptyList())
        // An empty pin means nothing can be checked. The sender's own copy is sealed under a key
        // only this device can derive, so own messages are still opened; anybody else's stays a
        // label until the key is known.
        val isMine = userId != null && last.senderId.value == userId
        if (peerKeys.isEmpty() && !isMine) return null

        val content = withContext(dispatcher) {
            runCatching {
                val plaintext = crypto.decryptSession(
                    EncryptedMessage(
                        ciphertext = sealed.ciphertext,
                        nonce = sealed.nonce,
                        senderKeyId = sealed.senderKeyId,
                    ),
                    expectedSenderKeys = peerKeys,
                )
                // A sealed message carries the whole content in a versioned envelope; a payload
                // without it is raw text from an earlier build, exactly as in the timeline. The
                // preview knows the conversation but neither the client id nor the message id the
                // sender bound, so only the conversation can be checked here.
                when (val opened = SealedContent.open(plaintext, SealedContent.Context(conversationId.value))) {
                    is SealedContent.Opened.Content -> opened.content
                    is SealedContent.Opened.RawText -> MessageContent.Text(opened.text)
                    is SealedContent.Opened.Refused -> throw IllegalArgumentException(opened.reason)
                }
            }
        }.onFailure { error ->
            log.w(error) { "Opening the preview of ${last.id.value} failed" }
        }.getOrNull() ?: return null

        cache?.put(sealed, content)
        return content
    }

    /**
     * The content of a group preview, or `null` when this device cannot authenticate and open it.
     *
     * The payload is bound to the message it was sealed for, so the preview needs the client id the
     * list row carries; without it nothing is shown rather than something that might belong to
     * another message.
     */
    private suspend fun openGroup(
        conversationId: ConversationId,
        last: LastMessagePreview,
        sealed: SealedPreview,
        epoch: Long,
    ): MessageContent? {
        val session = groupSession ?: return null
        val signature = sealed.signature ?: return null
        val clientId = sealed.clientId ?: return null
        val content = withContext(dispatcher) {
            runCatching {
                val plaintext = session.open(
                    groupId = conversationId.value,
                    epoch = epoch,
                    senderId = last.senderId.value,
                    clientId = clientId,
                    ciphertext = sealed.ciphertext,
                    nonce = sealed.nonce,
                    signature = signature,
                ) ?: throw IllegalArgumentException("the group preview could not be opened")
                when (val opened = SealedContent.open(plaintext, SealedContent.Context(conversationId.value, clientId))) {
                    is SealedContent.Opened.Content -> opened.content
                    is SealedContent.Opened.RawText -> MessageContent.Text(opened.text)
                    is SealedContent.Opened.Refused -> throw IllegalArgumentException(opened.reason)
                }
            }
        }.onFailure { error ->
            log.w(error) { "Opening the group preview of ${last.id.value} failed" }
        }.getOrNull() ?: return null
        return content
    }

    /**
     * The opened previews of one account, keyed by ciphertext — an edited message has new
     * ciphertext, so a stale entry can never be shown for it. Bounded: a chat list is small, and
     * anything evicted is simply opened again.
     */
    private class OpenedPreviews {

        private val entries = LinkedHashMap<String, MessageContent>()

        private val mutex = Mutex()

        suspend fun get(sealed: SealedPreview): MessageContent? = mutex.withLock { entries[sealed.ciphertext] }

        suspend fun put(sealed: SealedPreview, content: MessageContent): Unit = mutex.withLock {
            entries[sealed.ciphertext] = content
            while (entries.size > MAX_ENTRIES) {
                val oldest = entries.keys.firstOrNull() ?: break
                entries.remove(oldest)
            }
        }

        private companion object {
            /** Enough for a few screens of chats; a miss costs one ECDH. */
            const val MAX_ENTRIES = 128
        }
    }
}

/** How many files [this] content carries — what a plaintext row would have as attachment rows. */
private fun MessageContent.previewAttachmentCount(): Int = when (this) {
    is MessageContent.Image,
    is MessageContent.Video,
    is MessageContent.Audio,
    is MessageContent.AudioFile,
    is MessageContent.Document,
    -> 1

    is MessageContent.MultiImage -> images.size
    is MessageContent.Sticker -> when (val sticker = art) {
        is StickerArt.Uploaded -> 1
        is StickerArt.Bundled -> 0
    }

    else -> 0
}

/** The file name the list shows for [this] content, when it has one. */
private fun MessageContent.previewFileName(): String? = when (this) {
    is MessageContent.Document -> document.fileName
    is MessageContent.AudioFile -> audio.fileName
    else -> null
}

/** The length the list shows for [this] content, when it has one. */
private fun MessageContent.previewDuration(): Long? = when (this) {
    is MessageContent.Audio -> audio.durationMillis
    is MessageContent.Video -> video.durationMillis
    else -> null
}
