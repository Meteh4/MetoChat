@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.domain.message.MessageMentions
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MentionMember
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlinx.serialization.Serializable
import kotlin.time.Instant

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

/** Conversation-derived inputs consumed together by the message mapper (F02/F03). */
internal data class ConversationRenderContext(
    val peerState: Pair<UserId?, Instant?>? = null,
    val senderNames: Map<String, String> = emptyMap(),
    val mentionNames: Map<String, String> = emptyMap(),
    val members: List<ConversationParticipant> = emptyList(),
)

/**
 * Projects the conversation once so its peer cursor, sender names, mention names and members arrive
 * atomically at the message-render combine. Sender names and [MentionMember]s share one participant
 * pass; independently mapping these fields let one conversation update trigger several full renders.
 */
internal fun ConversationPreview.toConversationRenderContext(): ConversationRenderContext {
    if (participants.isEmpty()) {
        return ConversationRenderContext(peerState = peer?.id to peerLastReadAt)
    }
    val isGroup = kind == ConversationKind.Group
    val senderNames = LinkedHashMap<String, String>(participants.size)
    val mentionMembers = if (isGroup) ArrayList<MentionMember>(participants.size) else null
    for (participant in participants) {
        val profile = participant.profile
        senderNames[profile.id.value] =
            profile.displayName?.takeIf(String::isNotBlank) ?: "@${profile.username}"
        mentionMembers?.add(
            MentionMember(
                id = profile.id,
                displayName = profile.displayName,
                username = profile.username,
            ),
        )
    }
    val mentionNames = mentionMembers
        ?.let { members -> MessageMentions.mentionNames(members).mapKeys { (id, _) -> id.value } }
        ?: emptyMap()
    return ConversationRenderContext(
        peerState = peer?.id to peerLastReadAt,
        senderNames = senderNames,
        mentionNames = mentionNames,
        members = if (isGroup) participants else emptyList(),
    )
}

/** Only group headers display member presence; direct peers use their separate presence label. */
internal fun ConversationPreview.relevantOnlineUserIds(onlineUserIds: Set<UserId>): Set<UserId> = when (kind) {
    ConversationKind.Direct -> emptySet()
    ConversationKind.Group -> participants.mapNotNullTo(HashSet(participants.size)) { participant ->
        participant.profile.id.takeIf { it in onlineUserIds }
    }
}

internal fun ConversationPreview.onlineMemberCount(
    onlineUserIds: Set<UserId>,
    viewerId: UserId?,
): Int = if (kind == ConversationKind.Group) {
    participants.count { participant ->
        participant.profile.id != viewerId && participant.profile.id in onlineUserIds
    }
} else {
    0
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
        onlineMemberCount = onlineMemberCount(onlineUserIds, viewerId),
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
