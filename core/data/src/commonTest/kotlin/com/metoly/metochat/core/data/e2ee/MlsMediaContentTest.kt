@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.AudioFileAttachment
import com.metoly.metochat.core.model.message.DocumentAttachment
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.VideoAttachment
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MlsMediaContentTest {
    private val conversation = "11111111-1111-1111-1111-111111111111"
    private val sender = "22222222-2222-2222-2222-222222222222"
    private val client = "33333333-3333-3333-3333-333333333333"
    private val crypto = CryptoPlatform()

    private fun remote(name: String, size: Long): MediaSource.Remote = MediaSource.Remote(
        "mls/$conversation/$sender/$client/${name.substringBefore('.')}.bin", crypto.newFileKey(), size,
        fileExtension = name.substringAfterLast('.'),
    )

    private fun valid(content: MessageContent): Boolean = MlsMediaContent.valid(content, conversation, sender, client)

    @Test
    fun mediaTypesKeepAllPrivateMetadataInsideTheirAuthenticatedEnvelope() {
        val photo = ImageAttachment(remote("0.jpg", 4), sizeBytes = 4, mimeType = "image/jpeg")
        val poster = remote("1.jpg", 2)
        assertTrue(valid(MessageContent.Image(photo, "private caption")))
        assertTrue(valid(MessageContent.MultiImage(listOf(photo,
            photo.copy(source = remote("1.jpg", 4))))))
        assertTrue(valid(MessageContent.Video(VideoAttachment(remote("0.mp4", 12), poster,
            sizeBytes = 12, mimeType = "video/mp4", thumbnailSizeBytes = 2))))
        assertTrue(valid(MessageContent.Audio(AudioAttachment(remote("0.m4a", 12), 1000,
            sizeBytes = 12, mimeType = "audio/mp4"))))
        assertTrue(valid(MessageContent.AudioFile(AudioFileAttachment(remote("0.mp3", 12), "private song.mp3",
            sizeBytes = 12, mimeType = "audio/mpeg"))))
        assertTrue(valid(MessageContent.Document(DocumentAttachment(remote("0.pdf", 12), "private note.pdf",
            sizeBytes = 12, mimeType = "application/pdf"))))
        assertTrue(valid(MessageContent.Sticker(StickerArt.Uploaded(
            ImageAttachment(remote("0.webp", 4), sizeBytes = 4, mimeType = "image/webp"),
        ))))
    }

    @Test
    fun localObjectsMissingKeysOversizedFilesOrPosterLengthsAreRejected() {
        val source = remote("0.jpg", 4)
        fun image(value: MediaSource) = MessageContent.Image(ImageAttachment(value, sizeBytes = 4, mimeType = "image/jpeg"))
        assertFalse(valid(image(MediaSource.Local("picked/photo.jpg"))))
        assertFalse(valid(image(source.copy(key = null))))
        assertFalse(valid(image(source.copy(fileExtension = null))))
        assertFalse(valid(image(source.copy(fileExtension = "../jpg"))))
        assertFalse(valid(image(source.copy(fileExtension = "svg"))))
        assertFalse(valid(image(source.copy(fileExtension = "webp")))) // A mismatched safe suffix is still refused.
        assertFalse(valid(MessageContent.Image(ImageAttachment(source, sizeBytes = 4,
            mimeType = "image/svg+xml"))))
        assertFalse(valid(MessageContent.Sticker(StickerArt.Uploaded(ImageAttachment(source,
            sizeBytes = 4, mimeType = "image/jpeg")))))
        assertFalse(valid(image(source.copy(path = source.path.replace(".bin", ".jpg")))))
        assertFalse(valid(image(source.copy(sizeBytes = 5))))
        assertFalse(valid(image(source.copy(path = source.path.replace(sender, conversation)))))
        assertFalse(valid(image(source.copy(path = source.path.replace("mls/", "")))))
        assertFalse(valid(image(source.copy(key = source.key?.copy(chunkSizeBytes = Int.MAX_VALUE)))))
        assertFalse(valid(MessageContent.Video(VideoAttachment(remote("0.mp4", 12), remote("1.jpg", 2),
            sizeBytes = 12, mimeType = "video/mp4")))) // Poster requires its own authenticated size.
        assertFalse(valid(MessageContent.Video(VideoAttachment(remote("0.mp4", 12),
            sizeBytes = 12, mimeType = "video/mp4", thumbnailSizeBytes = 2))))
        assertFalse(valid(MessageContent.MultiImage(listOf(
            ImageAttachment(source, sizeBytes = 4, mimeType = "image/jpeg"),
            ImageAttachment(source, sizeBytes = 4, mimeType = "image/jpeg"),
        ))))
    }
}
