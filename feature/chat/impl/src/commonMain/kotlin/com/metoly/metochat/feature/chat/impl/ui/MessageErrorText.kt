@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_error_action_not_allowed
import com.metoly.metochat.feature.chat.impl.resources.chat_error_attachment_not_ready
import com.metoly.metochat.feature.chat.impl.resources.chat_error_blank
import com.metoly.metochat.feature.chat.impl.resources.chat_error_conversation_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_error_confirmation_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_error_delivery_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_error_decryption_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_error_encryption_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_error_history_before_device
import com.metoly.metochat.feature.chat.impl.resources.chat_error_verification_required
import com.metoly.metochat.feature.chat.impl.resources.chat_error_file_too_large
import com.metoly.metochat.feature.chat.impl.resources.chat_error_group_unresolved
import com.metoly.metochat.feature.chat.impl.resources.chat_error_file_unreadable
import com.metoly.metochat.feature.chat.impl.resources.chat_error_invalid_location
import com.metoly.metochat.feature.chat.impl.resources.chat_error_invalid_poll
import com.metoly.metochat.feature.chat.impl.resources.chat_error_key_unavailable
import com.metoly.metochat.feature.chat.impl.resources.chat_error_key_untrusted
import com.metoly.metochat.feature.chat.impl.resources.chat_error_key_changed_during_send
import com.metoly.metochat.feature.chat.impl.resources.chat_error_message_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_error_network
import com.metoly.metochat.feature.chat.impl.resources.chat_error_session_expired
import com.metoly.metochat.feature.chat.impl.resources.chat_error_too_long
import com.metoly.metochat.feature.chat.impl.resources.chat_error_too_many_files
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unknown
import com.metoly.metochat.feature.chat.impl.resources.chat_error_unsupported_file
import com.metoly.metochat.feature.chat.impl.resources.chat_error_video_too_large_as_picked
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

/**
 * The words behind a [MessageError], as a pure resource choice so the wording can be tested
 * without a resource reader.
 *
 * ADR 0029 §3: a block is a private fact. [MessageError.Blocked] deliberately shares the generic
 * `chat_error_unknown` with [MessageError.Unknown] — the sender sees the ordinary "Not sent" bubble
 * note and the same words as any other unexplained failure, while `core:data` records `Blocked` in
 * a Kermit log. A dedicated string for the block (however generic its wording) would be a
 * differential oracle, so there is none.
 */
internal fun MessageError.textResource(): StringResource = when (this) {
    MessageError.Blank -> Res.string.chat_error_blank
    is MessageError.TooLong -> Res.string.chat_error_too_long
    is MessageError.TooManyFiles -> Res.string.chat_error_too_many_files
    is MessageError.FileTooLarge -> Res.string.chat_error_file_too_large
    is MessageError.VideoTooLargeAsPicked -> Res.string.chat_error_video_too_large_as_picked
    MessageError.UnsupportedFile -> Res.string.chat_error_unsupported_file
    MessageError.FileUnreadable -> Res.string.chat_error_file_unreadable
    MessageError.AttachmentNotReady -> Res.string.chat_error_attachment_not_ready
    MessageError.InvalidLocation -> Res.string.chat_error_invalid_location
    MessageError.InvalidPoll -> Res.string.chat_error_invalid_poll
    MessageError.ConversationNotFound -> Res.string.chat_error_conversation_not_found
    MessageError.SessionExpired -> Res.string.chat_error_session_expired
    MessageError.Network -> Res.string.chat_error_network
    MessageError.ActionNotAllowed -> Res.string.chat_error_action_not_allowed
    MessageError.MessageNotFound -> Res.string.chat_error_message_not_found
    MessageError.Blocked, MessageError.Unknown -> Res.string.chat_error_unknown
    MessageError.EncryptionFailed -> Res.string.chat_error_encryption_failed
    MessageError.GroupUnresolved -> Res.string.chat_error_group_unresolved
    MessageError.VerificationRequired -> Res.string.chat_error_verification_required
    MessageError.ConfirmationUnknown -> Res.string.chat_error_confirmation_unknown
    MessageError.DeliveryUnknown -> Res.string.chat_error_delivery_unknown
    MessageError.KeyChangedDuringSend -> Res.string.chat_error_key_changed_during_send
    MessageError.DecryptionFailed -> Res.string.chat_error_decryption_failed
    MessageError.HistoryBeforeThisDevice -> Res.string.chat_error_history_before_device
    MessageError.KeyUnavailable -> Res.string.chat_error_key_unavailable
    MessageError.KeyUntrusted -> Res.string.chat_error_key_untrusted
}

/**
 * User-facing text of a [MessageError]; shared by the chat screen and the location picker.
 * Exhaustive on purpose: a new error carrying format arguments cannot silently fall into a
 * no-argument [getString] call (the compiler forces a branch here and in [textResource]).
 */
internal suspend fun messageErrorText(error: MessageError): String = when (error) {
    is MessageError.TooLong -> getString(error.textResource(), error.maxLength)
    is MessageError.TooManyFiles -> getString(error.textResource(), error.maxCount)
    is MessageError.FileTooLarge -> getString(error.textResource(), MediaFormatter.fileSize(error.maxBytes))
    is MessageError.VideoTooLargeAsPicked ->
        getString(error.textResource(), MediaFormatter.fileSize(error.maxBytes))
    MessageError.Blank,
    MessageError.UnsupportedFile,
    MessageError.FileUnreadable,
    MessageError.AttachmentNotReady,
    MessageError.InvalidLocation,
    MessageError.InvalidPoll,
    MessageError.ConversationNotFound,
    MessageError.SessionExpired,
    MessageError.Network,
    MessageError.ActionNotAllowed,
    MessageError.MessageNotFound,
    MessageError.Blocked,
    MessageError.Unknown,
    MessageError.EncryptionFailed,
    MessageError.GroupUnresolved,
    MessageError.VerificationRequired,
    MessageError.ConfirmationUnknown,
    MessageError.DeliveryUnknown,
    MessageError.KeyChangedDuringSend,
    MessageError.DecryptionFailed,
    MessageError.HistoryBeforeThisDevice,
    MessageError.KeyUnavailable,
    MessageError.KeyUntrusted,
    -> getString(error.textResource())
}
