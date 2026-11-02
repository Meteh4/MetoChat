@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.e2ee.MlsHistoryCursor
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationStore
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
import kotlinx.coroutines.yield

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
    /** [localOnly] is for offline searches: never try a relay routing/read request just to
     * decide whether an old Room body or title is safe. Native-authenticated history still opens. */
    suspend fun open(conversation: ConversationPreview, localOnly: Boolean = false): ConversationPreview {
        val userId = owner.userId.value ?: throw CancellationException("MLS preview owner unavailable")
        val store = native ?: return routedLegacy(conversation, userId, localOnly)
        val nativeGroup = try {
            store.hasLocalGroup(userId, conversation.id.value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ensureOwner(userId)
            return conversation.withoutUntrustedMlsMetadata()
        }
        ensureOwner(userId)
        if (!nativeGroup) return routedLegacy(conversation, userId, localOnly)
        if (!localOnly && network?.isOnline?.value == true && catchUp != null) {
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
            // The native title index and the most recent visible message are independent. A
            // page containing only suppressed events cannot erase an older chat preview.
            val recent = newestVisible(store, userId, conversation)
            val title = if (conversation.kind == ConversationKind.Group) {
                val indexed = store.indexedGroupTitle(userId, conversation.id.value)
                if (indexed == null) null else {
                    val title = (indexed.toVisibleMessage(conversation.id.value)?.content
                        as? MessageContent.System)?.event
                        ?.takeIf { it.kind == GroupMembershipEvent.Kind.TitleChanged }?.newTitle
                    check(title != null) { "Invalid native group title index" }
                    title
                }
            } else null
            recent to title
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ensureOwner(userId)
            return conversation.withoutUntrustedMlsMetadata()
        }
        ensureOwner(userId)
        return conversation.withoutUntrustedMlsMetadata(last?.toPreview(userId), openedTitle)
    }

    /** Read completed native history only. A suppressed title or an unattributed sender must
     * not prevent an older authenticated message from appearing in the inbox. Never substitute
     * the server's preview body when the native history runs out. */
    private suspend fun newestVisible(
        store: MlsNativeApplicationStore, userId: String, conversation: ConversationPreview,
    ): Message? {
        var cursor: MlsHistoryCursor? = null
        while (true) {
            ensureOwner(userId)
            val rows = store.history(userId, conversation.id.value, cursor, PREVIEW_PAGE_SIZE)
            if (rows.size > PREVIEW_PAGE_SIZE) throw IllegalStateException("Invalid native preview history page")
            for (row in rows) {
                val position = MlsHistoryCursor(row.createdAt, row.messageId)
                if (cursor != null && (position.createdAt > cursor.createdAt ||
                    position.createdAt == cursor.createdAt && position.messageId >= cursor.messageId)
                ) throw IllegalStateException("Native preview history did not advance")
                val visible = row.toVisibleMessage(conversation.id.value)
                cursor = position
                if (visible != null && senderBelongsToConversation(visible, conversation, userId)) {
                    ensureOwner(userId)
                    return visible
                }
            }
            if (rows.size < PREVIEW_PAGE_SIZE) return null
            yield()
        }
    }

    /** No local group is not proof of a legacy chat (e.g. an unjoined MLS device). The server
     * routing check must explicitly allow the old preview; offline/unknown and MLS-only blank it. */
    private suspend fun routedLegacy(
        conversation: ConversationPreview, userId: String, localOnly: Boolean,
    ): ConversationPreview {
        // No signed native group and no fresh explicit route: do not attempt an offline HTTP
        // lookup or trust a previously cached plaintext value as proof of legacy routing.
        if (localOnly) {
            ensureOwner(userId)
            return conversation.withoutUntrustedMlsMetadata()
        }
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
        const val PREVIEW_PAGE_SIZE: Int = 100
    }
}
