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
        val base = burstRowsOf(listOf(message(key = "a"), message(key = "b")))
        val same = burstRowsOf(listOf(message(key = "a"), message(key = "b")))

        assertTrue(hasSameBurstFacts(base, base))
        assertTrue(hasSameBurstFacts(base, same))
        assertFalse(hasSameBurstFacts(base, same.reversed()))
        assertFalse(hasSameBurstFacts(base, same.dropLast(1)))
        assertFalse(
            hasSameBurstFacts(
                base,
                burstRowsOf(listOf(message(key = "a"), message(key = "b", status = MessageStatusUi.Sending))),
            ),
        )
        assertFalse(
            hasSameBurstFacts(
                base,
                burstRowsOf(listOf(message(key = "a"), message(key = "b", isMine = true))),
            ),
        )
        assertFalse(
            hasSameBurstFacts(
                base,
                burstRowsOf(listOf(message(key = "a"), message(key = "b", body = MessageBodyUi.Deleted))),
            ),
        )
        assertFalse(
            hasSameBurstFacts(
                base,
                burstRowsOf(
                    listOf(
                        message(key = "a"),
                        message(key = "b", body = MessageBodyUi.Sticker(StickerUi.Bundled("s"))),
                    ),
                ),
            ),
        )
    }
}
