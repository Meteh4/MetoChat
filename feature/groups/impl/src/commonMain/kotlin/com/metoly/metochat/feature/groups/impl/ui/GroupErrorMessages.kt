@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_error_friends
import com.metoly.metochat.feature.groups.impl.resources.groups_error_invalid_title
import com.metoly.metochat.feature.groups.impl.resources.groups_error_invalid_photo
import com.metoly.metochat.feature.groups.impl.resources.groups_error_photo_too_large
import com.metoly.metochat.feature.groups.impl.resources.groups_error_last_admin
import com.metoly.metochat.feature.groups.impl.resources.groups_error_member_required
import com.metoly.metochat.feature.groups.impl.resources.groups_error_mute_network
import com.metoly.metochat.feature.groups.impl.resources.groups_error_mute_unknown
import com.metoly.metochat.feature.groups.impl.resources.groups_error_network
import com.metoly.metochat.feature.groups.impl.resources.groups_error_not_found
import com.metoly.metochat.feature.groups.impl.resources.groups_error_not_friends
import com.metoly.metochat.feature.groups.impl.resources.groups_error_permission
import com.metoly.metochat.feature.groups.impl.resources.groups_error_session
import com.metoly.metochat.feature.groups.impl.resources.groups_error_too_many_members
import com.metoly.metochat.feature.groups.impl.resources.groups_error_unknown
import com.metoly.metochat.feature.groups.impl.resources.groups_error_encryption_unavailable
import com.metoly.metochat.feature.groups.impl.resources.groups_error_verification_required
import com.metoly.metochat.feature.groups.impl.resources.groups_error_confirmation_unknown
import com.metoly.metochat.feature.groups.impl.resources.groups_error_awaiting_encryption
import com.metoly.metochat.feature.groups.impl.resources.groups_error_creation_pending
import com.metoly.metochat.feature.groups.impl.resources.groups_error_leave_pending
import com.metoly.metochat.feature.groups.impl.resources.groups_error_recipient_packages_unavailable
import com.metoly.metochat.core.model.friend.FriendError
import org.jetbrains.compose.resources.StringResource

internal fun GroupError.message(): StringResource = when (this) {
    GroupError.NotFound -> Res.string.groups_error_not_found
    GroupError.PermissionDenied -> Res.string.groups_error_permission
    GroupError.LastAdministrator -> Res.string.groups_error_last_admin
    GroupError.InvalidTitle -> Res.string.groups_error_invalid_title
    GroupError.InvalidPhoto -> Res.string.groups_error_invalid_photo
    GroupError.PhotoTooLarge -> Res.string.groups_error_photo_too_large
    GroupError.MembersMustBeFriends -> Res.string.groups_error_not_friends
    GroupError.MemberRequired -> Res.string.groups_error_member_required
    GroupError.TooManyMembers -> Res.string.groups_error_too_many_members
    GroupError.SessionExpired -> Res.string.groups_error_session
    GroupError.Network -> Res.string.groups_error_network
    is GroupError.CreationPending -> if (reason == GroupError.AwaitingEncryption)
        Res.string.groups_error_creation_pending else reason.message()
    GroupError.AwaitingEncryption -> Res.string.groups_error_awaiting_encryption
    GroupError.LeavePending -> Res.string.groups_error_leave_pending
    GroupError.RecipientPackagesUnavailable -> Res.string.groups_error_recipient_packages_unavailable
    GroupError.VerificationRequired -> Res.string.groups_error_verification_required
    GroupError.ConfirmationUnknown -> Res.string.groups_error_confirmation_unknown
    GroupError.EncryptionUnavailable -> Res.string.groups_error_encryption_unavailable
    GroupError.Unknown -> Res.string.groups_error_unknown
}

internal fun FriendError.groupsMessage(): StringResource = when (this) {
    FriendError.SessionExpired -> Res.string.groups_error_session
    FriendError.UserNotFound,
    FriendError.CannotAddYourself,
    FriendError.AlreadyFriends,
    FriendError.RequestAlreadySent,
    FriendError.RequestNotFound,
    FriendError.Blocked,
    FriendError.Network,
    FriendError.Unknown,
    -> Res.string.groups_error_friends
}

/** Why a group's notifications could not be changed. */
internal fun ConversationError.muteMessage(): StringResource = when (this) {
    ConversationError.SessionExpired -> Res.string.groups_error_session
    ConversationError.Network -> Res.string.groups_error_mute_network
    ConversationError.NotFriends, ConversationError.Blocked, ConversationError.Unknown,
    ConversationError.EncryptionUnavailable, ConversationError.EncryptionSetupPending -> Res.string.groups_error_mute_unknown
}
