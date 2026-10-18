@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.network.media.StorageRejectedException

internal fun Throwable.toMessageError(): MessageError = when {
    this is MessagePreparationException -> error
    this is StorageRejectedException -> when (reason) {
        StorageRejectedException.Reason.TooLarge -> MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES)
        StorageRejectedException.Reason.UnsupportedType -> MessageError.UnsupportedFile
        StorageRejectedException.Reason.Unauthorized -> MessageError.SessionExpired
        StorageRejectedException.Reason.NotFound -> MessageError.Unknown
    }
    else -> when (val failure = toRemoteFailure()) {
        is RemoteFailure.Domain -> when (failure.code) {
            RemoteErrorCodes.CONVERSATION_NOT_FOUND -> MessageError.ConversationNotFound
            RemoteErrorCodes.MESSAGE_ACTION_NOT_ALLOWED -> MessageError.ActionNotAllowed
            RemoteErrorCodes.MESSAGE_NOT_FOUND -> MessageError.MessageNotFound
            RemoteErrorCodes.USER_BLOCKED -> MessageError.Blocked
            // The client validates messages before sending, and re-uploads missing files once
            // (MC009), so a rejection here is unexpected.
            else -> MessageError.Unknown
        }
        RemoteFailure.SessionExpired -> MessageError.SessionExpired
        RemoteFailure.Network -> MessageError.Network
        RemoteFailure.Unknown -> MessageError.Unknown
    }
}

/** `true` when `send_message` reports a referenced file as missing from Storage (MC009). */
internal fun Throwable.isAttachmentMissing(): Boolean =
    (toRemoteFailure() as? RemoteFailure.Domain)?.code == RemoteErrorCodes.ATTACHMENT_MISSING
