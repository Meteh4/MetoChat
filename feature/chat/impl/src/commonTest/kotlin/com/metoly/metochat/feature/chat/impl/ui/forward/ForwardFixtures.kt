@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.time.Instant

/** What the forward picker's tests list: one moment of the chat list, as the store holds it. */
internal val FixturesNow: Instant = Instant.parse("2026-10-08T12:00:00Z")

/** A direct chat with [username]'s profile; [displayName] blank or `null` leaves the handle to name it. */
internal fun directChat(
    id: String,
    username: String = "jane",
    displayName: String? = "Jane Doe",
) = ConversationPreview(
    id = ConversationId(id),
    peer = UserProfile(
        id = UserId(username),
        username = username,
        displayName = displayName,
        avatarUrl = "https://cdn.test/$username.png",
    ),
    lastActivityAt = FixturesNow,
    kind = ConversationKind.Direct,
)

/** A group of [members] people, with [title] (`null` leaves the row to word it) and [photoPath]. */
internal fun groupChat(
    id: String,
    title: String? = "Team",
    members: Int = 3,
    photoPath: String? = null,
) = ConversationPreview(
    id = ConversationId(id),
    peer = null,
    lastActivityAt = FixturesNow,
    kind = ConversationKind.Group,
    title = title,
    participants = List(members) { index ->
        ConversationParticipant(
            profile = UserProfile(id = UserId("member-$index"), username = "member$index"),
            role = if (index == 0) ConversationRole.Admin else ConversationRole.Member,
        )
    },
    groupPhotoPath = photoPath,
)

/** The conversation the message the picker forwards was written in. */
internal const val FixturesSourceConversation = "source-chat"

/**
 * A text message this device holds: the picker reads what it forwards from the device database, so
 * a forward of a message that carries no file is one the server copies (ADR 0005 §8).
 */
internal fun storedTextMessage(id: String = "m1", body: String = "Look at this") = Message(
    id = MessageId(id),
    clientId = ClientMessageId("client-$id"),
    conversationId = ConversationId(FixturesSourceConversation),
    senderId = UserId("peer"),
    content = MessageContent.Text(body),
    sentAt = FixturesNow,
)

/**
 * A photo this device holds, in Storage: forwarding it sends a copy of the file through the send
 * path instead of asking the server to copy the row (ADR 0005 §8).
 */
internal fun storedPhotoMessage(id: String = "m2", caption: String? = null) = Message(
    id = MessageId(id),
    clientId = ClientMessageId("client-$id"),
    conversationId = ConversationId(FixturesSourceConversation),
    senderId = UserId("peer"),
    content = MessageContent.Image(
        image = ImageAttachment(
            source = MediaSource.Remote("$FixturesSourceConversation/peer/client-$id/0.jpg"),
            sizeBytes = 20_000L,
            mimeType = "image/jpeg",
        ),
        caption = caption,
    ),
    sentAt = FixturesNow,
)
