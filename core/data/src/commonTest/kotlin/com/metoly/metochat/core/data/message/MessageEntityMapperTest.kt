@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class MessageEntityMapperTest {

    private fun message(mentions: List<UserId>) = Message(
        id = MessageId("message-1"),
        clientId = ClientMessageId("client-1"),
        conversationId = ConversationId("conversation"),
        senderId = UserId("peer"),
        content = MessageContent.Text("Morning @Ada Lovelace"),
        sentAt = Instant.parse("2026-10-08T10:00:00Z"),
        mentions = mentions,
    )

    @Test
    fun mentionsSurviveTheLocalCopy() {
        val mentions = listOf(UserId("ada"), UserId("grace"))

        assertEquals(mentions, message(mentions).toEntity().toDomain().mentions)
    }

    @Test
    fun aMessageWithoutMentionsStoresAndReadsNone() {
        val entity = message(emptyList()).toEntity()

        assertNull(entity.mentionsJson)
        assertEquals(emptyList<UserId>(), entity.toDomain().mentions)
    }

    @Test
    fun linkPreviewSurvivesLocalEntityRoundTrip() {
        val preview = LinkPreview(
            url = "https://github.com/",
            domain = "github.com",
            title = "GitHub",
            description = "Build software together.",
            siteName = "GitHub.com",
            imageUrl = "https://github.githubassets.com/assets/campaign-social.png",
        )
        val roundTripped = message(emptyList()).copy(linkPreview = preview).toEntity().toDomain()

        assertEquals(
            preview.copy(siteName = null), // duplicate siteName matching domain is normalized away
            roundTripped.linkPreview,
        )
    }
}
