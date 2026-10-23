@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.model.media.RecordedAudio
import com.metoly.metochat.core.model.media.VideoEdits
import com.metoly.metochat.core.model.user.UserId
import kotlinx.serialization.Serializable

/**
 * A message the user wants to send, as composed on the device. The data layer turns it into
 * [MessageContent] (compressing photos, reading video details, uploading files).
 */
@Serializable
public sealed interface MessageDraft {

    /**
     * A text message.
     *
     * @property mentions the group members the text calls by name, in the order they are mentioned
     *   (ADR 0040); empty in a direct chat, with attachments, and when the text names nobody.
     * @property suppressLinkPreview `true` when the sender dismissed the link preview above the
     *   composer so the server leaves `link_preview` empty for this message (ADR 0045).
     * @property linkPreview optional preview already unfurled by the server while composing, used
     *   only for optimistic local rendering until the server copy arrives (never trusted by SQL).
     */
    @Serializable
    public data class Text(
        val text: String,
        val mentions: List<UserId> = emptyList(),
        val suppressLinkPreview: Boolean = false,
        val linkPreview: LinkPreview? = null,
    ) : MessageDraft

    /**
     * One photo becomes an [MessageContent.Image], 2..10 photos an [MessageContent.MultiImage].
     *
     * @property qualities how much each photo is reduced, by [LocalFile.uri]; a photo that is not
     *   listed is sent in [MediaQuality.Standard].
     */
    @Serializable
    public data class Images(
        val files: List<LocalFile>,
        val caption: String? = null,
        val qualities: Map<String, MediaQuality> = emptyMap(),
    ) : MessageDraft {

        public fun qualityOf(file: LocalFile): MediaQuality = qualities[file.uri] ?: MediaQuality.Standard
    }

    /**
     * One video, sent with [edits] applied (trimmed, muted, reduced — ADR 0028) on the platforms
     * that can, as picked elsewhere.
     */
    @Serializable
    public data class Video(
        val file: LocalFile,
        val caption: String? = null,
        val edits: VideoEdits = VideoEdits.None,
    ) : MessageDraft

    @Serializable
    public data class Document(val file: LocalFile, val caption: String? = null) : MessageDraft

    /** A picked audio file (not a voice note): sent with its name, played in the chat. */
    @Serializable
    public data class AudioFile(val file: LocalFile, val caption: String? = null) : MessageDraft

    /** A sticker selected from the device-local sticker library: one image, sent without a caption. */
    @Serializable
    public data class UploadedSticker(val file: LocalFile) : MessageDraft

    /** One of the stickers bundled with the app, sent by its id. */
    @Serializable
    public data class BundledSticker(val id: String) : MessageDraft

    /** A poll composed by the user: 2..10 distinct options, one answer or several ([multiple]). */
    @Serializable
    public data class Poll(val question: String, val options: List<String>, val multiple: Boolean) : MessageDraft

    @Serializable
    public data class VoiceNote(val recording: RecordedAudio) : MessageDraft

    @Serializable
    public data class Location(val point: GeoPoint, val label: String? = null) : MessageDraft
}
