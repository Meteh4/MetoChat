@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_error_action_not_allowed
import com.metoly.metochat.feature.chat.impl.resources.chat_error_blank
import com.metoly.metochat.feature.chat.impl.resources.chat_error_blocked
import com.metoly.metochat.feature.chat.impl.resources.chat_error_conversation_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_error_file_too_large
import com.metoly.metochat.feature.chat.impl.resources.chat_error_file_unreadable
import com.metoly.metochat.feature.chat.impl.resources.chat_error_invalid_location
import com.metoly.metochat.feature.chat.impl.resources.chat_error_invalid_poll
import com.metoly.metochat.feature.chat.impl.resources.chat_error_message_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_session_expired
import com.metoly.metochat.feature.chat.impl.resources.chat_error_storage_full
import com.metoly.metochat.feature.chat.impl.resources.chat_error_too_long
import com.metoly.metochat.feature.chat.impl.resources.chat_error_too_many_files
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unsupported_file
import com.metoly.metochat.feature.chat.impl.resources.chat_error_video_too_large_as_picked
import org.jetbrains.compose.resources.getString

/** User-facing text of a [MessageError]; shared by the chat screen and the location picker. */
internal suspend fun messageErrorText(error: MessageError): String = when (error) {
    MessageError.Blank -> getString(Res.string.chat_error_blank)
    is MessageError.TooLong -> getString(Res.string.chat_error_too_long, error.maxLength)
    is MessageError.TooManyFiles -> getString(Res.string.chat_error_too_many_files, error.maxCount)
    is MessageError.FileTooLarge -> getString(Res.string.chat_error_file_too_large, MediaFormatter.fileSize(error.maxBytes))
    is MessageError.VideoTooLargeAsPicked ->
        getString(Res.string.chat_error_video_too_large_as_picked, MediaFormatter.fileSize(error.maxBytes))
    MessageError.StorageFull -> getString(Res.string.chat_error_storage_full)
    MessageError.UnsupportedFile -> getString(Res.string.chat_error_unsupported_file)
    MessageError.FileUnreadable -> getString(Res.string.chat_error_file_unreadable)
    MessageError.InvalidLocation -> getString(Res.string.chat_error_invalid_location)
    MessageError.InvalidPoll -> getString(Res.string.chat_error_invalid_poll)
    MessageError.ConversationNotFound -> getString(Res.string.chat_error_conversation_not_found)
    MessageError.SessionExpired -> getString(Res.string.chat_error_session_expired)
    MessageError.Network -> getString(Res.string.chat_error_network)
    MessageError.ActionNotAllowed -> getString(Res.string.chat_error_action_not_allowed)
    MessageError.MessageNotFound -> getString(Res.string.chat_error_message_not_found)
    MessageError.Blocked -> getString(Res.string.chat_error_blocked)
    MessageError.Unknown -> getString(Res.string.chat_error_unknown)
}
