@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsOpenedApplicationMessage
import com.metoly.metochat.core.data.e2ee.MlsHistoryCursor
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.e2ee.MlsRoutingMode
import com.metoly.metochat.core.data.e2ee.toVisibleMessage
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.message.previewText
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.GroupMembershipEvent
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
        val (last, openedTitle) = try {
            val limit = if (conversation.kind == ConversationKind.Group) TITLE_PAGE_SIZE else 1
            val rows = store.history(userId, conversation.id.value, before = null, limit = limit)
            if (rows.size > limit) throw IllegalStateException("Invalid native preview history page")
            val recent = rows.firstNotNullOfOrNull { it.toVisibleMessage(conversation.id.value) }
            val title = if (conversation.kind == ConversationKind.Group) {
                latestAuthenticatedTitle(store, userId, conversation.id.value, rows)
            } else null
            recent to title
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ensureOwner(userId)
            return conversation.withoutUntrustedMlsMetadata()
        }
        ensureOwner(userId)
        val shown = last?.takeIf { senderBelongsToConversation(it, conversation, userId) }
            ?.toPreview(userId)
        return conversation.withoutUntrustedMlsMetadata(shown, openedTitle)
    }

    /** The title is never read from the relay, Room or widget JSON. Old native history stays
     * authenticated at its original epoch even if its author has since left. Bound the scan so
     * a very long or damaged history cannot stall a group-list frame; absent title stays generic. */
    private suspend fun latestAuthenticatedTitle(
        store: MlsNativeApplicationStore, userId: String, conversationId: String,
        firstPage: List<MlsOpenedApplicationMessage>,
    ): String? {
        var page = firstPage
        var before: MlsHistoryCursor? = null
        repeat(MAX_TITLE_PAGES) { index ->
            if (index > 0) page = store.history(userId, conversationId,
                before = before ?: return null, limit = TITLE_PAGE_SIZE)
            if (page.size > TITLE_PAGE_SIZE) throw IllegalStateException("Invalid MLS title page")
            for (row in page) {
                val message = row.toVisibleMessage(conversationId) ?: continue
                val event = (message.content as? MessageContent.System)?.event
                if (event?.kind == GroupMembershipEvent.Kind.TitleChanged) return event.newTitle
            }
            if (page.size < TITLE_PAGE_SIZE) return null
            val oldest = page.last()
            before = MlsHistoryCursor(oldest.createdAt, oldest.messageId)
            ensureOwner(userId)
        }
        return null
    }

    /** No local group is not proof of a legacy chat (e.g. an unjoined MLS device). The server
     * routing check must explicitly allow the old preview; offline/unknown and MLS-only blank it. */
    private suspend fun routedLegacy(conversation: ConversationPreview, userId: String): ConversationPreview {
        val mode = routing.mode(conversation.id.value)
        ensureOwner(userId)
        if (mode != MlsRoutingMode.Legacy) return conversation.withoutUntrustedMlsMetadata()
        return legacy(conversation, userId)
    }

    /** Only a native-authenticated MLS title event can name a protected group. The photo still
     * has no encrypted metadata event and must never come from a relay/Room field. */
    private fun ConversationPreview.withoutUntrustedMlsMetadata(
        openedLastMessage: LastMessagePreview? = null,
        openedTitle: String? = null,
    ): ConversationPreview = copy(
        lastMessage = openedLastMessage,
        title = if (kind == ConversationKind.Group) openedTitle else title,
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
        const val TITLE_PAGE_SIZE: Int = 100
        const val MAX_TITLE_PAGES: Int = 5
    }
}
