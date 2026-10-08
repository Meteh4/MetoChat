package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.message.MessageError
import io.github.jan.supabase.storage.StorageRestException

private const val HTTP_PAYLOAD_TOO_LARGE = 413
private const val HTTP_UNSUPPORTED_MEDIA_TYPE = 415

internal fun Throwable.toMessageError(): MessageError = when {
    this is MessagePreparationException -> error
    this is StorageRestException && isTooLarge() -> MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES)
    this is StorageRestException && isUnsupportedType() -> MessageError.UnsupportedFile
    else -> when (val failure = toRemoteFailure()) {
        is RemoteFailure.Domain -> when (failure.code) {
            RemoteErrorCodes.CONVERSATION_NOT_FOUND -> MessageError.ConversationNotFound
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

private fun StorageRestException.isTooLarge(): Boolean =
    statusCode == HTTP_PAYLOAD_TOO_LARGE || code.equals("EntityTooLarge", ignoreCase = true)

private fun StorageRestException.isUnsupportedType(): Boolean =
    statusCode == HTTP_UNSUPPORTED_MEDIA_TYPE ||
        code.equals("InvalidMimeType", ignoreCase = true) ||
        code.equals("invalid_mime_type", ignoreCase = true)
