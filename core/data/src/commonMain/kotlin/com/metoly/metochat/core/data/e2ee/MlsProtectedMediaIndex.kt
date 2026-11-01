@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.MlsMediaPath
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.StickerArt
import kotlinx.serialization.Serializable

/** A path/timestamp-only row in the owner's SQLCipher vault, never a Room media_files row. */
@Serializable
internal data class MlsRetainedMediaRow(
    val path: String,
    val conversationId: String,
    val messageId: String,
    val downloadedAtMicros: Long,
    val savedToDevice: Boolean,
)

/**
 * No attachment keys, original names or MIME types are duplicated in the native index. They
 * come from a freshly authenticated, exact-ID native history record when this row is used.
 */
internal interface MlsProtectedMediaIndex {
    suspend fun mediaForClient(ownerId: String, conversationId: String, clientId: String): MlsOpenedApplicationMessage?
    suspend fun authenticatedRecord(ownerId: String, conversationId: String, messageId: String): MlsOpenedApplicationMessage?
    suspend fun retain(ownerId: String, message: MlsOpenedApplicationMessage, source: MediaSource.Remote, timeMicros: Long)
    suspend fun page(ownerId: String, before: MlsRetainedMediaRow?, limit: Int): List<MlsRetainedMediaRow>
    suspend fun forget(ownerId: String, path: String)
    suspend fun forgetAll(ownerId: String)
    suspend fun markSaved(ownerId: String, path: String)
}

@Serializable
internal data class MlsAuthenticatedMedia(
    val source: MediaSource.Remote,
    val fileName: String,
    val kind: MediaFileKind,
    val mimeType: String?,
)

/**
 * Bind an exact native record to ONE of its authenticated attachments. Reject a matching Storage
 * path with a different key, length, nonce or extension. Only the content field of a strict v2
 * message is searched, never a quoted reply, an optimistic send or a server metadata field.
 */
internal object MlsMediaReferences {
    fun forSource(opened: MlsOpenedApplicationMessage, source: MediaSource.Remote): MlsAuthenticatedMedia? =
        inMessage(opened).firstOrNull { it.source == source }

    fun forPath(opened: MlsOpenedApplicationMessage, path: String): MlsAuthenticatedMedia? =
        inMessage(opened).firstOrNull { it.source.path == path }

    private fun inMessage(opened: MlsOpenedApplicationMessage): List<MlsAuthenticatedMedia> {
        val decoded = SealedContent.openMls(
            opened.content, SealedContent.Context(opened.conversationId, opened.clientId),
        ) as? SealedContent.Opened.Content ?: return emptyList()
        val content = decoded.content
        if (!MlsMediaContent.valid(content, opened.conversationId, opened.senderId, opened.clientId)) {
            return emptyList()
        }
        fun entry(source: MediaSource?, name: String, kind: MediaFileKind, mime: String?): MlsAuthenticatedMedia? =
            (source as? MediaSource.Remote)?.takeIf {
                MlsMediaPath.isForMessage(it.path, opened.conversationId, opened.senderId, opened.clientId)
            }?.let { MlsAuthenticatedMedia(it, name, kind, mime) }
        fun generic(source: MediaSource, prefix: String): String =
            "$prefix.${(source as MediaSource.Remote).fileExtension}"
        fun imageName(source: MediaSource): String =
            generic(source, "image-${(source as MediaSource.Remote).path.substringAfterLast('/').substringBefore('.')}")
        return when (content) {
            is MessageContent.Image -> listOfNotNull(entry(content.image.source,
                imageName(content.image.source), MediaFileKind.Image, content.image.mimeType))
            is MessageContent.MultiImage -> content.images.mapNotNull { image -> entry(image.source,
                imageName(image.source), MediaFileKind.Image, image.mimeType) }
            is MessageContent.Video -> listOfNotNull(
                entry(content.video.source, generic(content.video.source, "video"), MediaFileKind.Video, content.video.mimeType),
                content.video.thumbnail?.let { entry(it, generic(it, "poster"), MediaFileKind.Image, "image/jpeg") },
            )
            is MessageContent.Audio -> listOfNotNull(entry(content.audio.source,
                generic(content.audio.source, "voice"), MediaFileKind.Audio, content.audio.mimeType))
            is MessageContent.AudioFile -> listOfNotNull(entry(content.audio.source,
                content.audio.fileName, MediaFileKind.Audio, content.audio.mimeType))
            is MessageContent.Document -> listOfNotNull(entry(content.document.source,
                content.document.fileName, MediaFileKind.Document, content.document.mimeType))
            is MessageContent.Sticker -> (content.art as? StickerArt.Uploaded)?.image?.let { image ->
                listOfNotNull(entry(image.source, generic(image.source, "sticker"), MediaFileKind.Image, image.mimeType))
            } ?: emptyList()
            else -> emptyList()
        }
    }
}
