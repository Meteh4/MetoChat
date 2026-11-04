@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PushPayloadTest {
    private val conversation = "11111111-1111-1111-1111-111111111111"
    private val message = "22222222-2222-2222-2222-222222222222"

    @Test
    fun mlsPayloadCanNeverRenderOrFetchUntrustedPreviewAndMediaFields() {
        val original = PushPayload(mapOf(
            "type" to "mention", "protocol" to "mls", "conversation_id" to conversation,
            "message_id" to message, "conversation_kind" to "group",
            "title" to "Private group", "conversation_title" to "Private group",
            "body" to "private message", "preview" to "private message",
            "sender_id" to "someone", "sender_name" to "Private sender",
            "sender_avatar_url" to "https://example.com/avatar", "conversation_photo_path" to "raw-photo",
            "attachment_path" to "raw-attachment", "sticker_id" to "heart",
            "deep_link" to "https://example.com/open?secret=private", "badge" to "10001",
            "sent_at" to "1712345678000", "delivery_order" to "42",
            "recipient_id" to conversation,
            "read_delivery_order" to "9999999999999999999999",
        ))
        val safe = original.genericMls("MetoChat", "New message")

        assertTrue(safe.isMls)
        assertFalse(safe.isMention)
        assertEquals(PushPayload.TYPE_MESSAGE, safe.type)
        assertEquals("MetoChat", safe.title)
        assertEquals("MetoChat", safe.senderName)
        assertEquals("New message", safe.body)
        assertEquals("New message", safe.preview)
        assertEquals(conversation, safe.conversationId)
        assertEquals(message, safe.messageId)
        assertEquals(42L, safe.deliveryOrder)
        assertEquals(conversation, safe.mlsRecipientId)
        assertNull(safe.readDeliveryOrder)
        assertTrue(safe.isGroup)
        assertEquals("metochat://chat/$conversation", safe.deepLink)
        assertEquals(1712345678000L, safe.sentAtMillis)
        assertNull(safe.badge)
        assertNull(safe.senderId)
        assertNull(safe.senderAvatarUrl)
        assertNull(safe.conversationTitle)
        assertEquals("Private native group", safe.withLocalGroupTitle("Private native group").conversationTitle)
        assertNull(safe.withLocalGroupTitle("Private native group")
            .genericMls("MetoChat", "New message").conversationTitle,
            "A later provider sanitization must strip even a previously opened local title")
        assertNull(safe.conversationPhotoPath)
        assertNull(safe.attachmentPath)
        assertNull(safe.stickerId)
        assertNull(safe.friendshipId)
        assertNull(safe.messageKind)
    }

    @Test
    fun onlyLocallyOpenedMlsTextSurvivesProviderSanitizationForTheCurrentOwner() {
        val raw = PushPayload(mapOf(
            "type" to "message", "protocol" to "mls",
            "conversation_id" to conversation, "message_id" to message,
            "recipient_id" to conversation, "delivery_order" to "42",
            "preview" to "forged provider preview", "body" to "forged provider body",
            "title" to "forged group", "sender_name" to "forged sender",
            "sender_avatar_url" to "https://example.com/forged.png",
        ))
        val shown = raw.forNotification("MetoChat", "New message", conversation, "Native text")
        assertEquals("Native text", shown.preview)
        assertEquals("New message", shown.body)
        assertEquals("MetoChat", shown.title)
        assertNull(shown.senderAvatarUrl)
        assertEquals("New message", raw.forNotification(
            "MetoChat", "New message", "another-user", "Native text",
        ).preview)
        assertEquals("New message", raw.forNotification(
            "MetoChat", "New message", null, "Native text",
        ).preview)
        assertEquals("New message", PushPayload(mapOf(
            "type" to "message", "protocol" to "mls",
            "recipient_id" to conversation, "message_id" to message,
            "conversation_id" to conversation,
        )).forNotification("MetoChat", "New message", conversation, "Native text").preview)
        val legacy = PushPayload(mapOf("type" to "message", "preview" to "original"))
        assertSame(legacy, legacy.forNotification("MetoChat", "New message", null, "ignored"))
    }

    @Test
    fun mlsGenericAndDeferredUpdateKeepTheSameTimestampWhenProviderOmittedIt() {
        val raw = PushPayload(mapOf(
            "protocol" to "mls", "type" to "message", "conversation_kind" to "group",
            "recipient_id" to conversation, "conversation_id" to conversation,
            "message_id" to message, "delivery_order" to "17",
        ))
        val quick = raw.genericMls("MetoChat", "New message")
        val later = quick.forNotification("MetoChat", "New message", conversation, "Photo")
        assertTrue(quick.sentAtMillis > 0)
        assertEquals(quick.sentAtMillis, later.sentAtMillis)
        assertTrue(later.isGroup)
        assertEquals("Photo", later.preview)
    }

    @Test
    fun panelActionsRejectOldAccountMessageOrderAndLegacyPendingIntents() {
        val safe = PushPayload(mapOf(
            "type" to "message", "protocol" to "mls", "conversation_id" to conversation,
            "message_id" to message, "recipient_id" to conversation, "delivery_order" to "42",
        )).genericMls("MetoChat", "New message")
        val thread = requireNotNull(ConversationThread.of(safe))
        val action = MlsNotificationActionBoundary(conversation, conversation, message, 42)
        assertTrue(action.matches(thread, conversation))
        assertFalse(action.matches(thread, null))
        assertFalse(action.matches(thread, "different-account"))
        assertFalse(MlsNotificationActionBoundary("different-account", conversation, message, 42)
            .matches(thread, conversation))
        assertFalse(MlsNotificationActionBoundary(conversation, conversation, "different-message", 42)
            .matches(thread, conversation))
        assertFalse(MlsNotificationActionBoundary(conversation, conversation, message, 41)
            .matches(thread, conversation))
        assertFalse(MlsNotificationActionBoundary(conversation, conversation, message, 0)
            .matches(thread, conversation))
        assertFalse(MlsNotificationActionBoundary(conversation, "different-conversation", message, 42)
            .matches(thread, conversation))
        assertFalse(action.matches(null, conversation))
        val legacy = ConversationThread(conversation, isGroup = false, title = null,
            deepLink = "metochat://chat/$conversation", lastMessageId = message)
        assertFalse(action.matches(legacy, conversation))
    }

    @Test
    fun firstReleaseChatAlertsRejectMissingOrUnknownProtocolMarkers() {
        for (type in listOf(PushPayload.TYPE_MESSAGE, PushPayload.TYPE_MENTION)) {
            assertFalse(PushPayload(mapOf("type" to type, "body" to "provider text"))
                .mayShowInFirstRelease())
            assertFalse(PushPayload(mapOf("type" to type, "protocol" to "unknown"))
                .mayShowInFirstRelease())
            assertTrue(PushPayload(mapOf("type" to type, "protocol" to "mls"))
                .mayShowInFirstRelease())
        }
        assertTrue(PushPayload(mapOf("type" to PushPayload.TYPE_FRIEND_REQUEST))
            .mayShowInFirstRelease())
    }

    @Test
    fun remoteReadAndMlsAlertOrdersMustBePositiveAndFitALong() {
        val read = PushPayload(mapOf("type" to "conversation_read", "protocol" to "mls",
            "conversation_id" to conversation, "read_delivery_order" to "8"))
        assertTrue(read.isMls)
        assertEquals(8L, read.readDeliveryOrder)
        assertNull(PushPayload(mapOf("read_delivery_order" to "0")).readDeliveryOrder)
        assertNull(PushPayload(mapOf("read_delivery_order" to "-2")).readDeliveryOrder)
        assertNull(PushPayload(mapOf("delivery_order" to "1e100")).deliveryOrder)
        assertNull(PushPayload(mapOf("delivery_order" to "18446744073709551616")).deliveryOrder)
    }

    @Test
    fun aMalformedMlsRoutingIdCannotBecomeADeepLinkAndLegacyMessagesAreUntouched() {
        val invalid = PushPayload(mapOf("protocol" to "mls", "type" to "friend_request",
            "conversation_id" to "../../another-chat", "deep_link" to "https://example.com",
            "recipient_id" to "not-an-owner"))
        val safe = invalid.genericMls("MetoChat", "New message")
        assertNull(safe.conversationId)
        assertNull(safe.deepLink)
        assertNull(safe.mlsRecipientId)
        assertEquals(PushPayload.TYPE_MESSAGE, safe.type)

        val legacy = PushPayload(mapOf("type" to "message", "preview" to "legacy text"))
        assertSame(legacy, legacy.genericMls("MetoChat", "New message"))
    }
}
