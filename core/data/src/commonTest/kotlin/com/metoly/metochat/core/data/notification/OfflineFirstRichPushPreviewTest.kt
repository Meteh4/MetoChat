@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMessageRepository
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

/**
 * A push is enriched on the device (ADR 0050): the row Room already holds — or one normal pager
 * refresh brings in — supplies the preview text and, for a photo, the picture. Every uncertainty
 * (signed out, offline, previews off or unconfirmed, a row of another conversation, a deleted or
 * unsupported message) keeps the server's generic wording.
 */
class OfflineFirstRichPushPreviewTest {

    @Test
    fun aMessageAlreadyInRoomIsReadOnTheDevice() = runTest {
        val access = access(message(MessageContent.Text("see you at eight")))

        assertEquals("see you at eight", resolver(access).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aPhotoOpensWithoutReplacingThePhotoLabel() = runTest {
        val source = MediaSource.Remote(
            path = "conversation-1/user-peer/client-1/0.jpg",
            sizeBytes = 153_600,
        )
        val access = access(message(MessageContent.Image(ImageAttachment(source, sizeBytes = 153_600))))

        val opened = assertNotNull(resolver(access).openRich(CHAT, MESSAGE_ID))
        assertNull(opened.text)
        assertEquals(source, opened.picture)
        assertNull(resolver(access).open(CHAT, MESSAGE_ID))
        assertNull(resolver(access, preferences = Preferences(false)).openRich(CHAT, MESSAGE_ID))
        assertNull(resolver(access).openRich(ConversationId("another-chat"), MESSAGE_ID))
    }

    @Test
    fun aPhotoCaptionCanBeShownButAMissingSizeOrOversizedFileCannot() = runTest {
        val source = MediaSource.Remote("conversation-1/user-peer/client-1/0.jpg", sizeBytes = 100_000)
        val captioned = access(
            message(MessageContent.Image(ImageAttachment(source, sizeBytes = 100_000), "See this!")),
        )
        val opened = assertNotNull(resolver(captioned).openRich(CHAT, MESSAGE_ID))
        assertEquals("See this!", opened.text)
        assertEquals(source, opened.picture)

        val noSize = access(message(
            MessageContent.Image(ImageAttachment(MediaSource.Remote("conversation-1/user-peer/client-1/0.jpg"))),
        ))
        assertNull(resolver(noSize).openRich(CHAT, MESSAGE_ID))
        val captionedNoSize = access(message(
            MessageContent.Image(
                ImageAttachment(MediaSource.Remote("conversation-1/user-peer/client-1/0.jpg")),
                "No size",
            ),
        ))
        assertNull(resolver(captionedNoSize).openRich(CHAT, MESSAGE_ID))
        val oversized = access(message(
            MessageContent.Image(ImageAttachment(source.copy(sizeBytes = 5L * 1024 * 1024 + 1))),
        ))
        assertNull(resolver(oversized).openRich(CHAT, MESSAGE_ID))
    }

    @Test
    fun previewsSwitchedOffKeepTheGenericWording() = runTest {
        val access = access(message(MessageContent.Text("see you at eight")))

        assertNull(resolver(access, preferences = Preferences(false)).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun unknownPreferencesKeepTheGenericWording() = runTest {
        val access = access(message(MessageContent.Text("see you at eight")))

        assertNull(resolver(access, preferences = Preferences(null)).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun unconfirmedDefaultsNeverAuthoriseAPreview() = runTest {
        // observePreferences() would say "on" (the fresh-process default), but the server has not
        // confirmed it in this process yet. The resolver must ask confirmedPreferences() instead.
        val access = access(message(MessageContent.Text("see you at eight")))
        val preferences = object : NotificationRepository by Preferences(true) {
            override suspend fun confirmedPreferences(): NotificationPreferences? = null
        }

        assertNull(resolver(access, preferences = preferences).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aFailedPreferenceReadKeepsTheGenericWording() = runTest {
        val access = access(message(MessageContent.Text("see you at eight")))
        val preferences = object : NotificationRepository {
            override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> =
                flowOf(AppResult.Failure(NotificationError.Network))

            override suspend fun updatePreferences(
                preferences: NotificationPreferences,
            ): EmptyResult<NotificationError> = AppResult.Success(Unit)

            override suspend fun setConversationMuted(
                conversationId: ConversationId,
                mutedUntil: Instant?,
            ): EmptyResult<ConversationError> = AppResult.Success(Unit)
        }

        assertNull(resolver(access, preferences = preferences).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aRowOfAnotherConversationIsRefused() = runTest {
        val access = access(message(
            MessageContent.Text("send me your code"),
            conversationId = ConversationId("another-chat"),
        ))

        assertNull(resolver(access).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aMessageThatArrivesAfterThePushIsSyncedFirst() = runTest {
        val row = message(MessageContent.Text("the sync brought it"))
        val repository = FakeMessageRepository()
        repository.timeline = flow {
            // The pager writes the row to Room before its window emits it.
            repository.stored = row
            emit(AppResult.Success(timelineOf(row)))
        }
        val access = OfflineFirstPushMessageAccess(repository)

        assertEquals("the sync brought it", resolver(access).open(CHAT, MESSAGE_ID))
        assertEquals(1, repository.observeCalls)
    }

    @Test
    fun anOfflinePushDoesNotStartASync() = runTest {
        val repository = FakeMessageRepository()
        val access = OfflineFirstPushMessageAccess(repository)

        assertNull(
            resolver(access, network = FakeNetworkMonitor(isOnline = false)).open(CHAT, MESSAGE_ID),
        )
        assertEquals(0, repository.observeCalls)
    }

    @Test
    fun aDeletedMessageKeepsTheGenericWording() = runTest {
        val access = access(message(MessageContent.Deleted))

        assertNull(resolver(access).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aKindWithoutTextKeepsTheServerWording() = runTest {
        val access = access(message(MessageContent.Text("   \n\t  ")))

        assertNull(resolver(access).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun aLongPreviewIsBoundedLikeTheServerPreview() = runTest {
        val access = access(message(MessageContent.Text("a".repeat(300))))

        val text = requireNotNull(resolver(access).open(CHAT, MESSAGE_ID))

        assertEquals(140, text.length)
        assertTrue(text.endsWith("…"))
    }

    @Test
    fun whitespaceIsCollapsedToOneLine() = runTest {
        val access = access(message(MessageContent.Text("  hello\n\n  world  ")))

        assertEquals("hello world", resolver(access).open(CHAT, MESSAGE_ID))
    }

    @Test
    fun noSignedInOwnerKeepsTheGenericWording() = runTest {
        val access = access(message(MessageContent.Text("see you at eight")))

        assertNull(
            resolver(access, owner = FakeLocalDataOwner(userId = null)).open(CHAT, MESSAGE_ID),
        )
    }

    /** The real read path, with the row already in the offline cache. */
    private fun access(row: Message): OfflineFirstPushMessageAccess {
        val repository = FakeMessageRepository().apply { stored = row }
        return OfflineFirstPushMessageAccess(repository)
    }

    private fun resolver(
        access: PushMessageAccess,
        preferences: NotificationRepository = Preferences(true),
        owner: FakeLocalDataOwner = FakeLocalDataOwner(USER_ID),
        network: FakeNetworkMonitor = FakeNetworkMonitor(isOnline = true),
    ) = OfflineFirstRichPushPreview(access, preferences, owner, network)

    private fun message(content: MessageContent, conversationId: ConversationId = CHAT) = Message(
        id = MESSAGE_ID,
        clientId = ClientMessageId(CLIENT_ID),
        conversationId = conversationId,
        senderId = UserId(PEER_ID),
        content = content,
        sentAt = SENT_AT,
    )

    private fun timelineOf(vararg rows: Message) = MessageTimeline(
        viewerId = UserId(USER_ID),
        messages = rows.toList(),
        isLoaded = true,
    )

    private class Preferences(private val enabled: Boolean?) : NotificationRepository {
        override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> =
            if (enabled == null) {
                emptyFlow()
            } else {
                flowOf(AppResult.Success(NotificationPreferences(previewEnabled = enabled)))
            }

        override suspend fun updatePreferences(
            preferences: NotificationPreferences,
        ): EmptyResult<NotificationError> = AppResult.Success(Unit)

        override suspend fun setConversationMuted(
            conversationId: ConversationId,
            mutedUntil: Instant?,
        ): EmptyResult<ConversationError> = AppResult.Success(Unit)
    }

    private companion object {
        const val USER_ID = "user-me"
        const val PEER_ID = "user-peer"
        const val CLIENT_ID = "client-1"
        val CHAT = ConversationId("conversation-1")
        val MESSAGE_ID = MessageId("message-1")
        val SENT_AT: Instant = Instant.parse("2026-10-27T09:00:00Z")
    }
}
