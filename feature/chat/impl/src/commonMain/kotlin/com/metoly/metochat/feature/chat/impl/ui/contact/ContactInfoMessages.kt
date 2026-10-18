@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_blocked
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_copied
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_friend_removed
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_reported
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_request_sent
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_unblocked
import com.metoly.metochat.feature.chat.impl.resources.chat_error_blocked
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_session_expired
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_error_already_friends
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_error_not_friends
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_error_request_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_error_user_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_notifications_muted
import com.metoly.metochat.feature.chat.impl.resources.chat_notifications_unmuted
import org.jetbrains.compose.resources.getString

/** What the screen says about an effect, in a toast. Navigation effects have no text. */
internal suspend fun ContactInfoEffect.message(): String = when (this) {
    is ContactInfoEffect.CopyText -> getString(Res.string.chat_contact_toast_copied)
    is ContactInfoEffect.MuteChanged ->
        getString(if (isMuted) Res.string.chat_notifications_muted else Res.string.chat_notifications_unmuted)
    is ContactInfoEffect.Blocked ->
        getString(if (isBlocked) Res.string.chat_contact_toast_blocked else Res.string.chat_contact_toast_unblocked)
    ContactInfoEffect.FriendRequestSent -> getString(Res.string.chat_contact_toast_request_sent)
    ContactInfoEffect.FriendRemoved -> getString(Res.string.chat_contact_toast_friend_removed)
    ContactInfoEffect.Reported -> getString(Res.string.chat_contact_toast_reported)
    is ContactInfoEffect.ShowFriendError -> error.message()
    is ContactInfoEffect.ShowConversationError -> error.message()
    is ContactInfoEffect.OpenConversation, is ContactInfoEffect.SearchConversation, is ContactInfoEffect.ChatDeleted,
    -> ""
}

private suspend fun FriendError.message(): String = getString(
    when (this) {
        FriendError.UserNotFound -> Res.string.chat_contact_error_user_not_found
        FriendError.CannotAddYourself, FriendError.Unknown -> Res.string.chat_error_unknown
        FriendError.AlreadyFriends -> Res.string.chat_contact_error_already_friends
        FriendError.RequestAlreadySent -> Res.string.chat_contact_toast_request_sent
        FriendError.RequestNotFound -> Res.string.chat_contact_error_request_not_found
        FriendError.Blocked -> Res.string.chat_error_blocked
        FriendError.SessionExpired -> Res.string.chat_error_session_expired
        FriendError.Network -> Res.string.chat_error_network
    },
)

private suspend fun ConversationError.message(): String = getString(
    when (this) {
        ConversationError.NotFriends -> Res.string.chat_contact_error_not_friends
        ConversationError.Blocked -> Res.string.chat_error_blocked
        ConversationError.SessionExpired -> Res.string.chat_error_session_expired
        ConversationError.Network -> Res.string.chat_error_network
        ConversationError.Unknown -> Res.string.chat_error_unknown
    },
)
