@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.message.withEditedText
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.yield

/**
 * Reconstruct edits, reactions, visible retractions and poll tallies from completed native MLS
 * history. Mutations do not rewrite another sender's protected message, copy a media key or create
 * a plaintext server sidecar. The signed native sender is the ONLY actor; a relay row cannot
 * authorize an edit/deletion or contribute a ballot. Events are not timeline bubbles, search hits
 * or inbox previews.
 *
 * A page of old messages may have changes in ANY later native page. Walk from newest completed
 * history to the oldest selected target. This works on restart and after an uncertain sender
 * ACK; an eventual native index must retain these authenticated, owner/hide-aware semantics.
 */
internal object MlsMessageMutationProjection {
    suspend fun apply(
        native: MlsNativeApplicationStore, owner: LocalDataOwner, userId: String,
        conversationId: String, items: List<Message>,
    ): List<Message> {
        if (items.isEmpty()) return items
        if (owner.userId.value != userId || items.any { it.conversationId.value != conversationId ||
                it.content is MessageContent.Reaction || it.content is MessageContent.Edit ||
                it.content is MessageContent.Retraction || it.content is MessageContent.PollVote
            }) throw MlsContentRejected()
        // An older page can contain an already projected UI copy. Restore the ORIGINAL completed
        // native row, including an untallied poll, before choosing targets. Otherwise reloading
        // a page could add votes twice or keep a hidden mutation in the in-memory window.
        val originals = items.map { selected ->
            if (selected.editedAt == null && selected.content !is MessageContent.Deleted &&
                selected.content !is MessageContent.Poll
            ) selected else {
                if (owner.userId.value != userId) throw CancellationException("MLS mutation owner changed")
                val record = native.authenticatedRecord(userId, conversationId, selected.id.value)
                    ?.takeUnless { it.isHidden } ?: throw MlsContentRejected()
                val original = record.toVisibleMessage(conversationId) ?: throw MlsContentRejected()
                if (original.id != selected.id || original.clientId != selected.clientId ||
                    original.senderId != selected.senderId || original.sentAt != selected.sentAt
                ) throw MlsContentRejected()
                original
            }
        }
        val targets = originals.filter(MessageActionPolicy::canReact).associateBy { it.id.value }
        if (targets.isEmpty()) return originals
        val oldest = targets.values.minWithOrNull(compareBy<Message> { it.sentAt }.thenBy { it.id.value })
            ?: return originals
        val end = MlsHistoryCursor(oldest.sentAt, oldest.id.value)
        // A null reaction and an empty ballot are real removals, not absent entries. The first
        // VALID event in descending server-frozen history wins for each (message, account).
        val reactions = mutableMapOf<String, MutableMap<UserId, String?>>()
        val edits = mutableMapOf<String, Message>()
        val retractions = mutableMapOf<String, Message>()
        val pollVotes = mutableMapOf<String, MutableMap<UserId, List<String>>>()
        var cursor: MlsHistoryCursor? = null
        while (true) {
            if (owner.userId.value != userId) throw CancellationException("MLS mutation owner changed")
            val rows = native.history(userId, conversationId, cursor, PAGE_SIZE)
            if (rows.size > PAGE_SIZE) throw MlsContentRejected()
            for (row in rows) {
                val position = MlsHistoryCursor(row.createdAt, row.messageId)
                if (cursor != null && (position.createdAt > cursor.createdAt ||
                    position.createdAt == cursor.createdAt && position.messageId >= cursor.messageId)
                ) throw MlsContentRejected()
                if (!after(position, end)) {
                    return materialize(originals, userId, reactions, edits, retractions, pollVotes)
                }
                cursor = position
                val event = row.toVisibleMessage(conversationId) ?: continue
                when (val content = event.content) {
                    is MessageContent.Reaction -> {
                        val target = targets[content.targetMessageId.value] ?: continue
                        if (!after(position, MlsHistoryCursor(target.sentAt, target.id.value))) continue
                        val choices = reactions.getOrPut(target.id.value) { mutableMapOf() }
                        if (!choices.containsKey(event.senderId)) choices[event.senderId] = content.emoji
                    }
                    is MessageContent.Edit -> {
                        val target = targets[content.targetMessageId.value] ?: continue
                        if (edits.containsKey(target.id.value) || event.senderId != target.senderId ||
                            !after(position, MlsHistoryCursor(target.sentAt, target.id.value)) ||
                            !MessageActionPolicy.canEdit(target, event.senderId, event.sentAt) ||
                            content.newText == null && target.content is MessageContent.Text
                        ) continue
                        edits[target.id.value] = event
                    }
                    is MessageContent.Retraction -> {
                        val target = targets[content.targetMessageId.value] ?: continue
                        if (retractions.containsKey(target.id.value) || event.senderId != target.senderId ||
                            !after(position, MlsHistoryCursor(target.sentAt, target.id.value)) ||
                            !MessageActionPolicy.canDeleteForEveryone(target, event.senderId, event.sentAt)
                        ) continue
                        retractions[target.id.value] = event
                    }
                    is MessageContent.PollVote -> {
                        val target = targets[content.targetMessageId.value] ?: continue
                        val poll = (target.content as? MessageContent.Poll)?.poll ?: continue
                        if (!after(position, MlsHistoryCursor(target.sentAt, target.id.value)) ||
                            MlsPollContent.canonicalChoices(poll, content.optionIds) != content.optionIds
                        ) continue
                        val votes = pollVotes.getOrPut(target.id.value) { mutableMapOf() }
                        // The credential is attributed to its account, not to a device ID supplied
                        // by the relay. Several installations of one account still get ONE ballot.
                        if (!votes.containsKey(event.senderId)) votes[event.senderId] = content.optionIds
                    }
                    else -> Unit
                }
            }
            if (rows.size < PAGE_SIZE) {
                return materialize(originals, userId, reactions, edits, retractions, pollVotes)
            }
            yield()
        }
    }

    private fun after(a: MlsHistoryCursor, b: MlsHistoryCursor): Boolean =
        a.createdAt > b.createdAt || a.createdAt == b.createdAt && a.messageId > b.messageId

    private fun materialize(
        items: List<Message>, userId: String, reactions: Map<String, Map<UserId, String?>>,
        edits: Map<String, Message>, retractions: Map<String, Message>,
        pollVotes: Map<String, Map<UserId, List<String>>>,
    ): List<Message> = items.map { message ->
        val removed = retractions.containsKey(message.id.value)
        val latest = edits[message.id.value]
        val newText = (latest?.content as? MessageContent.Edit)?.newText
        val choices = reactions[message.id.value].orEmpty()
        val applied = choices.mapNotNull { (senderId, emoji) ->
            emoji?.let { MessageReaction(senderId, it) }
        }.sortedBy { it.userId.value }
        val content = when {
            removed -> MessageContent.Deleted
            latest != null -> message.content.withEditedText(newText)
            else -> message.content
        }
        val poll = content as? MessageContent.Poll
        val tallied = if (poll != null) {
            val votes = pollVotes[message.id.value].orEmpty()
            val own = votes[UserId(userId)].orEmpty()
            poll.copy(poll = poll.poll.copy(
                options = poll.poll.options.map { option -> option.copy(
                    votes = votes.values.count { option.id in it },
                    selected = option.id in own,
                ) },
                votesAvailable = true,
            ))
        } else content
        message.copy(
            content = tallied,
            editedAt = if (removed) null else latest?.sentAt,
            reactions = if (removed) emptyList() else applied,
            replyTo = if (removed) null else message.replyTo,
            mentions = if (removed) emptyList() else message.mentions,
            linkPreview = if (removed) null else message.linkPreview,
        )
    }

    private const val PAGE_SIZE = 100
}
