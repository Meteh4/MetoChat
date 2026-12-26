@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.paging

import com.metoly.metochat.core.data.local.LocalJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PageKeysTest {

    @Test
    fun newestFirstOrdersByTimeThenIdDescending() {
        val keys = listOf(TimeKey(1, "a"), TimeKey(2, "a"), TimeKey(2, "b"))

        assertEquals(listOf(TimeKey(2, "b"), TimeKey(2, "a"), TimeKey(1, "a")), keys.sortedWith(NewestFirst))
    }

    @Test
    fun pinnedConversationsLeadTheListThenTheNewestActivity() {
        val pinnedOlder = ConversationKey(pinned = true, micros = 1, id = "a")
        val pinnedNewer = ConversationKey(pinned = true, micros = 5, id = "b")
        val unpinnedNewest = ConversationKey(pinned = false, micros = 9, id = "c")
        val unpinnedOlder = ConversationKey(pinned = false, micros = 2, id = "d")

        assertEquals(
            listOf(pinnedNewer, pinnedOlder, unpinnedNewest, unpinnedOlder),
            listOf(unpinnedOlder, pinnedOlder, unpinnedNewest, pinnedNewer).sortedWith(PinnedFirstNewest),
        )
    }

    @Test
    fun conversationKeyWrittenBeforeThePinStillDecodes() {
        // The paging state of an older install has no `pinned` field: it reads as unpinned.
        val decoded = LocalJson.decodeFromString(ConversationKey.serializer(), """{"micros":5,"id":"chat"}""")

        assertEquals(ConversationKey(pinned = false, micros = 5, id = "chat"), decoded)
    }

    @Test
    fun byNameOrdersBySortKeyThenIdAscending() {
        val keys = listOf(NameKey("b", "1"), NameKey("a", "2"), NameKey("a", "1"))

        assertEquals(listOf(NameKey("a", "1"), NameKey("a", "2"), NameKey("b", "1")), keys.sortedWith(ByName))
    }

    @Test
    fun namesCompareByCodePointLikeSqliteAndPostgres() {
        // U+1F600 (emoji, a surrogate pair in UTF-16) is above U+FFFD in UTF-8 byte order.
        assertTrue(compareCodePoints("\uFFFD", "\uD83D\uDE00") < 0)
        assertTrue(compareCodePoints("\uD83D\uDE00", "\uFFFD") > 0)
        assertTrue(compareCodePoints("ali", "alia") < 0)
        assertTrue(compareCodePoints("Z", "a") < 0)
        assertEquals(0, compareCodePoints("ayşe", "ayşe"))
    }
}
