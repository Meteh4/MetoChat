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

    /** Legacy wire name: secure send is unavailable. In MLS this means the local signed tree,
     * active relay roster/epoch or pending transition is not ready; it does NOT ask for a code. */
    @Serializable
    public data object VerificationRequired : MessageError

    /** The native MLS hide committed locally, but account-backup erasure has not been confirmed.
     * The protected hide flag survives restart so remote erasure can be retried; this is NOT a
     * failed local delete or a send error. */
    @Serializable
    public data object ArchiveErasurePending : MessageError

    /**
     * A prior attempt might have succeeded but its ciphertext was lost, or the server returned a
     * row that does not match the attempted send. Never retry this client id.
     */
    @Serializable
    public data object ConfirmationUnknown : MessageError

    /** E2EE: a prior attempt under this client id used a different identity/recipient key. */
    @Serializable
    public data object KeyChangedDuringSend : MessageError

    /** E2EE: the content could not be encrypted, so nothing was sent (never send plaintext). */
    @Serializable
    public data object EncryptionFailed : MessageError

    /** E2EE: the ciphertext could not be decrypted (corrupt, wrong key, or missing session). */
    @Serializable
    public data object DecryptionFailed : MessageError

    /** E2EE: the sender's device key is not trusted (unverified device). */
    @Serializable
    public data object KeyUntrusted : MessageError
}
