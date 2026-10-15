package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.ReportReason
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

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
internal data class ContactInfoUi(
    val profile: ContactProfileUi? = null,
    val isUnavailable: Boolean = false,
    val isOnline: Boolean = false,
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

/** Until when the chat is muted, ready for display. */
@Immutable
internal sealed interface MuteEndUi {
    /** Until switched back on. */
    data object Forever : MuteEndUi

    data class Today(val time: String) : MuteEndUi

    data class OnDay(val day: DateLabel, val time: String) : MuteEndUi
}

@Immutable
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
internal enum class RelationshipUi { Unknown, None, RequestSent, RequestReceived, Friends }

/**
 * The photos and videos of the chat.
 *
 * @property recent the newest visual files, for the strip under the media tile.
 * @property count how many are known so far; [hasMore] when older messages may hold more.
 */
@Immutable
internal data class ContactMediaUi(
    val recent: ImmutableList<ContactMediaThumbUi> = persistentListOf(),
    val count: Int = 0,
    val hasMore: Boolean = false,
    val isLoaded: Boolean = false,
)

@Immutable
internal data class ContactMediaThumbUi(
    val clientId: String,
    val position: Int,
    val source: MediaSource?,
    val isVideo: Boolean,
) {
    val key: String get() = "$clientId:$position"
}

@Immutable
internal data class CommonGroupUi(
    val conversationId: String,
    val title: String,
    val photoPath: String?,
    val memberCount: Int,
)

/** What is open over the screen. */
internal sealed interface ContactDialog {
    data object MuteDuration : ContactDialog

    data object ConfirmBlock : ContactDialog

    data object ConfirmUnblock : ContactDialog

    data object ConfirmRemoveFriend : ContactDialog

    data object ConfirmDeleteChat : ContactDialog

    data object Report : ContactDialog
}

/** The action that runs, so its control shows it and is not pressed twice. */
internal enum class ContactBusy { Message, Mute, Friendship, Block, Report, DeleteChat }

internal sealed interface ContactInfoAction {
    data object OpenAvatar : ContactInfoAction

    data object CloseAvatar : ContactInfoAction

    /** Opens the chat with the user, starting it when there is none yet. */
    data object Message : ContactInfoAction

    /** Back to the chat, with its search open. */
    data object SearchInChat : ContactInfoAction

    /** The notifications switch: off asks for how long, on unmutes. */
    data class SetMuted(val muted: Boolean) : ContactInfoAction

    data class MuteFor(val duration: MuteDuration) : ContactInfoAction

    data object AddFriend : ContactInfoAction

    data class AnswerRequest(val accept: Boolean) : ContactInfoAction

    data object RemoveFriend : ContactInfoAction

    data object Block : ContactInfoAction

    data object Unblock : ContactInfoAction

    data object Report : ContactInfoAction

    data class SubmitReport(val reason: ReportReason, val details: String) : ContactInfoAction

    data object DeleteChat : ContactInfoAction

    /** The dialog's confirm button: does what [ContactInfoUi.dialog] asked about. */
    data object Confirm : ContactInfoAction

    data object DismissDialog : ContactInfoAction

    data object CopyUsername : ContactInfoAction
}

internal sealed interface ContactInfoEffect {
    data class OpenConversation(val conversationId: String) : ContactInfoEffect

    /** The chat the screen was opened from takes over again, searching. */
    data class SearchConversation(val conversationId: String) : ContactInfoEffect

    /** The chat with the user was deleted: the screen, and the chat under it, are left. */
    data class ChatDeleted(val conversationId: String) : ContactInfoEffect

    data class CopyText(val text: String) : ContactInfoEffect

    data class MuteChanged(val isMuted: Boolean) : ContactInfoEffect

    data class Blocked(val isBlocked: Boolean) : ContactInfoEffect

    data object FriendRequestSent : ContactInfoEffect

    data object FriendRemoved : ContactInfoEffect

    data object Reported : ContactInfoEffect

    data class ShowFriendError(val error: FriendError) : ContactInfoEffect

    data class ShowConversationError(val error: ConversationError) : ContactInfoEffect
}

/** The server's answer about the profile; `null` profile when there is no such user. */
internal class LoadedContactProfile(val profile: UserProfile?)

/** What surrounds the profile: the chat's media, the groups in common, the presence. */
internal data class ContactSurroundings(
    val media: ContactMediaUi,
    val groups: ImmutableList<CommonGroupUi>,
    val isOnline: Boolean,
)

/** What the screen alone decides: the open dialog, the running action, the photo full screen. */
internal data class ContactLocalState(
    val dialog: ContactDialog? = null,
    val busy: ContactBusy? = null,
    val isAvatarOpen: Boolean = false,
)
