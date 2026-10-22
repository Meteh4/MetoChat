package com.metoly.metochat

import com.metoly.metochat.core.model.media.LocalFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlinx.serialization.json.Json

class IncomingSharesTest {
    private val file = IncomingFile(LocalFile("/cache/a.png", "a.png", 42, "image/png"))

    @Test
    fun queueNeverReplacesEarlierShareAndHandlesCancellation() {
        val inbox = IncomingShareInbox()
        inbox.submit(IncomingShare("  "))
        assertTrue(inbox.pending.value.isEmpty())
        val first = IncomingShare("one", listOf(file), id = "one")
        val second = IncomingShare("two", id = "two")
        inbox.submit(first)
        inbox.submit(first)
        inbox.submit(second)
        assertEquals(listOf(first, second), inbox.pending.value)
        inbox.start("one")
        assertEquals(setOf("one"), inbox.inTransit.value)
        inbox.finish("one")
        assertEquals(listOf(second), inbox.pending.value)
        inbox.submit(first)
        assertEquals(listOf(second), inbox.pending.value)
    }

    @Test
    fun corruptNativeReceiptIsNotAcknowledged() {
        assertFalse(receiveIncomingShare("not json"))
        assertFalse(receiveIncomingShare("""{"id":"../evil","text":"x","files":[]}"""))
    }

    @Test
    fun iosHandoffJsonKeepsAttachmentMetadata() {
        val share = IncomingShare("a link", listOf(file), rejectedCount = 2, id = "one")
        assertEquals(share, Json.decodeFromString<IncomingShare>(Json.encodeToString(share)))
    }
}
