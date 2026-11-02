@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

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

internal class MlsContentRejected : Exception("MLS content could not be authenticated")
/** A valid MLS wire from a non-admin still advances the ratchet, but cannot rename a group. */
internal class MlsUnauthorizedTitle : Exception("MLS title author was not an administrator at send time")

internal fun MlsOpenedApplicationMessage.toVisibleMessage(expectedConversationId: String): Message? =
    try { toMessage(expectedConversationId) } catch (_: MlsUnauthorizedTitle) { null }

/** Use the *same* inner-context and content validation for timeline, reads and list previews.
 * Native history contains only completed protected rows; the backend's sender/content claims alone
 * never authorize display. Do not feed this result into Room or a widget snapshot. */
internal fun MlsOpenedApplicationMessage.toMessage(expectedConversationId: String): Message {
    if (messageId.isBlank() || conversationId != expectedConversationId || clientId.isBlank() ||
        senderId.isBlank() || senderDeviceId.isBlank() || groupId.isBlank() || epoch <= 0
    ) throw MlsContentRejected()
    val opened = SealedContent.openMls(content, SealedContent.Context(conversationId, clientId))
        as? SealedContent.Opened.Content ?: throw MlsContentRejected()
    val checked = when (val value = opened.content) {
        is MessageContent.Text -> value.takeIf { MessageValidator.validate(value.body) == null &&
            MessageValidator.normalize(value.body) == value.body }
        is MessageContent.Location -> value.takeIf { it.point.isValid &&
            (it.label == null || it.label.isNotBlank() && it.label.length <= MAX_MLS_LOCATION_LABEL) }
        is MessageContent.Sticker -> value.takeIf {
            it.art is StickerArt.Bundled && StickerIds.isValid(it.art.id) ||
                MlsMediaContent.valid(it, conversationId, senderId, clientId)
        }
        is MessageContent.Image, is MessageContent.MultiImage, is MessageContent.Video,
        is MessageContent.Audio, is MessageContent.AudioFile, is MessageContent.Document ->
            value.takeIf { MlsMediaContent.valid(it, conversationId, senderId, clientId) }
        is MessageContent.System -> value.takeIf {
            val event = it.event
            event.kind == GroupMembershipEvent.Kind.TitleChanged &&
                event.actorName.isEmpty() && event.memberName.isEmpty() &&
                event.newTitle?.let { title -> normalizedMlsGroupTitle(title) == title } == true &&
                opened.replyTo == null && opened.mentions.isEmpty()
        }
        else -> null // Forged membership event, unimplemented poll ballot or unknown content.
    } ?: throw MlsContentRejected()
    if (opened.mentions.size > MessageMentions.MAX_MENTIONS ||
        opened.mentions.distinct().size != opened.mentions.size ||
        checked !is MessageContent.Text && opened.mentions.isNotEmpty()
    ) throw MlsContentRejected()
    if (checked is MessageContent.System && !senderWasGroupAdmin) throw MlsUnauthorizedTitle()
    return Message(
        id = MessageId(messageId), clientId = ClientMessageId(clientId),
        conversationId = ConversationId(conversationId), senderId = UserId(senderId),
        content = checked, sentAt = createdAt, replyTo = opened.replyTo,
        mentions = opened.mentions, isStarred = isStarred,
    )
}

internal fun normalizedMlsGroupTitle(value: String): String? = value.trim().takeIf { title ->
    // Match the native SQLCipher title parser: UTF-16 length and both C0 and C1 controls.
    title.length in 1..64 && title.none { it in '\u0000'..'\u001F' || it in '\u007F'..'\u009F' }
}

internal const val MAX_MLS_LOCATION_LABEL: Int = 200
