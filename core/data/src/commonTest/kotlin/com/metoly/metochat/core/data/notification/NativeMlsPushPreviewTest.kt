@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeNetworkMonitor
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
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
        assertEquals("Hello privately", preview.open(chat, id, user, 7))
        assertEquals(1, calls)
        owner.userId.value = peer.value
        assertNull(preview.open(chat, id, user, 7))
        assertEquals(1, calls)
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
        assertEquals("Group private text", groupAllowed.open(chat, id, user, 7))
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
