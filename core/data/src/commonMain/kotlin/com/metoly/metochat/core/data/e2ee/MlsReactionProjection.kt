@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.yield

/**
 * Materialize authenticated MLS reaction events for a visible timeline page, a starred page or
 * one opened message. A reaction is an ordinary, bound MLS application wire, not a plaintext
 * Supabase sidecar. Native history is immutable and owner-bound; nothing here writes to Room.
 *
 * A page of older messages may have reactions in ANY later native page. Walk from the newest
 * completed row down to the oldest selected target instead of only inspecting the target's
 * page. This also rebuilds the view on a cold start and after a lost sender ACK. An index can
 * replace the scan later, but must preserve the same authenticated, hide-aware semantics.
 */
internal object MlsReactionProjection {
    suspend fun apply(
        native: MlsNativeApplicationStore, owner: LocalDataOwner, userId: String,
        conversationId: String, items: List<Message>,
    ): List<Message> {
        if (items.isEmpty()) return items
        if (owner.userId.value != userId || items.any { it.conversationId.value != conversationId ||
                it.content is MessageContent.Reaction
            }) throw MlsContentRejected()
        val targets = items.filter(MessageActionPolicy::canReact).associateBy { it.id.value }
        if (targets.isEmpty()) return items
        val oldest = targets.values.minWithOrNull(compareBy<Message> { it.sentAt }.thenBy { it.id.value })
            ?: return items
        val end = MlsHistoryCursor(oldest.sentAt, oldest.id.value)
        // A nullable value is a real removal, not an absent entry. The FIRST event for a
        // (message, account) in descending server-frozen history wins across all installations.
        val latest = mutableMapOf<String, MutableMap<UserId, String?>>()
        var cursor: MlsHistoryCursor? = null
        while (true) {
            if (owner.userId.value != userId) throw CancellationException("MLS reaction owner changed")
            val rows = native.history(userId, conversationId, cursor, PAGE_SIZE)
            if (rows.size > PAGE_SIZE) throw MlsContentRejected()
            for (row in rows) {
                val position = MlsHistoryCursor(row.createdAt, row.messageId)
                if (cursor != null && (position.createdAt > cursor.createdAt ||
                    position.createdAt == cursor.createdAt && position.messageId >= cursor.messageId)
                ) throw MlsContentRejected()
                // Events at or before the oldest target cannot mutate any selected target.
                if (position.createdAt < end.createdAt ||
                    position.createdAt == end.createdAt && position.messageId <= end.messageId
                ) return materialize(items, latest)
                cursor = position
                val message = row.toVisibleMessage(conversationId) ?: continue
                val event = message.content as? MessageContent.Reaction ?: continue
                if (event.targetMessageId.value !in targets) continue
                val choices = latest.getOrPut(event.targetMessageId.value) { mutableMapOf() }
                if (!choices.containsKey(message.senderId)) choices[message.senderId] = event.emoji
            }
            if (rows.size < PAGE_SIZE) return materialize(items, latest)
            yield()
        }
    }

    private fun materialize(
        items: List<Message>, latest: Map<String, Map<UserId, String?>>,
    ): List<Message> = items.map { message ->
        val events = latest[message.id.value].orEmpty()
        val reactions = events.mapNotNull { (userId, emoji) ->
            emoji?.let { MessageReaction(userId, it) }
        }.sortedBy { it.userId.value }
        message.copy(reactions = reactions)
    }

    private const val PAGE_SIZE = 100
}
