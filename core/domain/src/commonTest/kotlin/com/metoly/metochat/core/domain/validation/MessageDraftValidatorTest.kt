@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.RecordedAudio
import com.metoly.metochat.core.model.media.VideoEdits
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MessageDraftValidatorTest {

    private fun file(name: String = "file.bin", sizeBytes: Long = 1_000, mimeType: String? = null) =
        LocalFile(uri = "/cache/$name", name = name, sizeBytes = sizeBytes, mimeType = mimeType)

    private fun video(sizeBytes: Long = 1_000) = file(name = "a.mp4", sizeBytes = sizeBytes, mimeType = "video/mp4")

    private fun photo(index: Int = 0) = file(name = "$index.jpg", mimeType = "image/jpeg")

    private fun validated(draft: MessageDraft): MessageError? =
        MessageDraftValidator.validate(MessageDraftValidator.normalize(draft))

    @Test
    fun albumOfTheMaximumSizeIsAccepted() {
        assertNull(validated(MessageDraft.Images(List(MessageLimits.MAX_IMAGES) { photo(it) })))
    }

    @Test
    fun albumOverTheMaximumSizeIsRejected() {
        val draft = MessageDraft.Images(List(MessageLimits.MAX_IMAGES + 1) { photo(it) })

        assertEquals(MessageError.TooManyFiles(MessageLimits.MAX_IMAGES), validated(draft))
    }

    @Test
    fun emptyAlbumIsRejected() {
        assertEquals(MessageError.FileUnreadable, validated(MessageDraft.Images(emptyList())))
    }

    @Test
    fun fileOverTheSizeLimitIsRejected() {
        val draft = MessageDraft.Document(file(sizeBytes = MessageLimits.MAX_FILE_BYTES + 1))

        assertEquals(MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES), validated(draft))
    }

    @Test
    fun emptyFileIsRejected() {
        assertEquals(MessageError.FileUnreadable, validated(MessageDraft.Document(file(sizeBytes = 0))))
    }

    @Test
    fun pickedVideoMayExceedTheFileLimitButNotTheSourceLimit() {
        val large = MessageDraft.Video(video(sizeBytes = MessageLimits.MAX_FILE_BYTES + 1))
        val huge = MessageDraft.Video(video(sizeBytes = MessageLimits.MAX_VIDEO_SOURCE_BYTES + 1))

        assertNull(validated(large))
        assertEquals(MessageError.FileTooLarge(MessageLimits.MAX_VIDEO_SOURCE_BYTES), validated(huge))
    }

    @Test
    fun trimThatKeepsLessThanASecondIsRejected() {
        val tooShort = MessageDraft.Video(video(), edits = VideoEdits(trimStartMillis = 5_000, trimEndMillis = 5_500))
        val fine = MessageDraft.Video(video(), edits = VideoEdits(trimStartMillis = 5_000, trimEndMillis = 6_000))

        assertEquals(MessageError.FileUnreadable, validated(tooShort))
        assertNull(validated(fine))
    }

    @Test
    fun fileOfTheWrongTypeIsRejected() {
        assertEquals(MessageError.UnsupportedFile, validated(MessageDraft.Video(file(name = "a.pdf", mimeType = "application/pdf"))))
    }

    @Test
    fun audioFileIsRecognisedByTypeOrExtension() {
        assertNull(validated(MessageDraft.AudioFile(file(name = "song", mimeType = "audio/mpeg"))))
        // Some platforms report Ogg files as `application/ogg`, others nothing.
        assertNull(validated(MessageDraft.AudioFile(file(name = "song.ogg", mimeType = "application/ogg"))))
        assertNull(validated(MessageDraft.AudioFile(file(name = "SONG.FLAC", mimeType = null))))
    }

    @Test
    fun nonAudioFileIsNotSentAsAudio() {
        assertEquals(MessageError.UnsupportedFile, validated(MessageDraft.AudioFile(file(name = "a.pdf", mimeType = "application/pdf"))))
        assertEquals(MessageError.UnsupportedFile, validated(MessageDraft.AudioFile(file(name = "notes", mimeType = null))))
    }

    @Test
    fun audioFileCaptionFollowsTheTextRules() {
        val long = "a".repeat(MessageLimits.MAX_CAPTION_LENGTH + 1)
        val draft = MessageDraft.AudioFile(file(name = "song.mp3"), caption = long)

        assertEquals(MessageError.TooLong(MessageLimits.MAX_CAPTION_LENGTH), validated(draft))
        assertEquals(null, (MessageDraftValidator.normalize(MessageDraft.AudioFile(file(name = "song.mp3"), caption = "  ")) as MessageDraft.AudioFile).caption)
    }

    @Test
    fun fileOfUnknownTypeIsAccepted() {
        assertNull(validated(MessageDraft.Video(file(name = "clip", mimeType = null))))
    }

    @Test
    fun anyDocumentTypeIsAccepted() {
        assertNull(validated(MessageDraft.Document(file(name = "a.zip", mimeType = "application/zip"))))
    }

    @Test
    fun tooLongCaptionIsRejected() {
        val draft = MessageDraft.Images(listOf(photo()), caption = "a".repeat(MessageLimits.MAX_CAPTION_LENGTH + 1))

        assertEquals(MessageError.TooLong(MessageLimits.MAX_CAPTION_LENGTH), validated(draft))
    }

    @Test
    fun captionIsTrimmedAndBlankCaptionDropped() {
        assertEquals(
            MessageDraft.Video(file(), caption = "Look"),
            MessageDraftValidator.normalize(MessageDraft.Video(file(), caption = "  Look \n")),
        )
        assertEquals(
            MessageDraft.Document(file(), caption = null),
            MessageDraftValidator.normalize(MessageDraft.Document(file(), caption = " \n ")),
        )
    }

    @Test
    fun tooShortVoiceNoteIsRejected() {
        val recording = RecordedAudio(file(name = "voice.m4a", mimeType = "audio/mp4"), durationMillis = 400, waveform = emptyList())

        assertEquals(MessageError.FileUnreadable, validated(MessageDraft.VoiceNote(recording)))
    }

    @Test
    fun voiceNoteIsAccepted() {
        val recording = RecordedAudio(file(name = "voice.m4a", mimeType = "audio/mp4"), durationMillis = 3_000, waveform = listOf(1, 2))

        assertNull(validated(MessageDraft.VoiceNote(recording)))
    }

    @Test
    fun locationOutsideTheMapIsRejected() {
        assertEquals(MessageError.InvalidLocation, validated(MessageDraft.Location(GeoPoint(0.0, 181.0))))
        assertNull(validated(MessageDraft.Location(GeoPoint(-90.0, 180.0))))
    }

    @Test
    fun locationLabelIsTrimmedShortenedAndDroppedWhenBlank() {
        val long = MessageDraftValidator.normalize(MessageDraft.Location(GeoPoint(1.0, 2.0), "x".repeat(300)))
        val blank = MessageDraftValidator.normalize(MessageDraft.Location(GeoPoint(1.0, 2.0), "  "))

        assertEquals(MessageLimits.MAX_LOCATION_LABEL_LENGTH, (long as MessageDraft.Location).label?.length)
        assertNull((blank as MessageDraft.Location).label)
    }

    @Test
    fun localWebpAndPngStickersAreAcceptedWithoutAProviderId() {
        assertNull(validated(MessageDraft.UploadedSticker(file("sticker.webp", mimeType = "image/webp"))))
        assertNull(validated(MessageDraft.UploadedSticker(file("sticker.png", mimeType = "image/png"))))
        assertEquals(
            MessageError.UnsupportedFile,
            validated(MessageDraft.UploadedSticker(file("notes.txt", mimeType = "text/plain"))),
        )
    }

    @Test
    fun pollsNeedAQuestionAndTwoToTenDistinctOptions() {
        assertNull(validated(MessageDraft.Poll(" Lunch? ", listOf(" Soup ", "Salad"), multiple = false)))
        assertEquals(MessageError.InvalidPoll, validated(MessageDraft.Poll("  ", listOf("A", "B"), multiple = true)))
        assertEquals(MessageError.InvalidPoll, validated(MessageDraft.Poll("Q?", listOf("A"), multiple = false)))
        assertEquals(
            MessageError.InvalidPoll,
            validated(MessageDraft.Poll("Q?", List(MessageLimits.MAX_POLL_OPTIONS + 1) { "$it" }, multiple = false)),
        )
        assertEquals(MessageError.InvalidPoll, validated(MessageDraft.Poll("Q?", listOf("A", " "), multiple = false)))
        // Options are compared after trimming only: "A" and "a " differ, so both are kept.
        assertNull(validated(MessageDraft.Poll("Q?", listOf("A", "a "), multiple = false)))
        assertEquals(MessageError.InvalidPoll, validated(MessageDraft.Poll("Q?", listOf("A", " A "), multiple = false)))
    }
}
