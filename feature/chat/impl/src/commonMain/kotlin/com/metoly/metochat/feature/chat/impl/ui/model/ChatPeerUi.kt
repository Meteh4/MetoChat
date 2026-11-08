@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.serialization.Serializable

/**
 * A direct-chat peer or group header, as shown in the top bar.
 *
 * @property title display name, group title, or the handle when there is none.
 * @property handle e.g. "@jane" for a direct chat.
 * @property memberCount number of group participants, including the signed-in user.
 * @property onlineMemberCount number of other group participants currently permitted to appear
 *   online to the signed-in user (excludes the viewer and hidden/blocked peers).
 * @property groupPhotoPath Storage path of the group's photo (`chat-media`), `null` without one.
 * @property userId the peer's id for a direct chat (its contact info opens from the top bar); `null` for a group.
 */
@Immutable
@Serializable
internal data class ChatPeerUi(
    val title: String,
    val handle: String,
    val avatarUrl: String?,
    val isGroup: Boolean = false,
    val memberCount: Int = 0,
    val onlineMemberCount: Int = 0,
    val groupPhotoPath: String? = null,
    val userId: String? = null,
    val groupId: String? = null,
)

internal fun UserProfile.toChatPeerUi(): ChatPeerUi = ChatPeerUi(
    title = displayName?.takeIf { it.isNotBlank() } ?: "@$username",
    handle = "@$username",
    avatarUrl = avatarUrl,
    userId = id.value,
)

/** A group member as a reader of a message; the name is the one [toGroupMemberNames] shows. */
internal fun ConversationParticipant.toGroupReaderUi(): GroupReaderUi = GroupReaderUi(
    userId = profile.id.value,
    name = profile.displayName?.takeIf(String::isNotBlank) ?: "@${profile.username}",
    avatarUrl = profile.avatarUrl,
)

internal fun ConversationPreview.toGroupMemberNames(): Map<String, String> =
    participants.associate { participant ->
        participant.profile.id.value to (
            participant.profile.displayName?.takeIf(String::isNotBlank) ?: "@${participant.profile.username}"
            )
    }

internal fun ConversationPreview.toChatHeaderUi(
    onlineUserIds: Set<UserId> = emptySet(),
    viewerId: UserId? = null,
): ChatPeerUi? = when (kind) {
    ConversationKind.Direct -> peer?.toChatPeerUi()
    ConversationKind.Group -> ChatPeerUi(
        title = title.orEmpty(),
        handle = "",
        avatarUrl = null,
        isGroup = true,
        memberCount = participants.size,
        onlineMemberCount = participants.count { participant ->
            participant.profile.id != viewerId && participant.profile.id in onlineUserIds
        },
        groupPhotoPath = groupPhotoPath,
        groupId = id.value,
    )
}

/**
 * Memoises [toChatHeaderUi] for one preview, one online-user set and one viewer (F02/F09/F13).
 *
 * The wide `ChatUiState` combine rebuilds the header on every emission — a typing tick, upload
 * percentage, poll vote or message action — even when `conversation`, `relevantOnlineUsers` and
 * the viewer are all still the exact same immutable instances. For a group, [toChatHeaderUi] walks
 * every participant and performs a hash lookup per member to count who is online, then allocates a
 * fresh [ChatPeerUi]; that new instance also invalidates the top bar's strong skipping.
 *
 * Both collections are `StateFlow` values and are immutable, so identity is a sound key. `viewerId`
 * is a value class compared by equality, so an account switch still rebuilds the header. `compute`
 * is injected to keep the cache pure and testable without a real [ConversationPreview].
 */
internal class ChatHeaderCache<P : Any, S : Any>(
    private val compute: (P?, S, UserId?) -> ChatPeerUi?,
) {
    private var preview: P? = null
    private var onlineUserIds: S? = null
    private var viewerId: UserId? = null
    private var header: ChatPeerUi? = null
    private var initialized = false

    /** The same header instance until the preview, online set or viewer actually changes. */
    fun of(preview: P?, onlineUserIds: S, viewerId: UserId?): ChatPeerUi? {
        if (initialized &&
            preview === this.preview &&
            onlineUserIds === this.onlineUserIds &&
            viewerId == this.viewerId
        ) return header
        val next = compute(preview, onlineUserIds, viewerId)
        this.preview = preview
        this.onlineUserIds = onlineUserIds
        this.viewerId = viewerId
        header = next
        initialized = true
        return next
    }
}
