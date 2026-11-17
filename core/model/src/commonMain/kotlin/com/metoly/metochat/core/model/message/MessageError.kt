@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import kotlinx.serialization.Serializable

/** Errors of messaging. Infrastructure exceptions are mapped to these in `core:data`. */
@Serializable
public sealed interface MessageError {

    /** The text is empty or only whitespace. */
    @Serializable
    public data object Blank : MessageError

    /** The text (or caption) is longer than the allowed maximum. */
    @Serializable
    public data class TooLong(val maxLength: Int) : MessageError

    /** More files than one message can carry (e.g. more than 10 photos). */
    @Serializable
    public data class TooManyFiles(val maxCount: Int) : MessageError

    /** A file is bigger than the upload limit. */
    @Serializable
    public data class FileTooLarge(val maxBytes: Long) : MessageError

    /**
     * A video is bigger than the upload limit and this device cannot reduce videos before sending
     * them (ADR 0044): the sender picks a smaller video or sends it from a device that can.
     */
    @Serializable
    public data class VideoTooLargeAsPicked(val maxBytes: Long) : MessageError

    /** A file has the wrong type for the message (e.g. a PDF picked as a photo). */
    @Serializable
    public data object UnsupportedFile : MessageError

    /** A file could not be read (deleted meanwhile, no access, or corrupt). */
    @Serializable
    public data object FileUnreadable : MessageError

    /**
     * The attachment could not be committed (P06-010, `MC032`): the object is not registered, is
     * already on a deletion path, was never confirmed as uploaded, or its reference is gone.
     *
     * Nothing was sent. Retrying is right for the confirmation cases; for a **held or deleted**
     * object the upload must reserve a **new path**, because the old one will never be usable again
     * (P06-011's idempotency key is what keeps the retry on one canonical attachment).
     */
    @Serializable
    public data object AttachmentNotReady : MessageError

    /** A location outside the valid coordinate range. */
    @Serializable
    public data object InvalidLocation : MessageError
    /** A poll without a usable question or options (blank, too few or too many, or a duplicate option). */
    @Serializable
    public data object InvalidPoll : MessageError

    /** The conversation does not exist or the user is not a participant (anymore). */
    @Serializable
    public data object ConversationNotFound : MessageError

    /**
     * The action is not possible for this message (any more): not the user's own message, the
     * time to edit or delete it for everyone has passed, or it was deleted meanwhile.
     */
    @Serializable
    public data object ActionNotAllowed : MessageError

    /** The message does not exist (any more) in a conversation of the user. */
    @Serializable
    public data object MessageNotFound : MessageError

    /**
     * The message was refused: one of the two users has blocked the other (ADR 0029 §3).
     * The type also drives the outbox failure state and retry policy, but its **reason** is private:
     * the UI reports this with the same generic failure text as [Unknown] and `core:data` records
     * `Blocked` in a Kermit log. Never render a block-specific string from this value.
     */
    @Serializable
    public data object Blocked : MessageError

    @Serializable
    public data object SessionExpired : MessageError

    @Serializable
    public data object Network : MessageError

    @Serializable
    public data object Unknown : MessageError

    /** E2EE: no usable pin, a changed key, or an explicitly rejected safety number blocks sending. */
    @Serializable
    public data object VerificationRequired : MessageError

    /**
     * A prior attempt might have succeeded but its ciphertext was lost, or the server returned a
     * row that does not match the attempted send. Never retry this client id.
     */
    @Serializable
    public data object ConfirmationUnknown : MessageError

    /**
     * The MLS transport timed out or its server response was lost. The original canonical envelope
     * remains in the protected outbox; a retry must query exact server confirmation before sending
     * those same bytes again.
     */
    @Serializable
    public data object DeliveryUnknown : MessageError

    /** E2EE: a prior attempt under this client id used a different identity/recipient key. */
    @Serializable
    public data object KeyChangedDuringSend : MessageError

    /** E2EE: the content could not be encrypted, so nothing was sent (never send plaintext). */
    @Serializable
    public data object EncryptionFailed : MessageError

    /**
     * MLS: the conversation's group could not be resolved safely, so no ciphertext was made and
     * nothing was sent (P03-048). The message stays pending in the protected outbox with this reason.
     *
     * The refusal is deliberately not a downgrade invitation: an MLS-bound row is never re-sent through
     * the legacy group cipher, because the canonical client id already belongs to one group epoch, and
     * never as plaintext. Resolving the group (directory, leaf set, epoch) is what unblocks a retry.
     */
    @Serializable
    public data object GroupUnresolved : MessageError

    /** E2EE: participant details, a usable peer pin, or the local identity are unavailable. */
    @Serializable
    public data object KeyUnavailable : MessageError

    /** E2EE: the ciphertext could not be decrypted (corrupt or sealed for another device). */
    @Serializable
    public data object DecryptionFailed : MessageError

    /**
     * MLS: this row belongs to a group epoch that predates this device's join (P03-047). The ciphertext
     * stays sealed and stays in the timeline — it is not a version problem, and no retry, re-send, or
     * re-encryption makes it this device's to read. Reaching history is the separate recovery decision
     * of P08 (ADR 0079), never a side effect of adding a leaf.
     */
    @Serializable
    public data object HistoryBeforeThisDevice : MessageError

    /** E2EE: the sender's key or claimed role conflicts with locally trusted chat state. */
    @Serializable
    public data object KeyUntrusted : MessageError
}
