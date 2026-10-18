@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.StickerIds

/** Rules for every [MessageDraft] (mirror `send_message` and the `chat-media` bucket). */
public object MessageDraftValidator {

    /** Trims texts; a blank caption or label is dropped, a long label is shortened. */
    public fun normalize(draft: MessageDraft): MessageDraft = when (draft) {
        is MessageDraft.Text -> draft.copy(text = MessageValidator.normalize(draft.text))
        is MessageDraft.Images -> draft.copy(caption = normalizeCaption(draft.caption))
        is MessageDraft.Video -> draft.copy(caption = normalizeCaption(draft.caption))
        is MessageDraft.Document -> draft.copy(caption = normalizeCaption(draft.caption))
        is MessageDraft.AudioFile -> draft.copy(caption = normalizeCaption(draft.caption))
        is MessageDraft.VoiceNote, is MessageDraft.UploadedSticker, is MessageDraft.BundledSticker -> draft
        is MessageDraft.Poll -> draft.copy(
            question = draft.question.trim(),
            options = draft.options.map { it.trim() },
        )
        is MessageDraft.Location -> draft.copy(
            label = draft.label?.trim()?.take(MessageLimits.MAX_LOCATION_LABEL_LENGTH)?.trim()?.ifEmpty { null },
        )
    }

    /** Validates an already [normalize]d draft. */
    public fun validate(draft: MessageDraft): MessageError? = when (draft) {
        is MessageDraft.Text -> MessageValidator.validate(draft.text)
        is MessageDraft.Images -> when {
            draft.files.isEmpty() -> MessageError.FileUnreadable
            draft.files.size > MessageLimits.MAX_IMAGES -> MessageError.TooManyFiles(MessageLimits.MAX_IMAGES)
            else -> validateCaption(draft.caption) ?: draft.files.firstNotNullOfOrNull { validateFile(it, IMAGE) }
        }
        // The picked video may be larger than a message's file: what is uploaded is the compressed
        // copy, checked against the file limit when the message is prepared (ADR 0028).
        is MessageDraft.Video -> validateCaption(draft.caption)
            ?: validateFile(draft.file, VIDEO, maxBytes = MessageLimits.MAX_VIDEO_SOURCE_BYTES)
            ?: validateVideoEdits(draft)
        is MessageDraft.Document -> validateCaption(draft.caption) ?: validateFile(draft.file, expectedType = null)
        is MessageDraft.AudioFile -> validateCaption(draft.caption) ?: validateAudioFile(draft.file)
        is MessageDraft.VoiceNote -> when {
            draft.recording.durationMillis < MessageLimits.MIN_VOICE_DURATION.inWholeMilliseconds -> MessageError.FileUnreadable
            else -> validateFile(draft.recording.file, AUDIO)
        }
        is MessageDraft.Location -> if (draft.point.isValid) null else MessageError.InvalidLocation
        // Library stickers are uploaded images; bundled sticker ids are checked server-side too.
        is MessageDraft.UploadedSticker -> validateFile(draft.file, IMAGE)
        is MessageDraft.BundledSticker -> if (StickerIds.isValid(draft.id)) null else MessageError.ActionNotAllowed
        is MessageDraft.Poll -> validatePoll(draft)
    }

    /** Mirrors `create_poll`: a question, 2..10 options, each non-blank and distinct. */
    private fun validatePoll(poll: MessageDraft.Poll): MessageError? {
        val options = poll.options
        return when {
            poll.question.isBlank() -> MessageError.InvalidPoll
            poll.question.length > MessageLimits.MAX_POLL_QUESTION_LENGTH -> MessageError.TooLong(MessageLimits.MAX_POLL_QUESTION_LENGTH)
            options.size !in MessageLimits.MIN_POLL_OPTIONS..MessageLimits.MAX_POLL_OPTIONS -> MessageError.InvalidPoll
            options.any { it.isBlank() } -> MessageError.InvalidPoll
            options.any { it.length > MessageLimits.MAX_POLL_OPTION_LENGTH } ->
                MessageError.TooLong(MessageLimits.MAX_POLL_OPTION_LENGTH)
            options.distinct().size != options.size -> MessageError.InvalidPoll
            else -> null
        }
    }

    private fun normalizeCaption(caption: String?): String? = caption?.let(MessageValidator::normalize)?.ifEmpty { null }

    private fun validateCaption(caption: String?): MessageError? = when {
        caption != null && caption.length > MessageLimits.MAX_CAPTION_LENGTH -> MessageError.TooLong(MessageLimits.MAX_CAPTION_LENGTH)
        else -> null
    }

    /** A trim must keep a playable part: a start before the end, at least [MessageLimits.MIN_VIDEO_DURATION]. */
    private fun validateVideoEdits(draft: MessageDraft.Video): MessageError? {
        val edits = draft.edits
        val end = edits.trimEndMillis
        return when {
            edits.trimStartMillis < 0L -> MessageError.FileUnreadable
            end != null && end - edits.trimStartMillis < MessageLimits.MIN_VIDEO_DURATION.inWholeMilliseconds ->
                MessageError.FileUnreadable
            else -> null
        }
    }

    /**
     * @param expectedType MIME primary type ("image"), or `null` for any file.
     * @param maxBytes the most the file may hold; the uploaded file's limit unless the file is
     *   reduced before it is uploaded.
     */
    private fun validateFile(
        file: LocalFile,
        expectedType: String?,
        maxBytes: Long = MessageLimits.MAX_FILE_BYTES,
    ): MessageError? {
        val mimeType = file.mimeType?.lowercase()
        return when {
            file.sizeBytes <= 0 -> MessageError.FileUnreadable
            file.sizeBytes > maxBytes -> MessageError.FileTooLarge(maxBytes)
            // Unknown types are accepted: the pickers already filter, and the server checks again.
            expectedType != null && mimeType != null && !mimeType.startsWith("$expectedType/") -> MessageError.UnsupportedFile
            else -> null
        }
    }

    /**
     * An audio file is recognized by its type or, as platforms report types inconsistently
     * (`application/ogg`, none at all), by its extension.
     */
    private fun validateAudioFile(file: LocalFile): MessageError? {
        val isAudioType = file.mimeType?.lowercase()?.startsWith("$AUDIO/") == true
        val extension = file.name.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        return when {
            !isAudioType && extension !in MessageLimits.AUDIO_FILE_EXTENSIONS -> MessageError.UnsupportedFile
            else -> validateFile(file, expectedType = null)
        }
    }

    private const val IMAGE = "image"
    private const val VIDEO = "video"
    private const val AUDIO = "audio"
}
