@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.e2ee.MlsOpenedApplicationMessage
import com.metoly.metochat.core.data.e2ee.MlsPollContent
import com.metoly.metochat.core.data.e2ee.toMessage
import com.metoly.metochat.core.data.e2ee.pushGroupTitleOrNull
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.domain.notification.MlsPushPreview
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.AudioAttachment
import com.metoly.metochat.core.model.message.AudioFileAttachment
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.DocumentAttachment
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.VideoAttachment
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

internal class NativeMlsPushPreviewTest {
    private val user = UserId("11111111-1111-1111-1111-111111111111")
    private val peer = UserId("22222222-2222-2222-2222-222222222222")
    private val chat = ConversationId("33333333-3333-3333-3333-333333333333")
    private val id = MessageId("44444444-4444-4444-4444-444444444444")

    private fun row(body: String) = Message(
        id = id, clientId = ClientMessageId("55555555-5555-5555-5555-555555555555"),
        conversationId = chat, senderId = peer, content = MessageContent.Text(body),
        sentAt = Instant.parse("2026-12-08T12:00:00Z"), isNativeMls = true,
        mlsDeliveryOrder = 7,
    )

    private fun preferences(
        enabled: Boolean?, messagesEnabled: Boolean = true, groupsEnabled: Boolean = true,
    ) = object : NotificationRepository {
        override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> =
            flowOf(AppResult.Success(NotificationPreferences(previewEnabled = enabled == true,
                messagesEnabled = messagesEnabled, groupsEnabled = groupsEnabled)))
        override suspend fun confirmedPreferences(): NotificationPreferences? =
            enabled?.let { NotificationPreferences(previewEnabled = it,
                messagesEnabled = messagesEnabled, groupsEnabled = groupsEnabled) }
        override suspend fun updatePreferences(
            preferences: NotificationPreferences,
        ): EmptyResult<NotificationError> = AppResult.Success(Unit)
        override suspend fun setConversationMuted(
            conversationId: ConversationId, mutedUntil: Instant?,
        ): EmptyResult<ConversationError> = AppResult.Success(Unit)
    }

    @Test
    fun onlyFreshConsentAndTheNativeExactMessageCanRevealText() = runTest {
        val owner = FakeLocalDataOwner(user.value)
        var calls = 0
        val preview = NativeMlsPushPreview(owner, preferences(true), FakeNetworkMonitor(),
            conversationPolicy = { MlsPushConversationPolicy(isGroup = false, mutedUntil = null) },
        ) { conversation, message, recipient, order, sync ->
            calls++
            assertEquals(chat.value, conversation)
            assertEquals(id.value, message)
            assertEquals(user.value, recipient)
            assertEquals(7L, order)
            assertEquals(true, sync)
            row("  Hello   privately  ")
        }
        assertEquals(MlsPushPreview.Preview.Text("Hello privately"), preview.open(chat, id, user, 7))
        assertEquals(1, calls)
        owner.userId.value = peer.value
        assertNull(preview.open(chat, id, user, 7))
        assertEquals(1, calls)
    }

    @Test
    fun captionlessPhotoAndVideoUseOnlyAuthenticatedLocalKinds() = runTest {
        val owner = FakeLocalDataOwner(user.value)
        val clientId = row("").clientId.value
        fun opened(content: MessageContent): Message = MlsOpenedApplicationMessage(
            messageId = id.value, clientId = clientId, conversationId = chat.value,
            senderId = peer.value, senderDeviceId = "peer-installation", groupId = "signed-group",
            epoch = 1, createdAt = Instant.parse("2026-12-08T12:00:00Z"),
            deliveryOrder = 7, content = SealedContent.encodeMls(content,
                SealedContent.Context(chat.value, clientId)),
        ).toMessage(chat.value)
        fun source(extension: String, index: Int): MediaSource.Remote = MediaSource.Remote(
            "mls/${chat.value}/${peer.value}/$clientId/$index.bin",
            key = CryptoPlatform().newFileKey(), sizeBytes = 71, fileExtension = extension,
        )
        val photo = ImageAttachment(source("jpg", 0), sizeBytes = 71, mimeType = "image/jpeg")
        val secondPhoto = ImageAttachment(source("png", 2), sizeBytes = 71, mimeType = "image/png")
        val poster = source("jpg", 7)
        val video = VideoAttachment(source("mp4", 1), thumbnail = poster,
            sizeBytes = 71, mimeType = "video/mp4", thumbnailSizeBytes = 71)
        var native = opened(MessageContent.Image(photo))
        val preview = NativeMlsPushPreview(owner,
            preferences(true, messagesEnabled = false, groupsEnabled = true), FakeNetworkMonitor(),
            conversationPolicy = { MlsPushConversationPolicy(true, null) },
        ) { _, _, _, _, _ -> native }

        val openedPhoto = preview.open(chat, id, user, 7)
        assertEquals(MlsPushPreview.Preview.Media(MlsPushPreview.MediaKind.Photo,
            picture = photo.source as MediaSource.Remote), openedPhoto)
        assertFalse(openedPhoto.toString().contains((photo.source as MediaSource.Remote).key!!.key),
            "A local diagnostic must not print the sealed photo key")
        native = opened(MessageContent.Image(photo, caption = "Private caption"))
        assertEquals(MlsPushPreview.Preview.Media(MlsPushPreview.MediaKind.Photo,
            caption = "Private caption", picture = photo.source as MediaSource.Remote),
            preview.open(chat, id, user, 7))
        native = opened(MessageContent.Video(video))
        assertEquals(MlsPushPreview.Preview.Media(MlsPushPreview.MediaKind.Video, picture = poster),
            preview.open(chat, id, user, 7))
        native = opened(MessageContent.MultiImage(listOf(photo, secondPhoto)))
        assertEquals(MlsPushPreview.Preview.Media(MlsPushPreview.MediaKind.Photos,
            picture = photo.source as MediaSource.Remote), preview.open(chat, id, user, 7))
        native = opened(MessageContent.Sticker(StickerArt.Bundled("heart")))
        assertEquals(MlsPushPreview.Preview.Media(MlsPushPreview.MediaKind.Sticker,
            bundledStickerId = "heart"), preview.open(chat, id, user, 7))
        val uploadedSticker = source("webp", 6)
        val otherKinds = listOf(
            MessageContent.Audio(AudioAttachment(source("m4a", 3), durationMillis = 1000,
                sizeBytes = 71, mimeType = "audio/mp4")) to MlsPushPreview.MediaKind.Voice,
            MessageContent.AudioFile(AudioFileAttachment(source("mp3", 4), "song.mp3",
                sizeBytes = 71, mimeType = "audio/mpeg")) to MlsPushPreview.MediaKind.Audio,
            MessageContent.Document(DocumentAttachment(source("pdf", 5), "report.pdf",
                sizeBytes = 71, mimeType = "application/pdf")) to MlsPushPreview.MediaKind.Document,
            MessageContent.Sticker(StickerArt.Uploaded(ImageAttachment(uploadedSticker,
                sizeBytes = 71, mimeType = "image/webp"))) to MlsPushPreview.MediaKind.Sticker,
        )
        for ((content, kind) in otherKinds) {
            native = opened(content)
            assertEquals(MlsPushPreview.Preview.Media(kind,
                caption = when (kind) {
                    MlsPushPreview.MediaKind.Audio -> "song.mp3"
                    MlsPushPreview.MediaKind.Document -> "report.pdf"
                    else -> null
                },
                picture = if (kind == MlsPushPreview.MediaKind.Sticker) uploadedSticker else null),
                preview.open(chat, id, user, 7))
        }
        native = opened(MessageContent.Location(GeoPoint(41.2867, 36.33), "Samsun"))
        assertEquals(MlsPushPreview.Preview.Media(MlsPushPreview.MediaKind.Location, "Samsun"),
            preview.open(chat, id, user, 7))
        native = opened(MessageContent.Location(GeoPoint(41.2867, 36.33)))
        assertEquals(MlsPushPreview.Preview.Media(MlsPushPreview.MediaKind.Location),
            preview.open(chat, id, user, 7))
        val poll = requireNotNull(MlsPollContent.fromDraft(
            MessageDraft.Poll("Where next?", listOf("Samsun", "Istanbul"), multiple = false), clientId,
        ))
        native = opened(poll)
        assertEquals(MlsPushPreview.Preview.Media(MlsPushPreview.MediaKind.Poll, "Where next?"),
            preview.open(chat, id, user, 7))
        // A wrong recipient/order/owner or disabled preview still yields no media-kind hint.
        assertNull(preview.open(chat, id, user, 8))
        owner.userId.value = peer.value
        assertNull(preview.open(chat, id, user, 7))
    }

    @Test
    fun onlyVisibleAdminAuthenticatedTitleEventsCanNameAPush() {
        val clientId = "55555555-5555-5555-5555-555555555555"
        fun opened(content: MessageContent, admin: Boolean, hidden: Boolean = false) =
            MlsOpenedApplicationMessage(
                messageId = id.value, clientId = clientId, conversationId = chat.value,
                senderId = peer.value, senderDeviceId = "peer-installation", groupId = "signed-group",
                epoch = 1, createdAt = Instant.parse("2026-12-08T12:00:00Z"),
                content = SealedContent.encodeMls(content, SealedContent.Context(chat.value, clientId)),
                deliveryOrder = 7, senderWasGroupAdmin = admin, isHidden = hidden,
            )
        val title = MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", "Trusted native group",
        ))
        assertEquals("Trusted native group", opened(title, admin = true).pushGroupTitleOrNull(chat.value))
        assertNull(opened(title, admin = false).pushGroupTitleOrNull(chat.value))
        assertNull(opened(title, admin = true, hidden = true).pushGroupTitleOrNull(chat.value))
        assertNull(opened(MessageContent.Text("Not a title"), admin = true)
            .pushGroupTitleOrNull(chat.value))
    }

    @Test
    fun groupTitleComesOnlyFromNativeMetadataAfterCurrentConsent() = runTest {
        val owner = FakeLocalDataOwner(user.value)
        var titleReads = 0
        var nativeContent: MessageContent = MessageContent.Text("Private group message")
        val preview = NativeMlsPushPreview(owner, preferences(true), FakeNetworkMonitor(),
            conversationPolicy = { MlsPushConversationPolicy(isGroup = true, mutedUntil = null) },
            authenticatedGroupTitle = { conversation, recipient ->
                titleReads++
                assertEquals(chat.value, conversation)
                assertEquals(user.value, recipient)
                "Private group name"
            },
        ) { _, _, _, _, _ -> row("").copy(content = nativeContent) }
        val opened = preview.open(chat, id, user, 7)
        assertEquals(MlsPushPreview.Preview.Text("Private group message", "Private group name"), opened)
        assertFalse(opened.toString().contains("Private group"))
        nativeContent = MessageContent.Sticker(StickerArt.Bundled("heart"))
        assertEquals(MlsPushPreview.Preview.Media(MlsPushPreview.MediaKind.Sticker,
            bundledStickerId = "heart", groupTitle = "Private group name"),
            preview.open(chat, id, user, 7))
        assertEquals(2, titleReads)
        val noConsent = NativeMlsPushPreview(owner, preferences(false), FakeNetworkMonitor(),
            conversationPolicy = { MlsPushConversationPolicy(true, null) },
            authenticatedGroupTitle = { _, _ -> titleReads++; "Do not show" },
        ) { _, _, _, _, _ -> row("Do not show") }
        assertNull(noConsent.open(chat, id, user, 7))
        assertEquals(2, titleReads)
        val missingTitle = NativeMlsPushPreview(owner, preferences(true), FakeNetworkMonitor(),
            conversationPolicy = { MlsPushConversationPolicy(true, null) },
            authenticatedGroupTitle = { _, _ -> error("Locked native title index") },
        ) { _, _, _, _, _ -> row("Visible authenticated message") }
        assertEquals(MlsPushPreview.Preview.Text("Visible authenticated message"),
            missingTitle.open(chat, id, user, 7))
    }

    @Test
    fun unknownOrDisabledPreferencesNeverReadNativeContent() = runTest {
        for (allowed in listOf(null, false)) {
            var calls = 0
            val preview = NativeMlsPushPreview(
                FakeLocalDataOwner(user.value), preferences(allowed), FakeNetworkMonitor(),
                conversationPolicy = { MlsPushConversationPolicy(false, null) },
            ) { _, _, _, _, _ -> calls++; row("private") }
            assertNull(preview.open(chat, id, user, 7))
            assertEquals(0, calls)
        }
    }

    @Test
    fun theServerScopedConversationKindAndMuteControlCategoryPreviews() = runTest {
        val owner = FakeLocalDataOwner(user.value)
        var nativeReads = 0
        val groupAllowed = NativeMlsPushPreview(owner,
            preferences(true, messagesEnabled = false, groupsEnabled = true), FakeNetworkMonitor(),
            conversationPolicy = { MlsPushConversationPolicy(true, null) },
        ) { _, _, _, _, _ -> nativeReads++; row("Group private text") }
        assertEquals(MlsPushPreview.Preview.Text("Group private text"), groupAllowed.open(chat, id, user, 7))
        val groupOff = NativeMlsPushPreview(owner,
            preferences(true, messagesEnabled = true, groupsEnabled = false), FakeNetworkMonitor(),
            conversationPolicy = { MlsPushConversationPolicy(true, null) },
        ) { _, _, _, _, _ -> nativeReads++; row("Do not show") }
        assertNull(groupOff.open(chat, id, user, 7))
        val directOff = NativeMlsPushPreview(owner,
            preferences(true, messagesEnabled = false, groupsEnabled = true), FakeNetworkMonitor(),
            conversationPolicy = { MlsPushConversationPolicy(false, null) },
        ) { _, _, _, _, _ -> nativeReads++; row("Do not show") }
        assertNull(directOff.open(chat, id, user, 7))
        val muted = NativeMlsPushPreview(owner, preferences(true), FakeNetworkMonitor(),
            conversationPolicy = { MlsPushConversationPolicy(true,
                Instant.parse("2100-01-01T00:00:00Z")) },
        ) { _, _, _, _, _ -> nativeReads++; row("Do not show") }
        assertNull(muted.open(chat, id, user, 7))
        val unavailable = NativeMlsPushPreview(owner, preferences(true), FakeNetworkMonitor(),
            conversationPolicy = { null },
        ) { _, _, _, _, _ -> nativeReads++; row("Do not show") }
        assertNull(unavailable.open(chat, id, user, 7))
        assertEquals(1, nativeReads)
    }

    @Test
    fun mismatchedOrLegacyResultsCannotShowAProviderHint() = runTest {
        for (bad in listOf(
            row("private").copy(mlsDeliveryOrder = 8),
            row("private").copy(isNativeMls = false),
            row("private").copy(senderId = user),
            row("private").copy(id = MessageId("other-message")),
            row("private").copy(conversationId = ConversationId("other-chat")),
        )) {
            val preview = NativeMlsPushPreview(
                FakeLocalDataOwner(user.value), preferences(true), FakeNetworkMonitor(),
                conversationPolicy = { MlsPushConversationPolicy(false, null) },
            ) { _, _, _, _, _ -> bad }
            assertNull(preview.open(chat, id, user, 7))
        }
    }
}
