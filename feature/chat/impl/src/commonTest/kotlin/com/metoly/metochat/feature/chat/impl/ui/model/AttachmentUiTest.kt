@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.model.media.VideoEdits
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
    fun onlyPhotosSentInHighQualityAreListedInTheAlbum() {
        val edited = StagedAttachmentUi(
            file = file("1-edited.jpg"),
            kind = AttachmentKind.Image,
            original = file("1.jpg"),
            edits = ImageEditsUi(mirrored = true),
            quality = MediaQuality.High,
        )
        assertEquals("/picked/1.jpg", edited.key)

        val drafts = buildDrafts(listOf(edited, staged("2.jpg", AttachmentKind.Image)), "")

        assertEquals(
            listOf<MessageDraft>(
                MessageDraft.Images(
                    files = listOf(file("1-edited.jpg"), file("2.jpg")),
                    qualities = mapOf("/picked/1-edited.jpg" to MediaQuality.High),
                ),
            ),
            drafts,
        )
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
    fun videoEditsAndQualityTravelInTheDraft() {
        val edits = VideoEditsUi(trimStartMillis = 1_000, trimEndMillis = 4_000, muted = true)
        val staged = staged("clip.mp4", AttachmentKind.Video).copy(videoEdits = edits, quality = MediaQuality.High)

        val drafts = buildDrafts(listOf(staged), text = "")

        val expected = VideoEdits(1_000, trimEndMillis = 4_000, muted = true, quality = MediaQuality.High)
        assertEquals(listOf(MessageDraft.Video(file("clip.mp4"), edits = expected)), drafts)
    }

    @Test
    fun captionGoesToTheFirstMessageOnly() {
        val drafts = buildDrafts(listOf(staged("clip.mp4", AttachmentKind.Video), staged("a.pdf", AttachmentKind.Document)), "Look")

        assertEquals(listOf(MessageDraft.Video(file("clip.mp4"), caption = "Look"), MessageDraft.Document(file("a.pdf"))), drafts)
    }

    @Test
    fun filesFromTheAudioPickerAreAudioWhenTheyLookLikeIt() {
        assertEquals(AttachmentKind.Audio, attachmentKindOf(file("song.bin", "audio/mpeg"), AttachSource.Audio))
        assertEquals(AttachmentKind.Audio, attachmentKindOf(file("song.ogg", "application/ogg"), AttachSource.Audio))
        assertEquals(AttachmentKind.Audio, attachmentKindOf(file("Song.M4A"), AttachSource.Audio))
        // Pickers of some platforms let other files through: they go as documents.
        assertEquals(AttachmentKind.Document, attachmentKindOf(file("a.pdf", "application/pdf"), AttachSource.Audio))
        // The document picker always sends documents, the media picker photos and videos.
        assertEquals(AttachmentKind.Document, attachmentKindOf(file("song.mp3", "audio/mpeg"), AttachSource.Documents))
        assertEquals(AttachmentKind.Image, attachmentKindOf(file("1.jpg"), AttachSource.Media))
    }

    @Test
    fun audioFilesAreSentOneByOneAndCanTakeTheCaption() {
        val drafts = buildDrafts(listOf(staged("song.mp3", AttachmentKind.Audio), staged("a.pdf", AttachmentKind.Document)), "Listen")

        assertEquals(
            listOf(MessageDraft.AudioFile(file("song.mp3"), caption = "Listen"), MessageDraft.Document(file("a.pdf"))),
            drafts,
        )
    }
}
