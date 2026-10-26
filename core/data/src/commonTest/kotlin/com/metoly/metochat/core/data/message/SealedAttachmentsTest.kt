@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.VideoAttachment
import com.metoly.metochat.core.model.message.isSealableEndToEnd
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Rewriting the optimistic content of an outgoing message into the content that is sealed
 * (ADR 0048 §2.6): local paths become the Storage objects they were uploaded to, and every object
 * carries the key that opens it — nothing else does.
 */
class SealedAttachmentsTest {

    private val key = FileKey(key = "a2V5", noncePrefix = "bm9uY2U", chunkSizeBytes = 1024)
    private val remotePathOf = mapOf(
        "/outbox/0.jpg" to "chat/me/1/0.jpg",
        "/outbox/0.mp4" to "chat/me/1/0.mp4",
        "/outbox/poster.jpg" to "chat/me/1/poster.jpg",
    )
    private val keys = mapOf(
        "chat/me/1/0.jpg" to key,
        "chat/me/1/0.mp4" to key,
        "chat/me/1/poster.jpg" to key,
    )

    private fun MessageContent.sealed(): MessageContent =
        withSealedFiles(remotePathOf = remotePathOf::get, keyOf = keys::get)

    @Test
    fun aLocalPhotoBecomesTheSealedObjectItWasUploadedTo() {
        val content = MessageContent.Image(
            image = ImageAttachment(source = MediaSource.Local("/outbox/0.jpg")),
            caption = "the caption travels with it",
        )

        val sealed = content.sealed()

        assertTrue(sealed.isSealableEndToEnd)
        val image = (sealed as MessageContent.Image).image
        assertEquals(MediaSource.Remote(path = "chat/me/1/0.jpg", key = key), image.source)
        assertEquals("the caption travels with it", sealed.caption)
    }

    @Test
    fun thePlaintextSizeTravelsWithTheSealedObject() {
        // The recipient needs the size the sender knew to notice a download that stopped early
        // (review 2026-10-26, F-6); it is inside the sealed content, so nobody else ever sees it.
        val content = MessageContent.Image(
            image = ImageAttachment(source = MediaSource.Local("/outbox/0.jpg"), sizeBytes = 4_096),
        )

        val sealed = content.sealed()

        val image = (sealed as MessageContent.Image).image
        assertEquals(4_096, (image.source as MediaSource.Remote).sizeBytes)
    }

    @Test
    fun aVideoAndItsPosterAreBothSealed() {
        val content = MessageContent.Video(
            video = VideoAttachment(
                source = MediaSource.Local("/outbox/0.mp4"),
                thumbnail = MediaSource.Local("/outbox/poster.jpg"),
            ),
        )

        val sealed = content.sealed()

        val video = (sealed as MessageContent.Video).video
        assertEquals(MediaSource.Remote(path = "chat/me/1/0.mp4", key = key), video.source)
        // The poster is a frame of the video: leaving it readable would leak the picture.
        assertEquals(MediaSource.Remote(path = "chat/me/1/poster.jpg", key = key), video.thumbnail)
        assertTrue(sealed.isSealableEndToEnd)
    }

    @Test
    fun aFileWithNoKeyLeavesTheMessageUnsealed() {
        val content = MessageContent.Image(image = ImageAttachment(source = MediaSource.Local("/outbox/0.jpg")))

        val sealed = content.withSealedFiles(remotePathOf = remotePathOf::get, keyOf = { null })

        val image = (sealed as MessageContent.Image).image
        assertNull((image.source as MediaSource.Remote).key)
        assertFalse(sealed.isSealableEndToEnd)
    }

    @Test
    fun aFileThatWasNeverUploadedKeepsItsLocalSource() {
        val local = MediaSource.Local("/nowhere/0.jpg")
        val content = MessageContent.Image(image = ImageAttachment(source = local))

        val sealed = content.withSealedFiles(remotePathOf = { null }, keyOf = keys::get)

        // A local path in a sealed message would name a file only the sender has.
        assertSame(local, (sealed as MessageContent.Image).image.source)
        assertFalse(sealed.isSealableEndToEnd)
    }

    @Test
    fun textAndLocationsPassThroughUntouched() {
        val text = MessageContent.Text(body = "hello")
        assertEquals(text, text.sealed())
    }
}
