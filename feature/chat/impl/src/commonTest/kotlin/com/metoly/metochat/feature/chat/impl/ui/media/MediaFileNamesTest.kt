@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.AudioFileAttachment
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.ConversationMediaItem
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.MediaFile
import com.metoly.metochat.core.model.message.VideoAttachment
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

private val SentAt = Instant.parse("2026-10-08T10:09:00Z")

private fun item(file: MediaFile, position: Int = 0, fileCount: Int = 1) = ConversationMediaItem(
    clientId = ClientMessageId("client-1"),
    position = position,
    fileCount = fileCount,
    file = file,
    senderId = UserId("jane"),
    sentAt = SentAt,
)

/**
 * The name a file keeps on this device. A bubble's download and the viewer's saving action must agree on it,
 * or the device ends up holding the same file twice under two names — so every case here asks both.
 */
class MediaFileNamesTest {

    @Test
    fun aPhotoIsNamedAfterTheMomentItWasSent() {
        val source = MediaSource.Remote("c/u/1/0.jpg")
        val photo = item(MediaFile.Photo(ImageAttachment(source)))

        assertEquals("MetoChat-20261008-100900.jpg", photo.localFileName(TimeZone.UTC))
        assertEquals(photo.localFileName(TimeZone.UTC), mediaCopyName(source, SentAt, TimeZone.UTC))
    }

    @Test
    fun anAlbumNumbersItsCopies() {
        val source = MediaSource.Remote("c/u/1/1.png")
        val second = item(MediaFile.Photo(ImageAttachment(source, mimeType = "image/png")), position = 1, fileCount = 3)

        assertEquals("MetoChat-20261008-100900-2.png", second.localFileName(TimeZone.UTC))
        assertEquals(
            second.localFileName(TimeZone.UTC),
            mediaCopyName(source, SentAt, TimeZone.UTC, position = 1, fileCount = 3),
        )
    }

    @Test
    fun aVideoAndAVoiceMessageKeepTheirOwnExtension() {
        val video = MediaSource.Remote("c/u/1/0.mp4")
        val voice = MediaSource.Remote("c/u/1/0.m4a")
        val videoItem = item(MediaFile.Video(VideoAttachment(video)))
        val voiceItem = item(MediaFile.Voice(AudioAttachment(voice, durationMillis = 7_000, mimeType = "audio/mp4")))

        assertEquals("MetoChat-20261008-100900.mp4", videoItem.localFileName(TimeZone.UTC))
        assertEquals(videoItem.localFileName(TimeZone.UTC), mediaCopyName(video, SentAt, TimeZone.UTC))
        assertEquals("MetoChat-20261008-100900.m4a", voiceItem.localFileName(TimeZone.UTC))
        assertEquals(voiceItem.localFileName(TimeZone.UTC), mediaCopyName(voice, SentAt, TimeZone.UTC))
    }

    @Test
    fun anAudioFileKeepsTheNameItWasSentWith() {
        val source = MediaSource.Remote("c/u/1/0.mp3")
        val song = item(MediaFile.Audio(AudioFileAttachment(source, fileName = "Midnight Jazz.mp3")))

        assertEquals("Midnight Jazz.mp3", song.localFileName(TimeZone.UTC))
        assertEquals(
            song.localFileName(TimeZone.UTC),
            mediaCopyName(source, SentAt, TimeZone.UTC, sentName = "Midnight Jazz.mp3"),
        )
    }

    @Test
    fun aNameWithSlashesIsMadeSafe() {
        val source = MediaSource.Remote("c/u/1/0.mp3")
        val song = item(MediaFile.Audio(AudioFileAttachment(source, fileName = "live/set.mp3")))

        assertEquals("live_set.mp3", song.localFileName(TimeZone.UTC))
        assertEquals(song.localFileName(TimeZone.UTC), mediaCopyName(source, SentAt, TimeZone.UTC, sentName = "live/set.mp3"))
    }

    @Test
    fun theUsersOwnTimeZoneNamesTheMoment() {
        // Istanbul is three hours ahead of UTC in October: the same instant is 13:09 there, and that
        // is the moment the user remembers sending the photo.
        val ahead = TimeZone.of("Europe/Istanbul")

        assertEquals("MetoChat-20261008-130900.jpg", mediaCopyName(MediaSource.Remote("c/u/1/0.jpg"), SentAt, ahead))
    }
}
