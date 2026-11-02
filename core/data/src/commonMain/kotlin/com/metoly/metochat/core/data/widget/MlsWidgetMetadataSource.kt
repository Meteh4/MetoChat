@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import com.metoly.metochat.core.data.e2ee.MlsHistoryCursor
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationStore
import com.metoly.metochat.core.data.e2ee.toVisibleMessage
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.data.local.LocalDataOwner
import kotlinx.coroutines.CancellationException

/** Routing metadata extracted from completed, owner-bound native MLS history. No decrypted body,
 * caption, filename, key, wire, group ID or sender device enters a widget snapshot. */
internal data class MlsWidgetMessage(
    val messageId: String,
    val conversationId: String,
    val senderId: String,
    val sentAtEpochMillis: Long,
)

/** Presence in the result means a native MLS group exists (or its vault is temporarily locked):
 * never replace it with a Room/legacy message or an untrusted server preview. */
internal data class MlsWidgetHistory(
    val conversationId: String,
    val newest: MlsWidgetMessage?,
    val incoming: List<MlsWidgetMessage>,
)

internal interface MlsWidgetMetadataSource {
    suspend fun recent(ownerId: String, conversationIds: List<String>, perChat: Int): List<MlsWidgetHistory>
}

/** A widget process cannot open the native vault. The signed-in app alone opens a *bounded* slice
 * of protected, completed history and publishes generic labels and authenticated routing IDs. */
internal class NativeMlsWidgetMetadataSource(
    private val native: MlsNativeApplicationStore,
    private val owner: LocalDataOwner,
) : MlsWidgetMetadataSource {
    override suspend fun recent(ownerId: String, conversationIds: List<String>, perChat: Int): List<MlsWidgetHistory> {
        if (owner.userId.value != ownerId || perChat !in 1..10) return emptyList()
        val result = mutableListOf<MlsWidgetHistory>()
        for (conversationId in conversationIds.distinct().take(MAX_CHATS_TO_SCAN)) {
            if (owner.userId.value != ownerId) return emptyList()
            try {
                if (!native.hasLocalGroup(ownerId, conversationId)) continue
                val incoming = mutableListOf<MlsWidgetMessage>()
                var newest: MlsWidgetMessage? = null
                var before: MlsHistoryCursor? = null
                for (page in 0 until MAX_PAGES) {
                    val batch = native.history(ownerId, conversationId, before, HISTORY_PAGE_SIZE)
                    if (batch.size > HISTORY_PAGE_SIZE) error("Invalid native history page")
                    var prior = before
                    for (row in batch) {
                        if (row.conversationId != conversationId || row.messageId.isBlank() ||
                            row.senderId.isBlank() || row.clientId.isBlank() || row.groupId.isBlank() || row.epoch <= 0 ||
                            prior != null && (row.createdAt > prior.createdAt ||
                                row.createdAt == prior.createdAt && row.messageId >= prior.messageId)
                        ) error("Invalid native widget history")
                        prior = MlsHistoryCursor(row.createdAt, row.messageId)
                        val opened = row.toVisibleMessage(conversationId) ?: continue
                        if (opened.content is MessageContent.Reaction ||
                            opened.content is MessageContent.Edit ||
                            opened.content is MessageContent.Retraction ||
                            opened.content is MessageContent.PollVote) continue
                        val entry = MlsWidgetMessage(row.messageId, conversationId, opened.senderId.value,
                            row.createdAt.toEpochMilliseconds())
                        if (newest == null) newest = entry
                        if (opened.senderId.value != ownerId && incoming.size < perChat) incoming += entry
                    }
                    if (owner.userId.value != ownerId) return emptyList()
                    if (batch.size < HISTORY_PAGE_SIZE || incoming.size == perChat) break
                    before = prior ?: break
                }
                result += MlsWidgetHistory(conversationId, newest, incoming)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A locked/corrupt native vault is not permission to show old Room text. The
                // mapper will suppress legacy content for this chat and publish no MLS message.
                result += MlsWidgetHistory(conversationId, null, emptyList())
            }
        }
        return if (owner.userId.value == ownerId) result else emptyList()
    }

    private companion object {
        // 40 newest chats + at most 160 balanced Room message candidates in a publisher pass.
        const val MAX_CHATS_TO_SCAN: Int = 200
        const val HISTORY_PAGE_SIZE: Int = 20
        const val MAX_PAGES: Int = 2
    }
}
