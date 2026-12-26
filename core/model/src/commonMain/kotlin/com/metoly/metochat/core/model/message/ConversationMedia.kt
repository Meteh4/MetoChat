@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * The photos, videos, voice messages and audio files of one conversation, as the media viewer
 * pages through them: the media messages of a [MessageTimeline], one item per file.
 *
 * @property viewerId the signed-in user (tells own messages apart).
 * @property items newest first. The files of an album run from its last to its first, so walking
 * towards older items walks back through the album too.
 * @property hasOlderMessages older messages (possibly holding media) can still be loaded.
 * @property isLoaded false until the newest messages have been fetched once.
 */
@Serializable
public data class ConversationMedia(
    val viewerId: UserId,
    val items: List<ConversationMediaItem> = emptyList(),
    val hasOlderMessages: Boolean = false,
    val isLoaded: Boolean = false,
)

/**
 * One file of a media message.
 *
 * @property clientId the message's client id: it identifies the message both while it is being
 * sent and once it is stored, so an item keeps its identity when its message is confirmed.
 * @property position index of the file within its message.
 * @property fileCount number of files of the message (albums have several).
 * @property sentAt when the message was sent (for an unconfirmed message: when it was written).
 * @property message the stored message; `null` while it is still being sent (it cannot be replied
 * to or deleted yet).
 */
@Serializable
public data class ConversationMediaItem(
    val clientId: ClientMessageId,
    val position: Int,
    val fileCount: Int,
    val file: MediaFile,
    val senderId: UserId,
    @Serializable(with = InstantIso8601Serializer::class)
    val sentAt: Instant,
    val message: Message? = null,
)

/** A file the media viewer shows. */
@Serializable
public sealed interface MediaFile {

    @Serializable
    public data class Photo(val image: ImageAttachment) : MediaFile

    @Serializable
    public data class Video(val video: VideoAttachment) : MediaFile

    /** A voice message recorded in the app. */
    @Serializable
    public data class Voice(val audio: AudioAttachment) : MediaFile

    /** A picked audio file. */
    @Serializable
    public data class Audio(val audio: AudioFileAttachment) : MediaFile
}

/** Photos and videos (shown as pictures, kept in the gallery) rather than sound. */
public val MediaFile.isVisual: Boolean
    get() = when (this) {
        is MediaFile.Photo, is MediaFile.Video -> true
        is MediaFile.Voice, is MediaFile.Audio -> false
    }
