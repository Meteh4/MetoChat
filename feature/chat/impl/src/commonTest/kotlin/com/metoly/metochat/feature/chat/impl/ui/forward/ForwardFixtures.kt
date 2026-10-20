@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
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
