@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_error_already_friends
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_error_not_friends
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_error_request_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_error_user_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_blocked
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_copied
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_friend_removed
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_reported
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_request_sent
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_toast_unblocked
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_session_expired
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_notifications_muted
import com.metoly.metochat.feature.chat.impl.resources.chat_notifications_unmuted
import org.jetbrains.compose.resources.StringResource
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
    is ContactInfoEffect.ShowFriendError -> getString(error.friendErrorResource())
    is ContactInfoEffect.ShowConversationError -> getString(error.conversationErrorResource())
    is ContactInfoEffect.OpenConversation, is ContactInfoEffect.SearchConversation, is ContactInfoEffect.ChatDeleted,
    -> ""
}

/**
 * Pure wording choices, so the privacy rule can be asserted without a resource reader.
 * ADR 0029 §3: a block is private — [FriendError.Blocked] and [ConversationError.Blocked] share
 * the ordinary `chat_error_unknown` with `Unknown` on every surface of this screen.
 */
internal fun FriendError.friendErrorResource(): StringResource = when (this) {
    FriendError.UserNotFound -> Res.string.chat_contact_error_user_not_found
    FriendError.CannotAddYourself, FriendError.Blocked, FriendError.Unknown -> Res.string.chat_error_unknown
    FriendError.AlreadyFriends -> Res.string.chat_contact_error_already_friends
    FriendError.RequestAlreadySent -> Res.string.chat_contact_toast_request_sent
    FriendError.RequestNotFound -> Res.string.chat_contact_error_request_not_found
    FriendError.SessionExpired -> Res.string.chat_error_session_expired
    FriendError.Network -> Res.string.chat_error_network
}

internal fun ConversationError.conversationErrorResource(): StringResource = when (this) {
    ConversationError.NotFriends -> Res.string.chat_contact_error_not_friends
    ConversationError.SessionExpired -> Res.string.chat_error_session_expired
    ConversationError.Network -> Res.string.chat_error_network
    ConversationError.Blocked, ConversationError.Unknown,
    ConversationError.EncryptionUnavailable, ConversationError.EncryptionSetupPending -> Res.string.chat_error_unknown
}
