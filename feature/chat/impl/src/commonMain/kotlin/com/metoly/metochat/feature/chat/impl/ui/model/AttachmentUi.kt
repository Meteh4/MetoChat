@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.model.message.MessageDraft
import kotlinx.collections.immutable.ImmutableList
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

@Serializable
internal enum class AttachmentKind { Image, Video, Audio, Document }

/** The picker files came from, which decides how they are sent ([attachmentKindOf]). */
@Serializable
internal enum class AttachSource {
    /** The photo & video picker or the camera. */
    Media,

    /** The document picker: files are sent as documents, even photos. */
    Documents,

    /** The audio picker. */
    Audio,

    /** Files copied into a device-local sticker pack. */
    Sticker,

    /** A photo sent to the native on-device cutout flow and saved as a PNG sticker. */
    StickerPhoto,
}

/**
 * A picked file waiting above the composer until the user sends (or removes) it.
 *
 * @property file what is sent: the picked file, or the copy rendered with [edits].
 * @property original the photo as picked while [file] is a rendered copy, so edits can go on from
 *   where they were (the media editor, ADR 0024); `null` while [file] is the picked one.
 * @property edits what the rendered [file] shows, `null` when the photo is sent as picked.
 * @property videoEdits how a video is cut and muted when it is sent (ADR 0028); `null` when it
 *   goes out whole, with its sound.
 * @property quality how much a photo or video is reduced when it is sent.
 */
@Immutable
@Serializable
internal data class StagedAttachmentUi(
    val file: LocalFile,
    val kind: AttachmentKind,
    val original: LocalFile? = null,
    val edits: ImageEditsUi? = null,
    val videoEdits: VideoEditsUi? = null,
    val quality: MediaQuality = MediaQuality.Standard,
) {
    /** Something was done to the file in the media editor. */
    val isEdited: Boolean get() = edits != null || videoEdits != null

    /** Stable for as long as the file is staged, whatever is done to it: the picked file's uri. */
    val key: String get() = source.uri

    /** The photo as picked: what edits are made to and rendered from. */
    val source: LocalFile get() = original ?: file

    /** A photo or a video: what the media editor shows. */
    val isMedia: Boolean get() = kind == AttachmentKind.Image || kind == AttachmentKind.Video
}

/**
 * A voice recording in progress.
 *
 * @property levels recent input levels (0..1), oldest first, for the live meter.
 */
@Immutable
@Serializable
internal data class RecordingUi(val elapsedMillis: Long, val levels: ImmutableList<Float>)

/** How a file picked from [source] is sent. */
internal fun attachmentKindOf(file: LocalFile, source: AttachSource): AttachmentKind = when (source) {
    AttachSource.Media -> mediaKindOf(file)
    AttachSource.Documents -> AttachmentKind.Document
    AttachSource.Audio -> audioKindOf(file)
    AttachSource.Sticker, AttachSource.StickerPhoto -> mediaKindOf(file)
}

/**
 * A file from the audio picker is an audio file when its type or extension says so (pickers of
 * some platforms let other files through); anything else is sent as a document.
 */
internal fun audioKindOf(file: LocalFile): AttachmentKind {
    val type = file.mimeType?.substringBefore('/')?.lowercase()
    val extension = file.name.substringAfterLast('.', missingDelimiterValue = "").lowercase()
    return if (type == "audio" || extension in MessageLimits.AUDIO_FILE_EXTENSIONS) AttachmentKind.Audio else AttachmentKind.Document
}

/**
 * How a file from the photo & video picker is sent: by its type, or by its extension when the
 * platform reports none. Files from the document picker are always sent as documents.
 */
internal fun mediaKindOf(file: LocalFile): AttachmentKind {
    val type = file.mimeType?.substringBefore('/')?.lowercase()
    val extension = file.name.substringAfterLast('.', missingDelimiterValue = "").lowercase()
    return when (type) {
        "image" -> AttachmentKind.Image
        "video" -> AttachmentKind.Video
        null -> when (extension) {
            in IMAGE_EXTENSIONS -> AttachmentKind.Image
            in VIDEO_EXTENSIONS -> AttachmentKind.Video
            else -> AttachmentKind.Document
        }
        else -> AttachmentKind.Document
    }
}

/**
 * The messages that sending [attachments] with [text] creates, in sending order: all photos as
 * one message (an album when there are several), then every video, audio file and document as a
 * message of its own. [text] becomes the caption of the first message, or a text message without files.
 */
internal fun buildDrafts(attachments: List<StagedAttachmentUi>, text: String): List<MessageDraft> {
    val caption = text.trim().ifEmpty { null }
    if (attachments.isEmpty()) return if (caption == null) emptyList() else listOf(MessageDraft.Text(text))

    val drafts = ArrayList<MessageDraft>()
    val images = attachments.filter { it.kind == AttachmentKind.Image }
    if (images.isNotEmpty()) {
        drafts += MessageDraft.Images(
            files = images.map { it.file },
            caption = null,
            qualities = images
                .filter { it.quality != MediaQuality.Standard }
                .associate { it.file.uri to it.quality },
        )
    }
    attachments.forEach { attachment ->
        when (attachment.kind) {
            AttachmentKind.Image -> Unit
            AttachmentKind.Video -> drafts += MessageDraft.Video(
                file = attachment.file,
                caption = null,
                edits = (attachment.videoEdits ?: VideoEditsUi()).toVideoEdits(attachment.quality),
            )
            AttachmentKind.Audio -> drafts += MessageDraft.AudioFile(file = attachment.file, caption = null)
            AttachmentKind.Document -> drafts += MessageDraft.Document(file = attachment.file, caption = null)
        }
    }
    if (caption != null) drafts[0] = drafts[0].withCaption(caption)
    return drafts
}

private fun MessageDraft.withCaption(caption: String): MessageDraft = when (this) {
    is MessageDraft.Images -> copy(caption = caption)
    is MessageDraft.Video -> copy(caption = caption)
    is MessageDraft.AudioFile -> copy(caption = caption)
    is MessageDraft.Document -> copy(caption = caption)
    is MessageDraft.Text, is MessageDraft.VoiceNote, is MessageDraft.Location,
    is MessageDraft.UploadedSticker, is MessageDraft.BundledSticker, is MessageDraft.Poll,
    -> this
}

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp")
private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mov", "webm", "3gp", "mkv")
