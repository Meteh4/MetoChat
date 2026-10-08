package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.network.message.dto.AttachmentDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class MessageMapperTest {

    private fun dto(
        kind: String,
        body: String? = null,
        attachments: List<AttachmentDto> = emptyList(),
        latitude: Double? = null,
        longitude: Double? = null,
        label: String? = null,
    ) = MessageDto(
        id = "id",
        conversationId = "conversation",
        senderId = "peer",
        clientId = "client",
        kind = kind,
        body = body,
        latitude = latitude,
        longitude = longitude,
        locationLabel = label,
        createdAt = Instant.fromEpochSeconds(0),
        attachments = attachments,
    )

    private fun file(position: Int, path: String = "c/u/m/$position.jpg") = AttachmentDto(position = position, storagePath = path)

    @Test
    fun textMessage() {
        assertEquals(MessageContent.Text("Hi"), dto(MessageKindDto.TEXT, body = "Hi").toContent())
    }

    @Test
    fun albumIsOrderedByPositionAndBlankCaptionDropped() {
        val content = dto(MessageKindDto.MULTI_IMAGE, body = " ", attachments = listOf(file(1), file(0))).toContent()

        val album = content as MessageContent.MultiImage
        assertEquals(listOf(MediaSource.Remote("c/u/m/0.jpg"), MediaSource.Remote("c/u/m/1.jpg")), album.images.map { it.source })
        assertEquals(null, album.caption)
    }

    @Test
    fun videoKeepsItsThumbnailAndDetails() {
        val attachment = AttachmentDto(
            storagePath = "c/u/m/0.mp4",
            thumbnailPath = "c/u/m/thumb.jpg",
            width = 1280,
            height = 720,
            durationMs = 12_000,
        )

        val video = (dto(MessageKindDto.VIDEO, body = "Look", attachments = listOf(attachment)).toContent() as MessageContent.Video)

        assertEquals(MediaSource.Remote("c/u/m/thumb.jpg"), video.video.thumbnail)
        assertEquals(12_000L, video.video.durationMillis)
        assertEquals("Look", video.caption)
    }

    @Test
    fun voiceMessageKeepsItsWaveform() {
        val attachment = AttachmentDto(storagePath = "c/u/m/0.m4a", durationMs = 4_000, waveform = listOf(10, 100, 40))

        val audio = (dto(MessageKindDto.AUDIO, attachments = listOf(attachment)).toContent() as MessageContent.Audio).audio

        assertEquals(4_000L, audio.durationMillis)
        assertEquals(listOf(10, 100, 40), audio.waveform)
    }

    @Test
    fun locationMessage() {
        val content = dto(MessageKindDto.LOCATION, latitude = 41.2867, longitude = 36.33, label = "Samsun").toContent()

        assertEquals(MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun"), content)
    }

    @Test
    fun unknownKindsAndIncompleteRowsAreUnsupported() {
        assertEquals(MessageContent.Unsupported, dto("sticker").toContent())
        assertEquals(MessageContent.Unsupported, dto(MessageKindDto.IMAGE).toContent())
        assertEquals(MessageContent.Unsupported, dto(MessageKindDto.LOCATION, latitude = 1.0).toContent())
        assertEquals(MessageContent.Unsupported, dto(MessageKindDto.TEXT, body = null).toContent())
    }
}
