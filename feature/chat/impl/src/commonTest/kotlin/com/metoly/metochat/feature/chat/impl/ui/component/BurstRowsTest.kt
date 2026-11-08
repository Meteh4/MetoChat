@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.DaySeparatorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BurstRowsTest {

    private fun message(
        key: String = "a",
        body: MessageBodyUi = MessageBodyUi.Text("hello"),
        isMine: Boolean = false,
        status: MessageStatusUi? = null,
        uploadProgress: Float? = null,
        time: String = "12:00",
        isEdited: Boolean = false,
    ) = MessageItemUi(
        key = key,
        clientId = key,
        body = body,
        time = time,
        isMine = isMine,
        status = status,
        uploadProgress = uploadProgress,
        isEdited = isEdited,
        isFirstInGroup = true,
        isLastInGroup = true,
    )

    private fun facts(rows: List<BurstRow>) = rows.map {
        listOf(it.key, it.poppable, it.isMine, it.isDeleted, it.sending)
    }

    private class CountingItems(private val delegate: List<ChatItemUi>) : AbstractList<ChatItemUi>() {
        var reads = 0
            private set
        override val size: Int get() = delegate.size
        override fun get(index: Int): ChatItemUi {
            reads++
            return delegate[index]
        }
    }

    @Test
    fun aTimelineRebuildThatOnlyChangesUnrelatedFieldsReusesTheSameRows() {
        val cache = BurstRows()
        val first = cache.of(listOf(message(uploadProgress = 0.1f, time = "12:00")))

        // An upload tick, a new formatted time or an edit changes ChatItemUi objects but none of
        // the five facts the deletion-burst layer reads.
        val rebuilt = cache.of(
            listOf(message(uploadProgress = 0.85f, time = "12:01", isEdited = true)),
        )

        assertSame(first, rebuilt)
        assertEquals(listOf(listOf("a", true, false, false, false)), facts(rebuilt))
    }

    @Test
    fun unchangedOwnerAndRevisionSkipTheTimelineWalk() {
        val cache = BurstRows()
        val first = cache.of(listOf(message(key = "a", time = "12:00")), owner = "chat-a", revision = 5L)
        val rebuilt = CountingItems(listOf(message(key = "a", time = "12:01", uploadProgress = 0.7f)))

        val reused = cache.of(rebuilt, owner = "chat-a", revision = 5L)

        assertSame(first, reused)
        assertEquals(0, rebuilt.reads)
    }

    @Test
    fun ownerAndRevisionChangesFallBackToBurstFactValidation() {
        val cache = BurstRows()
        cache.of(listOf(message(key = "a")), owner = "chat-a", revision = 5L)
        val changed = CountingItems(listOf(message(key = "a", body = MessageBodyUi.Deleted)))

        val rows = cache.of(changed, owner = "chat-b", revision = 5L)

        assertTrue(changed.reads > 0)
        assertFalse(rows.single().poppable)
        assertTrue(rows.single().isDeleted)
    }

    @Test
    fun eachBurstFactForcesAFreshRowsList() {
        val cache = BurstRows()
        val base = listOf(message())
        val first = cache.of(base)

        val changedKey = cache.of(listOf(message(key = "b")))
        assertNotSame(first, changedKey)
        assertEquals("b", changedKey.single().key)

        val changedPoppable = cache.of(
            listOf(message(body = MessageBodyUi.Sticker(StickerUi.Bundled("s1")))),
        )
        assertNotSame(changedKey, changedPoppable)
        assertFalse(changedPoppable.single().poppable)

        val changedSide = cache.of(listOf(message(isMine = true)))
        assertNotSame(changedPoppable, changedSide)
        assertTrue(changedSide.single().isMine)

        val changedDeleted = cache.of(listOf(message(body = MessageBodyUi.Deleted)))
        assertNotSame(changedSide, changedDeleted)
        assertTrue(changedDeleted.single().isDeleted)
        assertFalse(changedDeleted.single().poppable)

        val changedSending = cache.of(listOf(message(status = MessageStatusUi.Sending)))
        assertNotSame(changedDeleted, changedSending)
        assertTrue(changedSending.single().sending)

        // Coming back to the original facts still yields a list with the original facts.
        assertEquals(facts(first), facts(cache.of(base)))
    }

    @Test
    fun separatorsNeverBecomeBurstRows() {
        val items: List<ChatItemUi> = listOf(
            message(key = "b"),
            DaySeparatorUi(key = "day-1", label = DateLabel.Today),
            message(key = "a"),
            DaySeparatorUi(key = "day-0", label = DateLabel.Yesterday),
        )

        val rows = burstRowsOf(items)

        assertEquals(listOf("b", "a"), rows.map { it.key })
    }

    @Test
    fun anEmptyTimelineKeepsOneStableInstance() {
        val cache = BurstRows()

        val first = cache.of(emptyList())

        assertTrue(first.isEmpty())
        assertSame(first, cache.of(emptyList()))
    }

    @Test
    fun burstFactEqualityComparesEveryFieldAndTheOrder() {
        val base: List<ChatItemUi> = listOf(message(key = "a"), message(key = "b"))
        val rows = burstRowsOf(base)
        val same: List<ChatItemUi> = listOf(message(key = "a"), message(key = "b"))

        assertTrue(itemsHaveSameBurstFacts(base, rows))
        assertTrue(itemsHaveSameBurstFacts(same, rows))
        assertFalse(itemsHaveSameBurstFacts(same.reversed(), rows))
        assertFalse(itemsHaveSameBurstFacts(same.dropLast(1), rows))
        assertFalse(
            itemsHaveSameBurstFacts(
                listOf(message(key = "a"), message(key = "b", status = MessageStatusUi.Sending)), rows,
            ),
        )
        assertFalse(
            itemsHaveSameBurstFacts(listOf(message(key = "a"), message(key = "b", isMine = true)), rows),
        )
        assertFalse(
            itemsHaveSameBurstFacts(
                listOf(message(key = "a"), message(key = "b", body = MessageBodyUi.Deleted)), rows,
            ),
        )
        assertFalse(
            itemsHaveSameBurstFacts(
                listOf(
                    message(key = "a"),
                    message(key = "b", body = MessageBodyUi.Sticker(StickerUi.Bundled("s"))),
                ),
                rows,
            ),
        )
    }

    private fun separator(key: String) = DaySeparatorUi(key = key, label = DateLabel.Today)

    @Test
    fun unchangedFactsAreRecognisedWithoutBuildingRows() {
        val base: List<ChatItemUi> = listOf(
            separator("day-2"),
            message(key = "b"),
            separator("day-1"),
            message(key = "a", uploadProgress = 0.1f, time = "12:00"),
        )
        val rows = burstRowsOf(base)
        val rebuilt: List<ChatItemUi> = listOf(
            separator("day-2"),
            message(key = "b", uploadProgress = 0.9f, time = "12:07"),
            separator("day-1"),
            message(key = "a", isEdited = true),
        )

        assertTrue(itemsHaveSameBurstFacts(base, rows))
        assertTrue(itemsHaveSameBurstFacts(rebuilt, rows))
    }

    @Test
    fun eachOfTheFiveFactsBreaksTheDirectComparison() {
        val base: List<ChatItemUi> = listOf(message(key = "a"))
        val rows = burstRowsOf(base)

        assertFalse(itemsHaveSameBurstFacts(listOf(message(key = "b")), rows))
        assertFalse(
            itemsHaveSameBurstFacts(
                listOf(message(body = MessageBodyUi.Sticker(StickerUi.Bundled("s")))), rows,
            ),
        )
        assertFalse(itemsHaveSameBurstFacts(listOf(message(isMine = true)), rows))
        assertFalse(itemsHaveSameBurstFacts(listOf(message(body = MessageBodyUi.Deleted)), rows))
        assertFalse(itemsHaveSameBurstFacts(listOf(message(status = MessageStatusUi.Sending)), rows))
    }

    @Test
    fun aDifferentNumberOfMessageRowsBreaksTheDirectComparison() {
        val rows = burstRowsOf(listOf(message(key = "b"), message(key = "a")))

        // Non-message rows are skipped on both sides, but every message row must have a match.
        assertTrue(itemsHaveSameBurstFacts(listOf(separator("d"), message("b"), message("a")), rows))
        assertFalse(itemsHaveSameBurstFacts(listOf(message("b")), rows))
        assertFalse(itemsHaveSameBurstFacts(listOf(message("b"), message("a"), message("c")), rows))
        assertFalse(itemsHaveSameBurstFacts(listOf(message("a"), message("b")), rows))
    }

    @Test
    fun anEmptyOrNonMessageTimelineMatchesEmptyRows() {
        assertTrue(itemsHaveSameBurstFacts(emptyList(), emptyList()))
        assertTrue(itemsHaveSameBurstFacts(listOf(separator("d1"), separator("d2")), emptyList()))
        assertFalse(itemsHaveSameBurstFacts(listOf(message("a")), emptyList()))
        assertFalse(itemsHaveSameBurstFacts(emptyList(), burstRowsOf(listOf(message("a")))))
    }

    @Test
    fun theExactTimelineInstanceTakesTheIdentityFastPath() {
        val items = CountingItems(listOf(message(key = "a"), separator("day")))
        val cache = BurstRows()
        val first = cache.of(items)
        val reads = items.reads

        assertTrue(reads > 0)
        assertSame(first, cache.of(items))
        assertEquals(reads, items.reads)
    }

    @Test
    fun aRebuiltTimelineWithTheSameBurstFactsIsScannedOnceAndThenCached() {
        val cache = BurstRows()
        val first = cache.of(listOf(message(uploadProgress = 0.1f)))
        val rebuilt = CountingItems(listOf(message(uploadProgress = 0.9f, time = "12:05")))

        assertSame(first, cache.of(rebuilt))
        val reads = rebuilt.reads
        assertTrue(reads > 0)
        assertSame(first, cache.of(rebuilt))
        assertEquals(reads, rebuilt.reads)
    }

    @Test
    fun theCacheReusesItsInstanceAcrossRebuiltRowsWithSeparators() {
        val cache = BurstRows()
        val first: List<ChatItemUi> = listOf(
            separator("day-1"),
            message(key = "b", uploadProgress = 0.1f),
            message(key = "a"),
        )
        val initial = cache.of(first)
        val tick: List<ChatItemUi> = listOf(
            separator("day-1"),
            message(key = "b", uploadProgress = 0.75f, time = "12:09", isEdited = true),
            message(key = "a", time = "12:09"),
        )

        assertSame(initial, cache.of(tick))
        assertEquals(listOf("b", "a"), initial.map { it.key })
        assertNotSame(initial, cache.of(listOf(separator("day-1"), message(key = "b"), message(key = "z"))))
    }

}
