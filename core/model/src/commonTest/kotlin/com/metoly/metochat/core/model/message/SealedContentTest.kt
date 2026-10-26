@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The inside of a sealed message (ADR 0048 §2.3): the whole content travels in the envelope, and
 * only content whose plaintext never leaves the ciphertext is allowed to be sealed.
 */
class SealedContentTest {

    @Test
    fun everySealableKindSurvivesTheEnvelope() {
        val contents = listOf(
            MessageContent.Text(body = "hello there"),
            MessageContent.Location(point = GeoPoint(41.29, 36.33), label = "Samsun"),
            MessageContent.Sticker(art = StickerArt.Bundled(id = "wave")),
        )

        for (content in contents) {
            assertEquals(content, SealedContent.decode(SealedContent.encode(content)))
        }
    }

    @Test
    fun aPayloadWithoutTheVersionByteIsRawTextOfAnEarlierBuild() {
        // Not an envelope: the caller reads these bytes as the message body, which is what a build
        // that sealed the text alone produced.
        assertNull(SealedContent.decode("plain text".encodeToByteArray()))
        assertNull(SealedContent.decode(ByteArray(0)))
    }

    @Test
    fun aDamagedEnvelopeIsNotMistakenForSomethingElse() {
        val encoded = SealedContent.encode(MessageContent.Text(body = "hi"))
        val damaged = encoded.copyOf()
        damaged[damaged.lastIndex] = '!'.code.toByte()

        assertNull(SealedContent.decode(damaged))
    }

    @Test
    fun textAndBundledStickersAreAlwaysSealed() {
        assertTrue(MessageContent.Text(body = "hi").isSealableEndToEnd)
        assertTrue(MessageContent.Location(point = GeoPoint(0.0, 0.0)).isSealableEndToEnd)
        assertTrue(MessageContent.Sticker(art = StickerArt.Bundled(id = "wave")).isSealableEndToEnd)
    }

    @Test
    fun aFileIsSealedOnlyWhenItsStoredObjectIsCiphertext() {
        val sealed = MediaSource.Remote(path = "chat/1/2/0.jpg", key = FILE_KEY)
        val plain = MediaSource.Remote(path = "chat/1/2/0.jpg")

        assertTrue(MessageContent.Image(image = ImageAttachment(source = sealed)).isSealableEndToEnd)
        // A caption over a plaintext object must not pretend to be private.
        assertFalse(MessageContent.Image(image = ImageAttachment(source = plain)).isSealableEndToEnd)
        // The optimistic copy on the sending device is a local file: not sealed yet.
        assertFalse(MessageContent.Image(image = ImageAttachment(source = MediaSource.Local("file:///tmp/a.jpg"))).isSealableEndToEnd)

        // Every file of an album, and the poster of a video, has to be sealed too.
        assertTrue(
            MessageContent.MultiImage(
                images = listOf(ImageAttachment(source = sealed), ImageAttachment(source = sealed)),
            ).isSealableEndToEnd,
        )
        assertFalse(
            MessageContent.MultiImage(
                images = listOf(ImageAttachment(source = sealed), ImageAttachment(source = plain)),
            ).isSealableEndToEnd,
        )
        assertFalse(
            MessageContent.Video(
                video = VideoAttachment(source = sealed, thumbnail = plain),
            ).isSealableEndToEnd,
        )
        assertTrue(
            MessageContent.Video(
                video = VideoAttachment(source = sealed, thumbnail = sealed),
            ).isSealableEndToEnd,
        )
        assertTrue(
            MessageContent.Audio(audio = AudioAttachment(source = sealed, durationMillis = 1_000)).isSealableEndToEnd,
        )
        assertTrue(
            MessageContent.Document(document = DocumentAttachment(source = sealed, fileName = "a.pdf")).isSealableEndToEnd,
        )
        assertFalse(
            MessageContent.Sticker(art = StickerArt.Uploaded(ImageAttachment(source = plain))).isSealableEndToEnd,
        )
    }

    @Test
    fun aPollOrAPlaceholderIsNeverSealed() {
        // A poll is counted by the server, which cannot read a ciphertext.
        assertFalse(
            MessageContent.Poll(
                poll = MessagePoll(
                    question = "Lunch?",
                    multiple = false,
                    options = listOf(MessagePollOption(id = "1", text = "Yes")),
                ),
            ).isSealableEndToEnd,
        )
        assertFalse(MessageContent.Unsupported.isSealableEndToEnd)
        assertFalse(MessageContent.Deleted.isSealableEndToEnd)
    }

    private companion object {
        val FILE_KEY = FileKey(key = "a2V5", noncePrefix = "bm9uY2U", chunkSizeBytes = 4 * 1024 * 1024)
    }
}
