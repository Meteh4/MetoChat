@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.dto.AttachmentDto
import com.metoly.metochat.core.network.message.dto.LinkPreviewDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import com.metoly.metochat.core.network.message.dto.ReplyPreviewDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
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
    fun aSealedReplyFromAnotherDeviceKeepsItsLinkAcrossRoomStorage() {
        val sealed = dto(MessageKindDto.TEXT).copy(
            isEncrypted = true,
            ciphertext = "opaque",
            nonce = "nonce",
            senderKeyId = "sender-key",
            replyToId = "quoted-id",
            replyTo = ReplyPreviewDto(
                id = "quoted-id",
                senderId = "other-person",
                kind = MessageKindDto.TEXT,
                body = null,
            ),
        ).toDomain()

        assertEquals(MessageId("quoted-id"), sealed.replyTo?.messageId)
        assertEquals(MessageKind.Text, sealed.replyTo?.kind)
        assertEquals("", sealed.replyTo?.text)
        assertEquals(sealed, sealed.toEntity().toDomain())
    }

    @Test
    fun aMentionKeepsTheIdsTheServerStored() {
        val message = dto(MessageKindDto.TEXT, body = "Hi @Ada Lovelace")
            .copy(mentionedUserIds = listOf("ada", "ada", "grace"))

        assertEquals(listOf(UserId("ada"), UserId("grace")), message.toDomain().mentions)
    }

    @Test
    fun aMessageWithoutMentionsCarriesNone() {
        assertEquals(emptyList(), dto(MessageKindDto.TEXT, body = "Hi").toDomain().mentions)
    }

    @Test
    fun serverLinkPreviewIsSanitizedAndClearedWhenMessageIsDeleted() {
        val rawPreview = LinkPreviewDto(
            url = "https://www.kotlinlang.org/docs/multiplatform.html",
            domain = "spoofed.example",
            title = "Kotlin Multiplatform",
            description = "Share code across platforms.",
            siteName = "Kotlin",
            imageUrl = "https://kotlinlang.org/assets/images/open-graph/general.png",
        )
        val mapped = dto(MessageKindDto.TEXT, body = "https://www.kotlinlang.org/docs/multiplatform.html")
            .copy(linkPreview = rawPreview)
            .toDomain()

        assertEquals(
            LinkPreview(
                url = "https://www.kotlinlang.org/docs/multiplatform.html",
                domain = "kotlinlang.org",
                title = "Kotlin Multiplatform",
                description = "Share code across platforms.",
                siteName = "Kotlin",
                imageUrl = "https://kotlinlang.org/assets/images/open-graph/general.png",
            ),
            mapped.linkPreview,
        )

        val tombstone = dto(MessageKindDto.TEXT, body = null)
            .copy(deletedAt = Instant.fromEpochSeconds(5), linkPreview = rawPreview)
            .toDomain()
        assertNull(tombstone.linkPreview)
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
    fun audioFileKeepsItsNameLengthAndCaption() {
        val attachment = AttachmentDto(
            storagePath = "c/u/m/0.mp3",
            fileName = "Song.mp3",
            durationMs = 213_000,
            sizeBytes = 4_900_000,
            mimeType = "audio/mpeg",
        )

        val content = dto(MessageKindDto.AUDIO_FILE, body = "Our song", attachments = listOf(attachment)).toContent() as MessageContent.AudioFile

        assertEquals(MediaSource.Remote("c/u/m/0.mp3"), content.audio.source)
        assertEquals("Song.mp3", content.audio.fileName)
        assertEquals(213_000L, content.audio.durationMillis)
        assertEquals("audio/mpeg", content.audio.mimeType)
        assertEquals("Our song", content.caption)
    }

    @Test
    fun audioFileWithoutLengthOrNameFallsBack() {
        val attachment = AttachmentDto(storagePath = "c/u/m/0.ogg", durationMs = 0)

        val audio = (dto(MessageKindDto.AUDIO_FILE, attachments = listOf(attachment)).toContent() as MessageContent.AudioFile).audio

        assertEquals("0.ogg", audio.fileName)
        assertEquals(null, audio.durationMillis)
    }

    @Test
    fun locationMessage() {
        val content = dto(MessageKindDto.LOCATION, latitude = 41.2867, longitude = 36.33, label = "Samsun").toContent()

        assertEquals(MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun"), content)
    }

    @Test
    fun legacyProviderStickerBodyIsUnsupportedAndDoesNotResolveAProviderAsset() {
        assertEquals(MessageContent.Unsupported, dto(MessageKindDto.STICKER, body = "giphy:YsTs5ltWtEhnq").toContent())
    }

    @Test
    fun uppercaseWithoutBundledStickerValidationDoesNotBypassIdRules() {
        assertEquals(MessageContent.Unsupported, dto(MessageKindDto.STICKER, body = "YsTs5ltWtEhnq").toContent())
        assertEquals(
            StickerArt.Bundled("heart"),
            (dto(MessageKindDto.STICKER, body = "heart").toContent() as MessageContent.Sticker).art,
        )
    }

    @Test
    fun groupMembershipSystemEventDecodesItsNameSnapshots() {
        val content = dto(
            MessageKindDto.SYSTEM,
            body = "{\"event\":\"member_added\",\"actor_id\":\"a\",\"actor_name\":\"Alex\",\"member_id\":\"b\",\"member_name\":\"Sana\"}",
        ).toContent()

        assertEquals(
            MessageContent.System(
                GroupMembershipEvent(
                    kind = GroupMembershipEvent.Kind.MemberAdded,
                    actorName = "Alex",
                    memberName = "Sana",
                ),
            ),
            content,
        )
        assertEquals(MessageContent.Unsupported, dto(MessageKindDto.SYSTEM, body = "{\"event\":\"unknown\"}").toContent())
    }

    @Test
    fun groupSealMetadataIsCarriedAndMalformedMarkersAreDropped() {
        val group = dto(MessageKindDto.TEXT).copy(
            ciphertext = "cipher",
            nonce = "nonce",
            senderKeyId = "key",
            isEncrypted = true,
            signature = "signature",
            groupEpoch = 7,
        ).toContent()
        assertEquals(
            MessageContent.Encrypted(
                ciphertext = "cipher",
                nonce = "nonce",
                senderKeyId = "key",
                kindHint = MessageKind.Text,
                signature = "signature",
                groupEpoch = 7L,
            ),
            group,
        )
        // A direct sealed message has no group markers; a nonsense epoch is not a group message.
        val direct = dto(MessageKindDto.TEXT).copy(
            ciphertext = "cipher",
            nonce = "nonce",
            senderKeyId = "key",
            isEncrypted = true,
            signature = " ",
            groupEpoch = 0,
        ).toContent()
        assertNull((direct as MessageContent.Encrypted).signature)
        assertNull(direct.groupEpoch)
    }

    @Test
    fun unknownKindsAndIncompleteRowsAreUnsupported() {
        assertEquals(MessageContent.Unsupported, dto("sticker").toContent())
        assertEquals(MessageContent.Unsupported, dto(MessageKindDto.IMAGE).toContent())
        assertEquals(MessageContent.Unsupported, dto(MessageKindDto.AUDIO_FILE).toContent())
        assertEquals(MessageContent.Unsupported, dto(MessageKindDto.LOCATION, latitude = 1.0).toContent())
        assertEquals(MessageContent.Unsupported, dto(MessageKindDto.TEXT, body = null).toContent())
    }
}
