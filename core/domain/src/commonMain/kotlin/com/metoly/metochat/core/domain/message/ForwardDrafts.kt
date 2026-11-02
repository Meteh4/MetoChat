@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.map
import com.metoly.metochat.core.domain.media.usecase.DownloadMediaUseCase
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.MlsMediaPath
import com.metoly.metochat.core.model.media.RecordedAudio
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.AudioFileAttachment
import com.metoly.metochat.core.model.message.DocumentAttachment
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.VideoAttachment

/**
 * What forwarding [content] means (ADR 0005 §8): `null` when the message carries no file, so the
 * server copies its stored row in one round trip, and a draft when it carries one, so the file is
 * read from Storage and sent again through the ordinary send path. The target conversation then
 * holds its own copy in its own folder, which keeps one attachment row per file and every Storage
 * rule, and queues the forward with every other send while the device is offline (R-OFF-5).
 *
 * The draft keeps what the recipient sees: the caption, an album's photos in their order, a voice
 * note's length and waveform, the name a document or an audio file was sent with. What it does not
 * keep is what the copy makes again on its own: a video's poster frame is read from the copy, and
 * the copy is the video as it was sent, untrimmed.
 *
 * A tombstone, a membership event and a kind this app version does not know are answered with
 * `null` too; they never reach here, because [MessageActionPolicy.canForward] refuses them first.
 */
internal suspend fun forwardDraftOf(
    content: MessageContent,
    downloadMedia: DownloadMediaUseCase,
): AppResult<MessageDraft?, MessageError> = when (content) {
    is MessageContent.Text,
    is MessageContent.Location,
    is MessageContent.Poll,
    is MessageContent.System,
    is MessageContent.Reaction,
    is MessageContent.Edit,
    is MessageContent.Retraction,
    is MessageContent.PollVote,
    MessageContent.Deleted,
    MessageContent.Unsupported,
    -> AppResult.Success(null)

    // Only decrypted content can be forwarded: the forward RPC copies the plaintext body.
    is MessageContent.Encrypted -> AppResult.Failure(MessageError.EncryptionFailed)

    is MessageContent.Sticker -> when (val art = content.art) {
        // A bundled sticker is an id, so the server copies it like text.
        is StickerArt.Bundled -> AppResult.Success(null)
        is StickerArt.Uploaded -> art.image.localCopy(downloadMedia).map { MessageDraft.UploadedSticker(it) }
    }

    is MessageContent.Image -> content.image.localCopy(downloadMedia).map { MessageDraft.Images(listOf(it), content.caption) }

    is MessageContent.MultiImage -> content.images.localCopies(downloadMedia).map { MessageDraft.Images(it, content.caption) }

    is MessageContent.Video -> content.video.localCopy(downloadMedia).map { MessageDraft.Video(it, content.caption) }

    is MessageContent.Audio -> content.audio.localCopy(downloadMedia).map { audio ->
        MessageDraft.VoiceNote(RecordedAudio(audio, content.audio.durationMillis, content.audio.waveform))
    }

    is MessageContent.AudioFile -> content.audio.localCopy(downloadMedia).map { MessageDraft.AudioFile(it, content.caption) }

    is MessageContent.Document -> content.document.localCopy(downloadMedia).map { MessageDraft.Document(it, content.caption) }
}

/**
 * The draft that sends [content] again from this device — what a forward becomes when the server
 * cannot copy the stored row, which is every message of an end-to-end encrypted conversation: the
 * row holds ciphertext, so the copy is made here from the plaintext this device can read and goes
 * out through the ordinary send path, sealed again for whichever conversation it lands in
 * (ADR 0048 §2.3).
 *
 * A kind that cannot be sent again — a poll (its votes live on the server), a tombstone, a
 * membership event, or a row that has not been decrypted — fails instead of being forwarded as
 * something else.
 */
internal suspend fun resentDraftOf(
    content: MessageContent,
    downloadMedia: DownloadMediaUseCase,
): AppResult<MessageDraft, MessageError> = when (content) {
    is MessageContent.Text -> AppResult.Success(MessageDraft.Text(content.body))

    is MessageContent.Location -> AppResult.Success(MessageDraft.Location(content.point, content.label))

    is MessageContent.Sticker -> when (val art = content.art) {
        is StickerArt.Bundled -> AppResult.Success(MessageDraft.BundledSticker(art.id))
        is StickerArt.Uploaded -> art.image.localCopy(downloadMedia).map { MessageDraft.UploadedSticker(it) }
    }

    is MessageContent.Image -> content.image.localCopy(downloadMedia).map { MessageDraft.Images(listOf(it), content.caption) }

    is MessageContent.MultiImage -> content.images.localCopies(downloadMedia).map { MessageDraft.Images(it, content.caption) }

    is MessageContent.Video -> content.video.localCopy(downloadMedia).map { MessageDraft.Video(it, content.caption) }

    is MessageContent.Audio -> content.audio.localCopy(downloadMedia).map { audio ->
        MessageDraft.VoiceNote(RecordedAudio(audio, content.audio.durationMillis, content.audio.waveform))
    }

    is MessageContent.AudioFile -> content.audio.localCopy(downloadMedia).map { MessageDraft.AudioFile(it, content.caption) }

    is MessageContent.Document -> content.document.localCopy(downloadMedia).map { MessageDraft.Document(it, content.caption) }

    // Nothing to send again: an undecrypted row, a poll whose votes the server counts, a tombstone.
    is MessageContent.Encrypted -> AppResult.Failure(MessageError.EncryptionFailed)
    is MessageContent.Poll,
    is MessageContent.System,
    is MessageContent.Reaction,
    is MessageContent.Edit,
    is MessageContent.Retraction,
    is MessageContent.PollVote,
    MessageContent.Deleted,
    MessageContent.Unsupported,
    -> AppResult.Failure(MessageError.ActionNotAllowed)
}

private suspend fun ImageAttachment.localCopy(downloadMedia: DownloadMediaUseCase): AppResult<LocalFile, MessageError> =
    source.localCopy(downloadMedia, MediaFileKind.Image, mimeType, sizeBytes, sentName = null)

private suspend fun VideoAttachment.localCopy(downloadMedia: DownloadMediaUseCase): AppResult<LocalFile, MessageError> =
    source.localCopy(downloadMedia, MediaFileKind.Video, mimeType, sizeBytes, sentName = null)

private suspend fun AudioAttachment.localCopy(downloadMedia: DownloadMediaUseCase): AppResult<LocalFile, MessageError> =
    source.localCopy(downloadMedia, MediaFileKind.Audio, mimeType, sizeBytes, sentName = null)

private suspend fun AudioFileAttachment.localCopy(downloadMedia: DownloadMediaUseCase): AppResult<LocalFile, MessageError> =
    source.localCopy(downloadMedia, MediaFileKind.Audio, mimeType, sizeBytes, sentName = fileName)

private suspend fun DocumentAttachment.localCopy(downloadMedia: DownloadMediaUseCase): AppResult<LocalFile, MessageError> =
    source.localCopy(downloadMedia, MediaFileKind.Document, mimeType, sizeBytes, sentName = fileName)

/** An album is one message: a photo that cannot be read fails the whole forward, not part of it. */
private suspend fun List<ImageAttachment>.localCopies(downloadMedia: DownloadMediaUseCase): AppResult<List<LocalFile>, MessageError> {
    val copies = mutableListOf<LocalFile>()
    for (image in this) {
        when (val copy = image.localCopy(downloadMedia)) {
            is AppResult.Success -> copies += copy.data
            is AppResult.Failure -> return copy
        }
    }
    return AppResult.Success(copies)
}

/**
 * The file of a forwarded attachment on this device: a file the device already holds is returned as
 * it is, one that is only in Storage is downloaded first (ADR 0014 keeps it, so forwarding a file
 * the user just watched costs nothing).
 *
 * [sentName] is the name the file was sent with and keeps; without one the copy is named after the
 * last segment of its path. An MLS object's opaque `.bin` suffix is replaced by the authenticated
 * file extension sealed inside the source message (never by an untrusted Storage filename).
 */
private suspend fun MediaSource.localCopy(
    downloadMedia: DownloadMediaUseCase,
    kind: MediaFileKind,
    mimeType: String?,
    sizeBytes: Long?,
    sentName: String?,
): AppResult<LocalFile, MessageError> {
    // A stored file always knows its size — the server takes it from Storage. Without one there is
    // nothing to send: the draft would be refused for the same reason.
    if (sizeBytes == null) return AppResult.Failure(MessageError.FileUnreadable)
    val name = sentName?.takeIf(String::isNotBlank) ?: copyName()
    return when (val local = downloadMedia(this, name, kind, mimeType, sizeBytes)) {
        is AppResult.Success -> AppResult.Success(LocalFile(local.data, name, sizeBytes, mimeType))
        is AppResult.Failure -> AppResult.Failure(local.error.toForwardError())
    }
}

private fun MediaSource.copyName(): String = when (this) {
    is MediaSource.Remote -> {
        val objectName = path.substringAfterLast('/')
        // MLS Storage objects have an opaque .bin suffix. Only the authenticated inner content
        // knows the actual type; preserve that sealed extension when preparing the target copy,
        // especially for playable video/audio and auto-rendered photos/stickers.
        if (path.startsWith(MlsMediaPath.PREFIX) && fileExtension != null) {
            "${objectName.substringBeforeLast('.')}.$fileExtension"
        } else objectName
    }
    is MediaSource.Local -> uri.substringAfterLast('/')
}.ifBlank { "file" }

private fun MediaError.toForwardError(): MessageError = when (this) {
    MediaError.Network -> MessageError.Network
    MediaError.SessionExpired -> MessageError.SessionExpired
    // The source bytes are gone or cannot be read, so there is nothing to copy.
    MediaError.NotFound, MediaError.Unknown -> MessageError.FileUnreadable
}
