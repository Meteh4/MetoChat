@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SelectionSummaryTest {

    /** Stands in for MessageItemUi so the pure helper needs no real chat rows. */
    private data class Row(
        val key: String,
        val messageId: String? = null,
        val failed: Boolean = false,
        val starred: Boolean = false,
        val text: String? = null,
    )

    /** The separate derivations that used to run inside their own remember blocks. */
    private data class Original(
        val deletableKeys: List<String>,
        val starKeys: List<String>,
        val canCopy: Boolean,
        val canDelete: Boolean,
        val canStar: Boolean,
        val areAllStarred: Boolean,
    )

    private fun original(rows: List<Row>): Original {
        val deletableKeys = rows.filter { it.messageId != null || it.failed }.map { it.key }
        val starCandidates = rows.filter { it.messageId != null }
        val canDelete = rows.isNotEmpty() && deletableKeys.size == rows.size
        val canStar = rows.isNotEmpty() && starCandidates.size == rows.size
        return Original(
            deletableKeys = deletableKeys,
            starKeys = starCandidates.map { it.key },
            canCopy = rows.any { it.text != null },
            canDelete = canDelete,
            canStar = canStar,
            areAllStarred = canStar && starCandidates.all { it.starred },
        )
    }

    private fun summary(rows: List<Row>) = selectionSummaryOf(
        selected = rows,
        keyOf = { it.key },
        isDeletable = { it.messageId != null || it.failed },
        hasMessageId = { it.messageId != null },
        isStarred = { it.starred },
        copyTextOf = { it.text },
    )

    private fun assertEqualsOriginal(rows: List<Row>) {
        val expected = original(rows)
        val actual = summary(rows)
        assertEquals(expected.deletableKeys, actual.deletableKeys)
        assertEquals(expected.starKeys, actual.starKeys)
        assertEquals(expected.canCopy, actual.canCopy)
        assertEquals(expected.canDelete, actual.canDelete)
        assertEquals(expected.canStar, actual.canStar)
        assertEquals(expected.areAllStarred, actual.areAllStarred)
    }

    @Test
    fun emptySelectionUsesSharedEmptyListsAndDisablesEverything() {
        val result = summary(emptyList())
        assertSame(emptyList<String>(), result.deletableKeys)
        assertSame(emptyList<String>(), result.starKeys)
        assertFalse(result.canCopy)
        assertFalse(result.canDelete)
        assertFalse(result.canStar)
        assertFalse(result.areAllStarred)
        assertEqualsOriginal(emptyList())
    }

    @Test
    fun deletableKeysKeepTheirOriginalOrder() {
        val rows = listOf(
            Row("a", messageId = "1"),
            Row("b"),
            Row("c", failed = true),
            Row("d", messageId = "4"),
        )
        assertEquals(listOf("a", "c", "d"), summary(rows).deletableKeys)
        assertEqualsOriginal(rows)
    }

    @Test
    fun starKeysKeepTheirOriginalOrder() {
        val rows = listOf(
            Row("a", messageId = "1", starred = true),
            Row("b", failed = true),
            Row("c", messageId = "3"),
            Row("d"),
        )
        assertEquals(listOf("a", "c"), summary(rows).starKeys)
        assertEqualsOriginal(rows)
    }

    @Test
    fun canCopyIsTrueWhenAnySelectedRowHasTextToCopy() {
        assertTrue(summary(listOf(Row("a", messageId = "1", text = "hello"), Row("b", messageId = "2"))).canCopy)
        assertFalse(summary(listOf(Row("a", messageId = "1"), Row("b", failed = true))).canCopy)
    }

    @Test
    fun canDeleteRequiresEveryRowToBeDeletable() {
        assertTrue(summary(listOf(Row("a", messageId = "1"), Row("b", failed = true))).canDelete)
        assertFalse(summary(listOf(Row("a", messageId = "1"), Row("b"))).canDelete)
    }

    @Test
    fun canStarRequiresEveryRowToHaveAServerId() {
        assertTrue(summary(listOf(Row("a", messageId = "1"), Row("b", messageId = "2"))).canStar)
        assertFalse(summary(listOf(Row("a", messageId = "1"), Row("b", failed = true))).canStar)
    }

    @Test
    fun areAllStarredIsFalseWhenAnyCandidateIsUnstarredOrAnyIdIsMissing() {
        assertTrue(
            summary(
                listOf(Row("a", messageId = "1", starred = true), Row("b", messageId = "2", starred = true)),
            ).areAllStarred,
        )
        assertFalse(
            summary(
                listOf(Row("a", messageId = "1", starred = true), Row("b", messageId = "2", starred = false)),
            ).areAllStarred,
        )
        assertFalse(
            summary(
                listOf(Row("a", messageId = "1", starred = true), Row("b", failed = true, starred = true)),
            ).areAllStarred,
        )
    }

    @Test
    fun failedMessagesWithoutAnIdAreDeletableButNotStarCandidates() {
        val rows = listOf(Row("pending", failed = true))
        val result = summary(rows)
        assertEquals(listOf("pending"), result.deletableKeys)
        assertTrue(result.starKeys.isEmpty())
        assertTrue(result.canDelete)
        assertFalse(result.canStar)
        assertEqualsOriginal(rows)
    }

    @Test
    fun aStarredSingleRowIsAllStarred() {
        val single = listOf(Row("only", messageId = "1", starred = true))
        assertTrue(summary(single).areAllStarred)
        assertEqualsOriginal(single)
    }

    @Test
    fun randomizedSelectionsMatchTheOriginalChain() {
        var seed = 3501
        fun next(limit: Int): Int {
            seed = (seed * 1_103_515_245 + 12_345) and 0x7fffffff
            return seed % limit
        }
        repeat(2_000) { case ->
            val rows = List(next(9)) { index ->
                Row(
                    key = "k$case-$index",
                    messageId = if (next(3) != 0) "m$index" else null,
                    failed = next(4) == 0,
                    starred = next(2) == 0,
                    text = if (next(5) == 0) null else "text-$case-$index",
                )
            }
            val expected = original(rows)
            val actual = summary(rows)
            assertEquals(expected.deletableKeys, actual.deletableKeys, "deletable keys in case $case")
            assertEquals(expected.starKeys, actual.starKeys, "star keys in case $case")
            assertEquals(expected.canCopy, actual.canCopy, "canCopy in case $case")
            assertEquals(expected.canDelete, actual.canDelete, "canDelete in case $case")
            assertEquals(expected.canStar, actual.canStar, "canStar in case $case")
            assertEquals(expected.areAllStarred, actual.areAllStarred, "areAllStarred in case $case")
        }
    }
}
