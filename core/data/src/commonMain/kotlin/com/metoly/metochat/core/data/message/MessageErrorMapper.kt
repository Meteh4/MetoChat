@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.common.BlockedAction
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.logBlockedRefusal
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.network.media.StorageRejectedException

/**
 * The boundary every real failure passes through. ADR 0029 §3: the block reason is recorded here,
 * once, in a Kermit line — never handed to a UI surface as a distinguishable sentence.
 */
internal fun Throwable.toMessageError(): MessageError = when (this) {
    is MessagePreparationException -> error
    is DeliveryUnknownException -> MessageError.DeliveryUnknown
    is StorageRejectedException -> when (reason) {
        StorageRejectedException.Reason.TooLarge -> MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES)
        StorageRejectedException.Reason.UnsupportedType -> MessageError.UnsupportedFile
        StorageRejectedException.Reason.Unauthorized -> MessageError.SessionExpired
        StorageRejectedException.Reason.NotFound -> MessageError.Unknown
    }
    else -> toRemoteFailure().toMessageError()
}.also { error ->
    if (error == MessageError.Blocked) logBlockedRefusal(BlockedAction.Message)
}

/**
 * A pure `when` over the sealed [RemoteFailure]: no side effects, so tests can assert the typed
 * reason directly. The diagnostic log belongs to `Throwable.toMessageError()`, not here.
 */
internal fun RemoteFailure.toMessageError(): MessageError = when (this) {
    is RemoteFailure.Domain -> when {
        code == RemoteErrorCodes.CONVERSATION_NOT_FOUND ||
            code == RemoteErrorCodes.E2EE_CONVERSATION_NOT_FOUND -> MessageError.ConversationNotFound
        code == RemoteErrorCodes.MESSAGE_ACTION_NOT_ALLOWED -> MessageError.ActionNotAllowed
        code == RemoteErrorCodes.MESSAGE_NOT_FOUND -> MessageError.MessageNotFound
        // P06-010: the commit boundary refused an attachment. Typed rather than generic, because the
        // sender has an action: nothing was sent, and a held path needs a fresh reservation.
        code == RemoteErrorCodes.ATTACHMENT_NOT_COMMITTABLE -> MessageError.AttachmentNotReady
        code == RemoteErrorCodes.USER_BLOCKED -> MessageError.Blocked
        code == RemoteErrorCodes.MLS_MESSAGE_CONFLICT -> MessageError.ConfirmationUnknown
        // Every EM refusal belongs to the canonical MLS boundary. Do not turn a definitive
        // validation/epoch/membership answer into a fresh encryption attempt under this client id.
        code.startsWith("EM") -> MessageError.ConfirmationUnknown
        // The client validates messages before sending, and re-uploads missing files once
        // (MC009), so a rejection here is unexpected.
        else -> MessageError.Unknown
    }
    RemoteFailure.SessionExpired -> MessageError.SessionExpired
    RemoteFailure.Network -> MessageError.Network
    RemoteFailure.Unknown -> MessageError.Unknown
}

/** `true` when `send_message` reports a referenced file as missing from Storage (MC009). */
internal fun Throwable.isAttachmentMissing(): Boolean =
    (toRemoteFailure() as? RemoteFailure.Domain)?.code == RemoteErrorCodes.ATTACHMENT_MISSING
