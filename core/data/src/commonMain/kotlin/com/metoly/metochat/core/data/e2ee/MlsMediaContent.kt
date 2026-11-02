@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.MlsMediaPath
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.sticker.StickerFormats

/**
 * Both the native send boundary and the authenticated receive boundary validate MLS media. No
 * local URI, legacy Storage object, bare key, keyless poster or cross-conversation reference can
 * enter an MLS application message. Storage paths and sizes are opaque to the relay; ONLY the MLS
 * ciphertext contains the keys, original names, MIME types, captions and plaintext lengths.
 */
internal object MlsMediaContent {
    fun valid(content: MessageContent, conversationId: String, senderId: String, clientId: String): Boolean {
        fun source(value: MediaSource, size: Long?): Boolean {
            val remote = value as? MediaSource.Remote ?: return false
            val key = remote.key ?: return false
            if (!MlsMediaPath.isForMessage(remote.path, conversationId, senderId, clientId) ||
                remote.sizeBytes != size || size == null || size !in 1..MessageLimits.MAX_FILE_BYTES ||
                key.chunkSizeBytes !in 64 * 1024..16 * 1024 * 1024 ||
                remote.fileExtension?.matches(EXTENSION) != true ||
                !KEY.matches(key.key) || !NONCE.matches(key.noncePrefix)
            ) return false
            val chunks = (size + key.chunkSizeBytes - 1) / key.chunkSizeBytes
            return size + chunks * 16 <= MessageLimits.MAX_SEALED_FILE_BYTES
        }
        fun image(image: ImageAttachment): Boolean {
            if (!source(image.source, image.sizeBytes) ||
                (image.width?.let { it <= 0 } == true) || (image.height?.let { it <= 0 } == true)
            ) return false
            val extension = (image.source as MediaSource.Remote).fileExtension
            return when (image.mimeType) {
                "image/jpeg" -> extension == "jpg" || extension == "jpeg"
                "image/png" -> extension == "png"
                "image/gif" -> extension == "gif"
                "image/webp" -> extension == "webp"
                else -> false // SVG and executable/mismatched formats are never auto-rendered.
            }
        }
        fun caption(value: String?): Boolean = value == null || value.length <= MessageLimits.MAX_CAPTION_LENGTH
        fun name(value: String): Boolean = value.isNotBlank() && value.length <= MAX_NAME_LENGTH &&
            value.none { it.code < 32 || it.code == 127 || it == '/' || it == '\\' }
        fun mime(value: String?, prefix: String): Boolean = value != null &&
            value.length <= MAX_MIME_LENGTH && value.startsWith(prefix)
        return when (content) {
            is MessageContent.Image -> caption(content.caption) && image(content.image)
            is MessageContent.MultiImage -> caption(content.caption) &&
                content.images.size in 2..MessageLimits.MAX_IMAGES && content.images.all(::image) &&
                content.images.map { (it.source as MediaSource.Remote).path }.distinct().size == content.images.size
            is MessageContent.Video -> caption(content.caption) &&
                source(content.video.source, content.video.sizeBytes) &&
                mime(content.video.mimeType, "video/") &&
                ((content.video.thumbnail == null) == (content.video.thumbnailSizeBytes == null)) &&
                (content.video.thumbnail == null ||
                    content.video.thumbnail?.let { source(it, content.video.thumbnailSizeBytes) } == true) &&
                (content.video.thumbnail == null ||
                    (content.video.thumbnail as MediaSource.Remote).fileExtension in POSTER_EXTENSIONS &&
                    (content.video.thumbnail as MediaSource.Remote).path !=
                        (content.video.source as MediaSource.Remote).path)
            is MessageContent.Audio -> source(content.audio.source, content.audio.sizeBytes) &&
                mime(content.audio.mimeType, "audio/") && content.audio.durationMillis > 0 &&
                content.audio.waveform.size <= MessageLimits.WAVEFORM_BARS &&
                content.audio.waveform.all { it in 0..100 }
            is MessageContent.AudioFile -> caption(content.caption) && name(content.audio.fileName) &&
                source(content.audio.source, content.audio.sizeBytes) && mime(content.audio.mimeType, "audio/")
            is MessageContent.Document -> caption(content.caption) && name(content.document.fileName) &&
                source(content.document.source, content.document.sizeBytes) &&
                content.document.mimeType?.let { it.length <= MAX_MIME_LENGTH } == true
            is MessageContent.Sticker -> (content.art as? StickerArt.Uploaded)?.image?.let { sticker ->
                sticker.mimeType in StickerFormats.MIME_TYPES && image(sticker) &&
                    sticker.sizeBytes?.let { it <= StickerFormats.MAX_BYTES } == true
            } == true
            else -> false
        }
    }

    // Only images the built-in raster decoders can safely display may enter a photo or sticker.
    // A crafted SVG/HTML attachment must never be auto-rendered as a chat image.
    private val POSTER_EXTENSIONS = setOf("jpg", "jpeg")
    private val EXTENSION = Regex("[a-z0-9]{1,8}")
    private val KEY = Regex("[A-Za-z0-9_-]{43}") // 32 random bytes, unpadded Base64url
    private val NONCE = Regex("[A-Za-z0-9_-]{11}") // 8 random bytes, unpadded Base64url
    private const val MAX_MIME_LENGTH = 128
    private const val MAX_NAME_LENGTH = 255
}
