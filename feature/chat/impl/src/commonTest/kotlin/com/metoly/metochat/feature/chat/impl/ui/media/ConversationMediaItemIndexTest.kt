@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.ConversationMediaItem
import com.metoly.metochat.core.model.message.ImageAttachment
import com.metoly.metochat.core.model.message.MediaFile
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class ConversationMediaItemIndexTest {

    private val sentAt = Instant.parse("2026-10-09T12:00:00Z")

    private fun item(clientId: String, position: Int = 0) = ConversationMediaItem(
        clientId = ClientMessageId(clientId),
        position = position,
        fileCount = 1,
        file = MediaFile.Photo(ImageAttachment(MediaSource.Remote("$clientId-$position.jpg"))),
        senderId = UserId("me"),
        sentAt = sentAt,
    )

    private class CountingItems(private val delegate: List<ConversationMediaItem>) : AbstractList<ConversationMediaItem>() {
        var reads = 0
        override val size: Int get() = delegate.size
        override fun get(index: Int): ConversationMediaItem {
            reads++
            return delegate[index]
        }
    }

    @Test
    fun indexesStartAndCurrentPageKeysOncePerItemsList() {
        val items = CountingItems(
            listOf(item("a"), item("album", 1), item("b")) + (0 until 61).map { item("tail$it") },
        )
        val index = ConversationMediaItemIndex()

        assertEquals(1, index.indexOf(items, "album:1"))
        assertEquals(64, items.reads)
        items.reads = 0

        assertEquals(2, index.indexOf(items, "b:0"))
        assertEquals(0, items.reads)
        assertEquals("album:1", index.item(items, "album:1")?.key)
        assertEquals(1, items.reads)
    }

    @Test
    fun aNewItemsReferenceRebuildsIndicesForPrependedMedia() {
        val index = ConversationMediaItemIndex()
        val tail = (0 until 40).map { item("tail$it") }
        val original = listOf(item("a"), item("b")) + tail
        val prepended = listOf(item("new"), item("a"), item("b")) + tail

        assertEquals(1, index.indexOf(original, "b:0"))
        assertEquals(2, index.indexOf(prepended, "b:0"))
        assertEquals(0, index.indexOf(prepended, "new:0"))
    }

    @Test
    fun missingKeysRemainMissingAndCannotReturnAStaleItem() {
        val index = ConversationMediaItemIndex()
        val first = listOf(item("a"))
        val second = listOf(item("b"))

        assertNull(index.item(first, "missing:0"))
        assertNull(index.item(second, "a:0"))
        assertEquals("b:0", index.item(second, "b:0")?.key)
    }
}
