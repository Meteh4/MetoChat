package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.message.MessageDraft
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AttachmentUiTest {

    private fun file(name: String, mimeType: String? = null) =
        LocalFile(uri = "/picked/$name", name = name, sizeBytes = 100, mimeType = mimeType)

    private fun staged(name: String, kind: AttachmentKind) = StagedAttachmentUi(file(name), kind)

    @Test
    fun mediaKindFollowsTheMimeType() {
        assertEquals(AttachmentKind.Image, mediaKindOf(file("a.bin", "image/heic")))
        assertEquals(AttachmentKind.Video, mediaKindOf(file("a.bin", "video/quicktime")))
        assertEquals(AttachmentKind.Document, mediaKindOf(file("a.jpg", "application/pdf")))
    }

    @Test
    fun mediaKindFallsBackToTheExtension() {
        assertEquals(AttachmentKind.Image, mediaKindOf(file("IMG_1.JPG")))
        assertEquals(AttachmentKind.Video, mediaKindOf(file("clip.mov")))
        assertEquals(AttachmentKind.Document, mediaKindOf(file("notes")))
    }

    @Test
    fun textAloneIsATextMessage() {
        assertEquals(listOf<MessageDraft>(MessageDraft.Text(" Hi ")), buildDrafts(emptyList(), " Hi "))
        assertTrue(buildDrafts(emptyList(), "  ").isEmpty())
    }

    @Test
    fun photosBecomeOneAlbumAndTheTextItsCaption() {
        val drafts = buildDrafts(listOf(staged("1.jpg", AttachmentKind.Image), staged("2.jpg", AttachmentKind.Image)), "Trip")

        assertEquals(listOf<MessageDraft>(MessageDraft.Images(listOf(file("1.jpg"), file("2.jpg")), caption = "Trip")), drafts)
    }

    @Test
    fun videosAndDocumentsAreSentOneByOneAfterThePhotos() {
        val drafts = buildDrafts(
            listOf(
                staged("a.pdf", AttachmentKind.Document),
                staged("1.jpg", AttachmentKind.Image),
                staged("clip.mp4", AttachmentKind.Video),
            ),
            text = "",
        )

        assertEquals(
            listOf(
                MessageDraft.Images(listOf(file("1.jpg"))),
                MessageDraft.Document(file("a.pdf")),
                MessageDraft.Video(file("clip.mp4")),
            ),
            drafts,
        )
    }

    @Test
    fun captionGoesToTheFirstMessageOnly() {
        val drafts = buildDrafts(listOf(staged("clip.mp4", AttachmentKind.Video), staged("a.pdf", AttachmentKind.Document)), "Look")

        assertEquals(listOf(MessageDraft.Video(file("clip.mp4"), caption = "Look"), MessageDraft.Document(file("a.pdf"))), drafts)
    }
}
