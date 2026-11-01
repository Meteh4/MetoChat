@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.usecase.UnfurlLinkUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.paging.SearchPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest

class MessageLinksTest {

    @Test
    fun `extractLinks preserves balanced parentheses and trims trailing sentence punctuation`() {
        val text = "Read (https://en.wikipedia.org/wiki/Kotlin_(programming_language)), then https://kotlinlang.org/docs/!"
        val spans = MessageLinks.extractLinks(text)

        assertEquals(
            listOf(
                MessageLinkSpan(
                    start = 6,
                    end = 65,
                    url = "https://en.wikipedia.org/wiki/Kotlin_(programming_language)",
                ),
                MessageLinkSpan(
                    start = 73,
                    end = 101,
                    url = "https://kotlinlang.org/docs/",
                ),
            ),
            spans,
        )
        assertEquals(
            "https://en.wikipedia.org/wiki/Kotlin_(programming_language)",
            MessageLinks.firstPreviewableUrl(text),
        )
    }

    @Test
    fun `userinfo credentials dangerous schemes private suffixes and IP literals are rejected`() {
        // Phishing userinfo spoofing (`bank.example` before `@evil.xyz`):
        assertNull(MessageLinks.sanitizeOpenableUrl("https://bank.example@evil.xyz/login"))
        assertTrue(MessageLinks.extractLinks("Phish: https://bank.example@evil.xyz/login").isEmpty())

        // Non-HTTP(S) schemes:
        assertNull(MessageLinks.sanitizeOpenableUrl("javascript:alert(1)"))
        assertNull(MessageLinks.sanitizeOpenableUrl("file:///etc/passwd"))
        assertNull(MessageLinks.sanitizeOpenableUrl("data:text/html,<script>alert(1)</script>"))

        // SSRF / internal targets never pass preflight preview eligibility:
        assertFalse(MessageLinks.isPreviewablePublicWebUrl("http://127.0.0.1/admin"))
        assertFalse(MessageLinks.isPreviewablePublicWebUrl("http://169.254.169.254/latest/meta-data/"))
        assertFalse(MessageLinks.isPreviewablePublicWebUrl("http://[::1]/secret"))
        assertFalse(MessageLinks.isPreviewablePublicWebUrl("https://localhost/test"))
        assertFalse(MessageLinks.isPreviewablePublicWebUrl("https://service.internal/v1"))
        assertFalse(MessageLinks.isPreviewablePublicWebUrl("https://kotlinlang.org:8443/docs"))
        assertTrue(MessageLinks.isPreviewablePublicWebUrl("https://www.kotlinlang.org/docs"))
    }

    @Test
    fun `sanitizePreview recomputes verified host strips bidi overrides and drops cleartext images`() {
        val raw = LinkPreview(
            url = "https://www.evil-phish.example/signin",
            domain = "trusted-bank.com",
            title = "Sign\u202E in\n\tnow",
            description = "  Verify   your\u200B account  ",
            siteName = "Trusted Bank",
            imageUrl = "http://insecure.evil-phish.example/banner.png",
        )

        val sanitized = MessageLinks.sanitizePreview(raw)

        assertEquals(
            LinkPreview(
                url = "https://www.evil-phish.example/signin",
                domain = "evil-phish.example",
                title = "Sign in now",
                description = "Verify your account",
                siteName = "Trusted Bank",
                imageUrl = null,
            ),
            sanitized,
        )
    }

    @Test
    fun `UnfurlLinkUseCase short-circuits private targets without calling repository`() = runTest {
        val requestedUrls = mutableListOf<String>()
        val repo = object : MessageRepository {
            override fun observeMessages(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>> = emptyFlow()
            override suspend fun loadOlderMessages(conversationId: ConversationId): EmptyResult<MessageError> = AppResult.Success(Unit)
            override fun sendMessage(conversationId: ConversationId, draft: MessageDraft, replyTo: ReplyPreview?) = Unit
            override fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId) = Unit
            override fun discardMessage(conversationId: ConversationId, clientId: ClientMessageId) = Unit
            override suspend fun editMessage(messageId: MessageId, text: String?): EmptyResult<MessageError> = AppResult.Success(Unit)
            override suspend fun deleteMessageForEveryone(messageId: MessageId): EmptyResult<MessageError> = AppResult.Success(Unit)
            override suspend fun deleteMessagesForMe(messageIds: List<MessageId>): EmptyResult<MessageError> = AppResult.Success(Unit)
            override suspend fun setReaction(messageId: MessageId, emoji: String?): EmptyResult<MessageError> = AppResult.Success(Unit)
            override suspend fun setStarred(messageId: MessageId, starred: Boolean): EmptyResult<MessageError> = AppResult.Success(Unit)
            override suspend fun voteOnPoll(conversationId: ConversationId, messageId: MessageId, optionIds: List<String>): EmptyResult<MessageError> = AppResult.Success(Unit)
            override suspend fun storedMessage(messageId: MessageId): Message? = null
            override suspend fun forwardMessage(sourceMessageId: MessageId, targetConversationId: ConversationId): EmptyResult<MessageError> = AppResult.Success(Unit)
            override suspend fun loadStarredMessages(before: MessageCursor?): AppResult<List<Message>, MessageError> = AppResult.Success(emptyList())
            override suspend fun searchMessages(conversationId: ConversationId, query: String, after: MessageCursor?): AppResult<SearchPage<Message, MessageCursor>, MessageError> = AppResult.Success(SearchPage(items = emptyList()))
            override suspend fun unfurlLink(url: String, conversationId: ConversationId?): AppResult<LinkPreview?, MessageError> {
                requestedUrls += url
                return AppResult.Success(LinkPreview(url = url, domain = "kotlinlang.org", title = "Kotlin"))
            }
        }

        val useCase = UnfurlLinkUseCase(repo)
        assertEquals(AppResult.Success(null), useCase("http://127.0.0.1:8080/internal"))
        assertTrue(requestedUrls.isEmpty())

        val valid = useCase("https://kotlinlang.org")
        assertEquals(listOf("https://kotlinlang.org"), requestedUrls)
        assertEquals("Kotlin", (valid as AppResult.Success).data?.title)
    }

    @Test
    fun `internationalized Unicode and Punycode domains are accepted while fullwidth delimiter spoofing is blocked`() {
        assertEquals(
            "https://münchen.de/rathaus",
            MessageLinks.firstPreviewableUrl("Visit https://münchen.de/rathaus!"),
        )
        assertEquals(
            "https://örnek.com.tr/haber",
            MessageLinks.firstPreviewableUrl("Haber: https://örnek.com.tr/haber."),
        )
        assertTrue(MessageLinks.isPreviewablePublicWebUrl("https://xn--mnchen-3ya.de/rathaus"))

        // Fullwidth dot / fullwidth `@` homograph authority attacks must be rejected:
        assertNull(MessageLinks.sanitizeOpenableUrl("https://127\u30020\u30020\u30021/admin"))
        assertNull(MessageLinks.sanitizeOpenableUrl("https://bank.example\uFF20evil.example/login"))
    }
}
