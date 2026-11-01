@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.e2ee.MlsRoutingMode
import com.metoly.metochat.core.data.e2ee.toMessage
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.message.previewText
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.kind
import kotlinx.coroutines.CancellationException

/** Builds *in-memory* list, search and header previews from completed native MLS history.
 * Room retains only server-safe ciphertext/metadata; widget snapshots remain generic. A native
 * group takes precedence even when a legacy row is newer or the protected history is empty.
 * Any native vault error is a blank preview, never a plaintext/legacy downgrade. */
internal class MlsNativePreviewOpener(
    private val native: MlsNativeApplicationStore?,
    private val owner: LocalDataOwner,
    private val sealed: SealedPreviewOpener,
    private val network: NetworkMonitor? = null,
    private val routing: MlsRoutingGate,
    private val catchUp: (suspend (String) -> Unit)? = null,
) {
    suspend fun open(conversation: ConversationPreview): ConversationPreview {
        val userId = owner.userId.value ?: throw CancellationException("MLS preview owner unavailable")
        val store = native ?: return routedLegacy(conversation, userId)
        val nativeGroup = try {
            store.hasLocalGroup(userId, conversation.id.value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ensureOwner(userId)
            return conversation.withoutUntrustedMlsMetadata()
        }
        ensureOwner(userId)
        if (!nativeGroup) return routedLegacy(conversation, userId)
        if (network?.isOnline?.value == true && catchUp != null) {
            try {
                catchUp.invoke(conversation.id.value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureOwner(userId)
                return conversation.withoutUntrustedMlsMetadata()
            }
            ensureOwner(userId)
        }

        // A native history entry is verified and completed in the SQLCipher/MLS store, then its
        // bound v2 content is checked by the exact decoder the chat timeline uses. Server list
        // fields (including an old Room plaintext body) are never used to create this preview.
        val last = try {
            val rows = store.history(userId, conversation.id.value, before = null, limit = 1)
            if (rows.size > 1) throw IllegalStateException("Invalid native preview history page")
            rows.singleOrNull()?.toMessage(conversation.id.value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ensureOwner(userId)
            return conversation.withoutUntrustedMlsMetadata()
        }
        ensureOwner(userId)
        if (last == null) return conversation.withoutUntrustedMlsMetadata()
        if (!senderBelongsToConversation(last, conversation, userId)) {
            return conversation.withoutUntrustedMlsMetadata()
        }
        val shown = last.toPreview(userId)
        ensureOwner(userId)
        return conversation.withoutUntrustedMlsMetadata(shown)
    }

    /** No local group is not proof of a legacy chat (e.g. an unjoined MLS device). The server
     * routing check must explicitly allow the old preview; offline/unknown and MLS-only blank it. */
    private suspend fun routedLegacy(conversation: ConversationPreview, userId: String): ConversationPreview {
        val mode = routing.mode(conversation.id.value)
        ensureOwner(userId)
        if (mode != MlsRoutingMode.Legacy) return conversation.withoutUntrustedMlsMetadata()
        return legacy(conversation, userId)
    }

    /** MLS group titles/photos are not authenticated by the server's list row. The current
     * native protocol has no encrypted metadata event yet; show no title/photo rather than
     * relabeling a verified group with a server-authored value. Legacy groups retain theirs. */
    private fun ConversationPreview.withoutUntrustedMlsMetadata(
        openedLastMessage: LastMessagePreview? = null,
    ): ConversationPreview = copy(
        lastMessage = openedLastMessage,
        title = if (kind == ConversationKind.Group) null else title,
        groupPhotoPath = if (kind == ConversationKind.Group) null else groupPhotoPath,
    )

    private suspend fun legacy(conversation: ConversationPreview, userId: String): ConversationPreview {
        val opened = sealed.open(conversation)
        ensureOwner(userId)
        return opened
    }

    /** An authenticated remote signer must match the displayed peer/member. For an own message,
     * the locally bound native group ID is trusted, but the server's peer title is still metadata
     * (not independently authenticated by this display-only check). */
    private fun senderBelongsToConversation(
        message: Message, conversation: ConversationPreview, userId: String,
    ): Boolean = when (conversation.kind) {
        ConversationKind.Direct -> conversation.peer?.id?.value?.let { peer ->
            peer != userId && message.senderId.value in setOf(userId, peer)
        } == true
        ConversationKind.Group -> message.senderId.value == userId ||
            conversation.participants.any { it.profile.id == message.senderId }
    }

    private fun Message.toPreview(viewerId: String): LastMessagePreview = LastMessagePreview(
        id = id,
        senderId = senderId,
        kind = content.kind,
        text = content.previewText().replace(LINE_BREAKS, " ").trim().take(MAX_TEXT_LENGTH),
        sentAt = sentAt,
        attachmentCount = content.previewAttachmentCount(),
        fileName = content.previewFileName(),
        durationMillis = content.previewDuration(),
        mentionsMe = mentions.any { it.value == viewerId },
    )

    private fun ensureOwner(userId: String) {
        if (owner.userId.value != userId) throw CancellationException("MLS preview owner changed")
    }

    private companion object {
        val LINE_BREAKS = Regex("\\s*[\\r\\n]+\\s*")
        const val MAX_TEXT_LENGTH: Int = 160
    }
}
