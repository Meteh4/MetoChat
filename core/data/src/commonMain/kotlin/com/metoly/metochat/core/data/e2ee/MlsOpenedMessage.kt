@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.MessageMentions
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.StickerIds
import com.metoly.metochat.core.model.user.UserId
import kotlin.uuid.Uuid

internal class MlsContentRejected : Exception("MLS content could not be authenticated")
/** A valid MLS wire from a non-admin still advances the ratchet, but cannot edit group metadata. */
internal class MlsUnauthorizedMetadata : Exception("MLS metadata author was not an administrator at send time")

internal fun MlsOpenedApplicationMessage.toVisibleMessage(expectedConversationId: String): Message? =
    try { toMessage(expectedConversationId) } catch (_: MlsUnauthorizedMetadata) { null }

/** Only native owner-bound history that passes the ordinary MLS inner-context, admin and title
 * validation may name a group in an OS push. The relay's plaintext title is never a fallback. */
internal fun MlsOpenedApplicationMessage.pushGroupTitleOrNull(expectedConversationId: String): String? {
    if (isHidden) return null
    val event = (toVisibleMessage(expectedConversationId)?.content as? MessageContent.System)?.event
    return event?.takeIf { it.kind == GroupMembershipEvent.Kind.TitleChanged }?.newTitle
}

/** Use the *same* inner-context and content validation for timeline, reads and list previews.
 * Native history contains only completed protected rows; the backend's sender/content claims alone
 * never authorize display. Do not feed this result into Room or a widget snapshot. */
internal fun MlsOpenedApplicationMessage.toMessage(expectedConversationId: String): Message {
    if (messageId.isBlank() || conversationId != expectedConversationId || clientId.isBlank() ||
        senderId.isBlank() || senderDeviceId.isBlank() || groupId.isBlank() || epoch <= 0 ||
        (deliveryOrder != null && deliveryOrder <= 0)
    ) throw MlsContentRejected()
    val opened = SealedContent.openMls(content, SealedContent.Context(conversationId, clientId))
        as? SealedContent.Opened.Content ?: throw MlsContentRejected()
    val checked = when (val value = opened.content) {
        is MessageContent.Text -> value.takeIf { MessageValidator.validate(value.body) == null &&
            MessageValidator.normalize(value.body) == value.body }
        is MessageContent.Location -> value.takeIf { it.point.isValid &&
            (it.label?.let { label ->
                label.isNotBlank() && label.length <= MAX_MLS_LOCATION_LABEL
            } ?: true) }
        is MessageContent.Sticker -> value.takeIf {
            ((it.art as? StickerArt.Bundled)?.let { art -> StickerIds.isValid(art.id) } == true) ||
                MlsMediaContent.valid(it, conversationId, senderId, clientId)
        }
        is MessageContent.Image, is MessageContent.MultiImage, is MessageContent.Video,
        is MessageContent.Audio, is MessageContent.AudioFile, is MessageContent.Document ->
            value.takeIf { MlsMediaContent.valid(it, conversationId, senderId, clientId) }
        is MessageContent.Reaction -> value.takeIf { reaction ->
            opened.replyTo == null && opened.mentions.isEmpty() &&
                validMlsActionTarget(reaction.targetMessageId, messageId) &&
                (reaction.emoji?.let { emoji ->
                    MessageActionPolicy.isValidReactionEmoji(emoji) &&
                        MessageActionPolicy.canonicalizeReactionEmoji(emoji) == emoji
                } ?: true)
        }
        is MessageContent.Edit -> value.takeIf { edit ->
            opened.replyTo == null && opened.mentions.isEmpty() &&
                validMlsActionTarget(edit.targetMessageId, messageId) &&
                (edit.newText?.let { text ->
                    MessageValidator.validate(text) == null &&
                        MessageValidator.normalize(text) == text
                } ?: true)
        }
        is MessageContent.Retraction -> value.takeIf { event ->
            opened.replyTo == null && opened.mentions.isEmpty() &&
                validMlsActionTarget(event.targetMessageId, messageId)
        }
        is MessageContent.Poll -> value.takeIf { poll ->
            opened.mentions.isEmpty() && MlsPollContent.valid(poll, clientId)
        }
        is MessageContent.PollVote -> value.takeIf { vote ->
            opened.replyTo == null && opened.mentions.isEmpty() &&
                validMlsActionTarget(vote.targetMessageId, messageId) &&
                MlsPollContent.validVoteEnvelope(vote)
        }
        is MessageContent.System -> value.takeIf {
            val event = it.event
            event.actorName.isEmpty() && event.memberName.isEmpty() &&
                opened.replyTo == null && opened.mentions.isEmpty() &&
                when (event.kind) {
                    GroupMembershipEvent.Kind.TitleChanged -> event.newPhoto == null &&
                        event.newTitle?.let { title -> normalizedMlsGroupTitle(title) == title } == true
                    GroupMembershipEvent.Kind.PhotoChanged -> event.newTitle == null &&
                        MlsGroupPhotoInline.valid(event.newPhoto)
                    else -> false // A member may not forge a legacy server system event.
                }
        }
        else -> null // Deleted placeholders, forged membership activity or unknown content.
    } ?: throw MlsContentRejected()
    // The server suppresses alerts for `8e2e`-tagged client IDs without seeing ciphertext.
    // The authenticated inner context must still prove this is an action, not a hidden message.
    if (MlsSilentEventIds.isSilent(clientId) && !MlsSilentEventIds.isAction(checked)) {
        throw MlsContentRejected()
    }
    if (opened.mentions.size > MessageMentions.MAX_MENTIONS ||
        opened.mentions.distinct().size != opened.mentions.size ||
        checked !is MessageContent.Text && opened.mentions.isNotEmpty()
    ) throw MlsContentRejected()
    if (checked is MessageContent.System && !senderWasGroupAdmin) throw MlsUnauthorizedMetadata()
    return Message(
        id = MessageId(messageId), clientId = ClientMessageId(clientId),
        conversationId = ConversationId(conversationId), senderId = UserId(senderId),
        content = checked, sentAt = createdAt, replyTo = opened.replyTo,
        mentions = opened.mentions, isStarred = isStarred,
        isNativeMls = true, mlsDeliveryOrder = deliveryOrder,
    )
}

/** A target is an exact canonical relay message ID, never an arbitrary local/native key. */
private fun validMlsActionTarget(target: MessageId, eventMessageId: String): Boolean =
    target.value != eventMessageId &&
        runCatching { Uuid.parse(target.value).toString() == target.value }.getOrDefault(false)

internal fun normalizedMlsGroupTitle(value: String): String? = value.trim().takeIf { title ->
    // Match the native SQLCipher title parser: UTF-16 length and both C0 and C1 controls.
    title.length in 1..64 && title.none { it in '\u0000'..'\u001F' || it in '\u007F'..'\u009F' }
}

internal const val MAX_MLS_LOCATION_LABEL: Int = 200
