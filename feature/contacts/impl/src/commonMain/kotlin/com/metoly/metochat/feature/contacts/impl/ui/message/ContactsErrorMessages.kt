@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.message

import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.contacts_error_already_friends
import com.metoly.metochat.feature.contacts.impl.resources.contacts_error_cannot_add_yourself
import com.metoly.metochat.feature.contacts.impl.resources.contacts_error_network
import com.metoly.metochat.feature.contacts.impl.resources.contacts_error_request_already_sent
import com.metoly.metochat.feature.contacts.impl.resources.contacts_error_request_not_found
import com.metoly.metochat.feature.contacts.impl.resources.contacts_error_session_expired
import com.metoly.metochat.feature.contacts.impl.resources.contacts_error_unknown
import com.metoly.metochat.feature.contacts.impl.resources.contacts_error_user_not_found
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_error_not_friends
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_error_encryption_unavailable
import com.metoly.metochat.feature.contacts.impl.resources.create_chat_error_encryption_pending
import org.jetbrains.compose.resources.StringResource

internal fun FriendError.message(): StringResource = when (this) {
    FriendError.UserNotFound -> Res.string.contacts_error_user_not_found
    FriendError.CannotAddYourself -> Res.string.contacts_error_cannot_add_yourself
    FriendError.AlreadyFriends -> Res.string.contacts_error_already_friends
    FriendError.RequestAlreadySent -> Res.string.contacts_error_request_already_sent
    FriendError.RequestNotFound -> Res.string.contacts_error_request_not_found
    FriendError.SessionExpired -> Res.string.contacts_error_session_expired
    FriendError.Network -> Res.string.contacts_error_network
    // A block is private (ADR 0029 §3): it reads exactly like an unexplained failure.
    FriendError.Blocked, FriendError.Unknown -> Res.string.contacts_error_unknown
}

internal fun ConversationError.message(): StringResource = when (this) {
    ConversationError.NotFriends -> Res.string.create_chat_error_not_friends
    ConversationError.SessionExpired -> Res.string.contacts_error_session_expired
    ConversationError.Network -> Res.string.contacts_error_network
    ConversationError.EncryptionUnavailable -> Res.string.create_chat_error_encryption_unavailable
    ConversationError.EncryptionSetupPending -> Res.string.create_chat_error_encryption_pending
    ConversationError.Blocked, ConversationError.Unknown -> Res.string.contacts_error_unknown
}
