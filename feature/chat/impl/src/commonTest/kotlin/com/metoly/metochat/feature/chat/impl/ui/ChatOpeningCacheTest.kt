@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMessageRepository
import kotlin.test.assertNotSame
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

class ChatOpeningCacheTest {

    private val conversationId = ConversationId("conversation")
    private var userId: String? = "me"
    private val cache = ChatOpeningCache(currentUserId = { userId })

    @Test
    fun aWarmOpeningGetsTheLastRenderableState() {
        val messages = MessagesState(isLoaded = true, viewerId = "me")
        cache.put(conversationId, messages)

        assertSame(messages, cache.initialMessages(conversationId))
    }

    @Test
    fun anAccountSwitchDropsThePreviousUsersSnapshots() {
        cache.put(conversationId, MessagesState(isLoaded = true, viewerId = "me"))

        userId = "other"
        assertNull(cache.initialMessages(conversationId))

        // Switching back does not resurrect data already dropped by the other account's read.
        userId = "me"
        assertNull(cache.initialMessages(conversationId))
    }

    @Test
    fun signingOutDropsTheSnapshots() {
        cache.put(conversationId, MessagesState(isLoaded = true, viewerId = "me"))

        userId = null

        assertNull(cache.initialMessages(conversationId))
        userId = "me"
        assertNull(cache.initialMessages(conversationId))
    }
    @Test
    fun chatAndSearchShareTheSameCiphertextCacheWithinTheAccount() {
        val decrypt = DecryptMessageUseCase(CryptoPlatform(), FakeMessageRepository())
        assertSame(cache.timelineOpener(conversationId, decrypt), cache.timelineOpener(conversationId, decrypt))
    }

    @Test
    fun signedOutOrSwitchedAccountsCannotReuseTheOpenedCiphertextCache() {
        val decrypt = DecryptMessageUseCase(CryptoPlatform(), FakeMessageRepository())
        val first = cache.timelineOpener(conversationId, decrypt)
        userId = null
        cache.initialMessages(conversationId)
        userId = "me"
        val second = cache.timelineOpener(conversationId, decrypt)
        assertNotSame(first, second)
        userId = "other"
        assertNotSame(second, cache.timelineOpener(conversationId, decrypt))
    }

    @Test
    fun openedCiphertextCachesAreBoundedByTheRecentConversationLimit() {
        val bounded = ChatOpeningCache(currentUserId = { "me" }, maxEntries = 1)
        val decrypt = DecryptMessageUseCase(CryptoPlatform(), FakeMessageRepository())
        val first = bounded.timelineOpener(conversationId, decrypt)
        bounded.timelineOpener(ConversationId("another"), decrypt)
        assertNotSame(first, bounded.timelineOpener(conversationId, decrypt))
    }
}
