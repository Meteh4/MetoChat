package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.RecordedAudio
import kotlinx.serialization.Serializable

/**
 * A message the user wants to send, as composed on the device. The data layer turns it into
 * [MessageContent] (compressing photos, reading video details, uploading files).
 */
@Serializable
public sealed interface MessageDraft {

    @Serializable
    public data class Text(val text: String) : MessageDraft

    /** One photo becomes an [MessageContent.Image], 2..10 photos an [MessageContent.MultiImage]. */
    @Serializable
    public data class Images(val files: List<LocalFile>, val caption: String? = null) : MessageDraft

    @Serializable
    public data class Video(val file: LocalFile, val caption: String? = null) : MessageDraft

    @Serializable
    public data class Document(val file: LocalFile, val caption: String? = null) : MessageDraft

    /** A picked audio file (not a voice note): sent with its name, played in the chat. */
    @Serializable
    public data class AudioFile(val file: LocalFile, val caption: String? = null) : MessageDraft

    /** A sticker picked from the device: one image, sent without a caption. */
    @Serializable
    public data class UploadedSticker(val file: LocalFile) : MessageDraft

    /** One of the stickers bundled with the app, sent by its id. */
    @Serializable
    public data class BundledSticker(val id: String) : MessageDraft

    /** A GIPHY sticker sent by provider id only; rendition URLs are never persisted. */
    @Serializable
    public data class GiphySticker(val id: String) : MessageDraft

    /** A poll composed by the user: 2..10 distinct options, one answer or several ([multiple]). */
    @Serializable
    public data class Poll(val question: String, val options: List<String>, val multiple: Boolean) : MessageDraft

    @Serializable
    public data class VoiceNote(val recording: RecordedAudio) : MessageDraft

    @Serializable
    public data class Location(val point: GeoPoint, val label: String? = null) : MessageDraft
}
