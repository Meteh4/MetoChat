@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media.gallery

import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.ConversationMedia
import com.metoly.metochat.core.model.message.ConversationMediaItem
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.MediaFile
import com.metoly.metochat.core.model.message.VideoAttachment
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

class ConversationMediaProjectionTest {

    private val viewer = UserId("viewer")
    private val sender = UserId("sender")
    private val zone = TimeZone.UTC

    private fun item(clientId: String, sentAt: String, file: MediaFile, position: Int = 0) = ConversationMediaItem(
        clientId = ClientMessageId(clientId),
        position = position,
        fileCount = 1,
        file = file,
        senderId = sender,
        sentAt = Instant.parse(sentAt),
    )

    @Test
    fun groupsVisualMediaInFirstSeenMonthAndPreservesNewestFirstOrder() {
        val photoSource = MediaSource.Remote("conversation/october.jpg")
        val videoThumbnail = MediaSource.Remote("conversation/video-thumb.jpg")
        val media = ConversationMedia(
            viewerId = viewer,
            items = listOf(
                item("new-photo", "2026-10-09T12:00:00Z", MediaFile.Photo(ImageAttachment(photoSource))),
                item(
                    "video",
                    "2026-10-03T13:57:00Z",
                    MediaFile.Video(VideoAttachment(MediaSource.Remote("conversation/video.mp4"), thumbnail = videoThumbnail)),
                ),
                item("older-photo", "2026-09-30T23:59:00Z", MediaFile.Photo(ImageAttachment(MediaSource.Remote("conversation/september.jpg")))),
                item(
                    "voice",
                    "2026-09-20T10:00:00Z",
                    MediaFile.Voice(AudioAttachment(MediaSource.Remote("conversation/voice.m4a"), durationMillis = 4_000, waveform = emptyList())),
                ),
            ),
            hasOlderMessages = true,
            isLoaded = true,
        )

        val snapshot = media.toGallerySnapshot(zone)

        assertEquals(2, snapshot.months.size)
        assertEquals(
            listOf(
                MetoDateTimeFormatter.monthYear(MetoDateTimeFormatter.localDate(Instant.parse("2026-10-09T12:00:00Z"), zone)),
                MetoDateTimeFormatter.monthYear(MetoDateTimeFormatter.localDate(Instant.parse("2026-09-30T23:59:00Z"), zone)),
            ),
            snapshot.months.map { it.label },
        )
        assertEquals(listOf("new-photo:0", "video:0"), snapshot.months[0].items.map { it.key })
        assertEquals(photoSource, snapshot.months[0].items[0].source)
        assertEquals(videoThumbnail, snapshot.months[0].items[1].source)
        assertTrue(snapshot.months[0].items[1].isVideo)
        assertEquals(listOf("older-photo:0"), snapshot.months[1].items.map { it.key })
        assertTrue(snapshot.isLoaded)
        assertTrue(snapshot.hasOlderMessages)
    }

    @Test
    fun emptyMediaStillCarriesLoadAndPaginationMetadata() {
        val snapshot = ConversationMedia(
            viewerId = viewer,
            hasOlderMessages = true,
            isLoaded = true,
        ).toGallerySnapshot(zone)

        assertTrue(snapshot.months.isEmpty())
        assertTrue(snapshot.isLoaded)
        assertTrue(snapshot.hasOlderMessages)
    }
}
