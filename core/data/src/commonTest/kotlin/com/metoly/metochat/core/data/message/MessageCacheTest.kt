package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Message `n` is sent at second `n`, so a higher number is newer. */
internal fun message(n: Int, sender: String = "peer"): Message = Message(
    id = MessageId("00000000-0000-0000-0000-${n.toString().padStart(12, '0')}"),
    clientId = ClientMessageId("client-$n"),
    conversationId = ConversationId("conversation"),
    senderId = UserId(sender),
    content = MessageContent.Text("Message $n"),
    sentAt = Instant.fromEpochSeconds(n.toLong()),
)

/** Messages [from] down to [to], newest first. */
internal fun messages(from: Int, to: Int): List<Message> = (from downTo to).map { message(it) }

class MessageCacheTest {

    private val pageSize = 3

    @Test
    fun firstLoadOfAShortConversationHasNothingOlder() {
        val cache = MessageCache().mergeNewest(messages(2, 1), pageSize)

        assertEquals(messages(2, 1), cache.messages)
        assertFalse(cache.hasOlder)
        assertTrue(cache.isLoaded)
    }

    @Test
    fun firstLoadOfAFullPageMayHaveOlder() {
        val cache = MessageCache().mergeNewest(messages(10, 8), pageSize)

        assertTrue(cache.hasOlder)
    }

    @Test
    fun refreshKeepsConnectedOlderPages() {
        val loaded = MessageCache(messages = messages(10, 5), hasOlder = true, isLoaded = true)

        val refreshed = loaded.mergeNewest(messages(11, 9), pageSize)

        assertEquals(messages(11, 5), refreshed.messages)
        assertTrue(refreshed.hasOlder)
    }

    @Test
    fun refreshAfterAGapRestartsFromThePage() {
        val loaded = MessageCache(messages = messages(5, 1), hasOlder = false, isLoaded = true)

        val refreshed = loaded.mergeNewest(messages(20, 18), pageSize)

        assertEquals(messages(20, 18), refreshed.messages)
        assertTrue(refreshed.hasOlder)
    }

    @Test
    fun detachedCacheDoesNotKeepOlderMessagesItCannotVouchFor() {
        val detached = MessageCache(messages = messages(10, 8), hasOlder = true, isLoaded = true).detached(pageSize)

        // 9 and 8 are inside the page range; nothing older than the page survives.
        val refreshed = detached.mergeNewest(messages(12, 10), pageSize)

        assertEquals(messages(12, 10), refreshed.messages)
        assertTrue(refreshed.hasOlder)
    }

    @Test
    fun messagesConfirmedAfterThePageWasReadSurviveTheRefresh() {
        val withSent = MessageCache(messages = messages(3, 1), isLoaded = true).insert(message(5, sender = "me"))

        val refreshed = withSent.mergeNewest(messages(4, 1), pageSize = 50)

        assertEquals(listOf(message(5, sender = "me")) + messages(4, 1), refreshed.messages)
        assertFalse(refreshed.hasOlder)
    }

    @Test
    fun emptyConversationKeepsJustSentMessages() {
        val cache = MessageCache().insert(message(1, sender = "me")).mergeNewest(emptyList(), pageSize)

        assertEquals(listOf(message(1, sender = "me")), cache.messages)
        assertTrue(cache.isLoaded)
        assertFalse(cache.hasOlder)
    }

    @Test
    fun appendOlderAddsThePageAndDetectsTheEnd() {
        val loaded = MessageCache(messages = messages(10, 8), hasOlder = true, isLoaded = true)

        val appended = loaded.appendOlder(message(8).id, messages(7, 6), pageSize)

        assertEquals(messages(10, 6), appended.messages)
        assertFalse(appended.hasOlder)
    }

    @Test
    fun appendOlderIsIgnoredWhenTheCacheChangedMeanwhile() {
        val restarted = MessageCache(messages = messages(30, 28), hasOlder = true, isLoaded = true)

        assertSame(restarted, restarted.appendOlder(message(8).id, messages(7, 5), pageSize))
    }

    @Test
    fun insertKeepsOrderAndIgnoresDuplicates() {
        val cache = MessageCache(messages = listOf(message(3), message(1)), isLoaded = true)

        val inserted = cache.insert(message(2)).insert(message(2))

        assertEquals(messages(3, 1), inserted.messages)
    }

    @Test
    fun sameInstantIsOrderedByIdLikeTheDatabase() {
        val older = message(1).copy(id = MessageId("00000000-0000-0000-0000-00000000000a"))
        val newer = message(1).copy(id = MessageId("00000000-0000-0000-0000-00000000000b"))

        assertEquals(listOf(newer, older), listOf(older, newer).sortedWith(NewestFirst))
    }

    @Test
    fun detachedKeepsOnlyTheNewestPage() {
        val cache = MessageCache(messages = messages(10, 1), hasOlder = false, isLoaded = true).detached(pageSize)

        assertEquals(messages(10, 8), cache.messages)
        assertTrue(cache.hasOlder)
        assertFalse(cache.isLoaded)
    }
}
