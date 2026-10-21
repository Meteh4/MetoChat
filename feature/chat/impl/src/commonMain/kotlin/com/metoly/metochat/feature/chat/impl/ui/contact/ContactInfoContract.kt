@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.ReportReason
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.core.model.presence.PresenceVisibility
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.core.ui.time.PresenceStatusLabel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * The contact info screen (ADR 0029): who a user is, how the signed-in user stands with them,
 * and what the two share. Opened from a chat's top bar, with the chat known, or elsewhere by the
 * user alone — then the chat is looked for among the stored conversations.
 *
 * @property profile `null` while the profile loads (or when the user does not exist, see
 *   [isUnavailable]).
 * @property conversationId the direct chat with the user when there is one this device knows.
 * @property muteEnd until when the chat's notifications are off; `null` when they are on.
 * @property relationship where the two stand; [RelationshipUi.Unknown] until the server answered.
 * @property media what the chat holds, when the chat is known.
 * @property groupsInCommon the groups both are members of, newest activity first.
 * @property dialog the confirmation or sheet that is open.
 * @property busy the action running, with its button showing it.
 */
@Immutable
@Serializable
internal data class ContactInfoUi(
    val profile: ContactProfileUi? = null,
    val isUnavailable: Boolean = false,
    val isOnline: Boolean = false,
    val presenceStatus: PresenceStatusLabel? = null,
    val ownPresenceRestriction: OwnPresenceRestrictionUi? = null,
    val conversationId: String? = null,
    val muteEnd: MuteEndUi? = null,
    val relationship: RelationshipUi = RelationshipUi.Unknown,
    val isBlockedByMe: Boolean = false,
    val media: ContactMediaUi = ContactMediaUi(),
    val groupsInCommon: ImmutableList<CommonGroupUi> = persistentListOf(),
    val dialog: ContactDialog? = null,
    val busy: ContactBusy? = null,
    val isAvatarOpen: Boolean = false,
) {
    val isMuted: Boolean get() = muteEnd != null
    val isLoading: Boolean get() = profile == null && !isUnavailable
}

/**
 * Self-caused reciprocity explanation when presence is hidden strictly due to the viewer's own
 * visibility setting — computed exclusively from viewer-owned fields so zero information about the
 * contact's private settings or block state is ever disclosed.
 */
@Serializable
internal enum class OwnPresenceRestrictionUi {
    HiddenBecauseNobody,
    HiddenBecauseFriendsOnly,
}

internal fun resolveOwnPresenceRestriction(
    ownVisibility: PresenceVisibility,
    relationship: RelationshipUi,
    isBlockedByMe: Boolean,
): OwnPresenceRestrictionUi? {
    if (isBlockedByMe) return null
    return when {
        ownVisibility == PresenceVisibility.NOBODY -> OwnPresenceRestrictionUi.HiddenBecauseNobody
        ownVisibility == PresenceVisibility.FRIENDS &&
            relationship != RelationshipUi.Friends &&
            relationship != RelationshipUi.Unknown -> OwnPresenceRestrictionUi.HiddenBecauseFriendsOnly
        else -> null
    }
}

/** Until when the chat is muted, ready for display. */
@Immutable
@Serializable
internal sealed interface MuteEndUi {
    /** Until switched back on. */
    @Serializable
    data object Forever : MuteEndUi

    @Serializable
    data class Today(val time: String) : MuteEndUi

    @Serializable
    data class OnDay(val day: DateLabel, val time: String) : MuteEndUi
}

@Immutable
@Serializable
internal data class ContactProfileUi(
    val userId: String,
    val displayName: String?,
    val handle: String,
    val avatarUrl: String?,
    val bio: String?,
) {
    /** What the screen calls the user: the display name, or the handle without one. */
    val title: String get() = displayName?.takeIf { it.isNotBlank() } ?: handle
}

/** The friendship, as the screen offers to change it. */
@Serializable
internal enum class RelationshipUi { Unknown, None, RequestSent, RequestReceived, Friends }

/**
 * The photos and videos of the chat.
 *
 * @property recent the newest visual files, for the strip under the media tile.
 * @property count how many are known so far; [hasMore] when older messages may hold more.
 */
@Immutable
@Serializable
internal data class ContactMediaUi(
    val recent: ImmutableList<ContactMediaThumbUi> = persistentListOf(),
    val count: Int = 0,
    val hasMore: Boolean = false,
    val isLoaded: Boolean = false,
)

@Immutable
@Serializable
internal data class ContactMediaThumbUi(
    val clientId: String,
    val position: Int,
    val source: MediaSource?,
    val isVideo: Boolean,
) {
    val key: String get() = "$clientId:$position"
}

@Immutable
@Serializable
internal data class CommonGroupUi(
    val conversationId: String,
    val title: String,
    val photoPath: String?,
    val memberCount: Int,
)

/** What is open over the screen. */
@Serializable
internal sealed interface ContactDialog {
    @Serializable
    data object MuteDuration : ContactDialog

    @Serializable
    data object ConfirmBlock : ContactDialog

    @Serializable
    data object ConfirmUnblock : ContactDialog

    @Serializable
    data object ConfirmRemoveFriend : ContactDialog

    @Serializable
    data object ConfirmDeleteChat : ContactDialog

    @Serializable
    data object Report : ContactDialog
}

/** The action that runs, so its control shows it and is not pressed twice. */
@Serializable
internal enum class ContactBusy { Message, Mute, Friendship, Block, Report, DeleteChat }

@Serializable
internal sealed interface ContactInfoAction {
    @Serializable
    data object OpenAvatar : ContactInfoAction

    @Serializable
    data object CloseAvatar : ContactInfoAction

    /** Opens the chat with the user, starting it when there is none yet. */
    @Serializable
    data object Message : ContactInfoAction

    /** Back to the chat, with its search open. */
    @Serializable
    data object SearchInChat : ContactInfoAction

    /** The notifications switch: off asks for how long, on unmutes. */
    @Serializable
    data class SetMuted(val muted: Boolean) : ContactInfoAction

    @Serializable
    data class MuteFor(val duration: MuteDuration) : ContactInfoAction

    @Serializable
    data object AddFriend : ContactInfoAction

    @Serializable
    data class AnswerRequest(val accept: Boolean) : ContactInfoAction

    @Serializable
    data object RemoveFriend : ContactInfoAction

    @Serializable
    data object Block : ContactInfoAction

    @Serializable
    data object Unblock : ContactInfoAction

    @Serializable
    data object Report : ContactInfoAction

    @Serializable
    data class SubmitReport(val reason: ReportReason, val details: String) : ContactInfoAction

    @Serializable
    data object DeleteChat : ContactInfoAction

    /** The dialog's confirm button: does what [ContactInfoUi.dialog] asked about. */
    @Serializable
    data object Confirm : ContactInfoAction

    @Serializable
    data object DismissDialog : ContactInfoAction

    @Serializable
    data object CopyUsername : ContactInfoAction
}

@Serializable
internal sealed interface ContactInfoEffect {
    @Serializable
    data class OpenConversation(val conversationId: String) : ContactInfoEffect

    /** The chat the screen was opened from takes over again, searching. */
    @Serializable
    data class SearchConversation(val conversationId: String) : ContactInfoEffect

    /** The chat with the user was deleted: the screen, and the chat under it, are left. */
    @Serializable
    data class ChatDeleted(val conversationId: String) : ContactInfoEffect

    @Serializable
    data class CopyText(val text: String) : ContactInfoEffect

    @Serializable
    data class MuteChanged(val isMuted: Boolean) : ContactInfoEffect

    @Serializable
    data class Blocked(val isBlocked: Boolean) : ContactInfoEffect

    @Serializable
    data object FriendRequestSent : ContactInfoEffect

    @Serializable
    data object FriendRemoved : ContactInfoEffect

    @Serializable
    data object Reported : ContactInfoEffect

    @Serializable
    data class ShowFriendError(val error: FriendError) : ContactInfoEffect

    @Serializable
    data class ShowConversationError(val error: ConversationError) : ContactInfoEffect
}

/** The server's answer about the profile; `null` profile when there is no such user. */
internal class LoadedContactProfile(val profile: UserProfile?)

/** What surrounds the profile: the chat's media, the groups in common, the presence. */
@Serializable
internal data class ContactSurroundings(
    val media: ContactMediaUi,
    val groups: ImmutableList<CommonGroupUi>,
    val isOnline: Boolean,
    val presenceStatus: PresenceStatusLabel? = null,
    val ownVisibility: PresenceVisibility = PresenceVisibility.EVERYONE,
)

/** What the screen alone decides: the open dialog, the running action, the photo full screen. */
@Serializable
internal data class ContactLocalState(
    val dialog: ContactDialog? = null,
    val busy: ContactBusy? = null,
    val isAvatarOpen: Boolean = false,
)
