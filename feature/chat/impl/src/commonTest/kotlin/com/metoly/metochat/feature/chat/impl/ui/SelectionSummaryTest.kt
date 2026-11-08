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

    /** The exact three-pass chain that used to run inside three separate remember blocks. */
    private data class Original(
        val deletableKeys: List<String>,
        val starKeys: List<String>,
        val copyText: String,
        val canDelete: Boolean,
        val canStar: Boolean,
        val areAllStarred: Boolean,
    )

    private fun original(rows: List<Row>): Original {
        val deletableKeys = rows.filter { it.messageId != null || it.failed }.map { it.key }
        val starCandidates = rows.filter { it.messageId != null }
        val copyText = rows.asReversed()
            .mapNotNull { it.text?.takeIf { text -> text.isNotBlank() } }
            .joinToString(separator = "\n")
        val canDelete = rows.isNotEmpty() && deletableKeys.size == rows.size
        val canStar = rows.isNotEmpty() && starCandidates.size == rows.size
        return Original(
            deletableKeys = deletableKeys,
            starKeys = starCandidates.map { it.key },
            copyText = copyText,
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
        assertEquals(expected.copyText, actual.copyText)
        assertEquals(expected.canDelete, actual.canDelete)
        assertEquals(expected.canStar, actual.canStar)
        assertEquals(expected.areAllStarred, actual.areAllStarred)
    }

    @Test
    fun emptySelectionUsesSharedEmptyListsAndDisablesEverything() {
        val result = summary(emptyList())
        assertSame(emptyList<String>(), result.deletableKeys)
        assertSame(emptyList<String>(), result.starKeys)
        assertEquals("", result.copyText)
        assertFalse(result.canDelete)
        assertFalse(result.canStar)
        assertFalse(result.areAllStarred)
        assertEqualsOriginal(emptyList())
    }

    @Test
    fun deletableKeysKeepTheirOriginalOrder() {
        val rows = listOf(
            Row("a", messageId = "1", text = "first"),
            Row("b", text = "not deletable"),
            Row("c", failed = true, text = "third"),
            Row("d", messageId = "4", text = "fourth"),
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
            Row("d", text = "no id"),
        )
        assertEquals(listOf("a", "c"), summary(rows).starKeys)
        assertEqualsOriginal(rows)
    }

    @Test
    fun copyTextIsNewestFirstAndSkipsBlankLines() {
        val rows = listOf(
            Row("a", messageId = "1", text = "oldest"),
            Row("b", messageId = "2", text = null),
            Row("c", messageId = "3", text = ""),
            Row("d", messageId = "4", text = "   "),
            Row("e", messageId = "5", text = "newest"),
        )
        assertEquals("newest\noldest", summary(rows).copyText)
        assertEqualsOriginal(rows)
    }

    @Test
    fun canDeleteRequiresEveryRowToBeDeletable() {
        assertTrue(summary(listOf(Row("a", messageId = "1"), Row("b", failed = true))).canDelete)
        assertFalse(summary(listOf(Row("a", messageId = "1"), Row("b", text = "pending"))).canDelete)
    }

    @Test
    fun canStarRequiresEveryRowToHaveAServerId() {
        assertTrue(summary(listOf(Row("a", messageId = "1"), Row("b", messageId = "2"))).canStar)
        assertFalse(summary(listOf(Row("a", messageId = "1"), Row("b", failed = true))).canStar)
    }

    @Test
    fun areAllStarredIsFalseWhenAnyCandidateIsUnstarredOrAnyIdIsMissing() {
        assertTrue(summary(listOf(Row("a", messageId = "1", starred = true),
            Row("b", messageId = "2", starred = true))).areAllStarred)
        assertFalse(summary(listOf(Row("a", messageId = "1", starred = true),
            Row("b", messageId = "2", starred = false))).areAllStarred)
        assertFalse(summary(listOf(Row("a", messageId = "1", starred = true),
            Row("b", failed = true, starred = true))).areAllStarred)
    }

    @Test
    fun failedMessagesWithoutAnIdAreDeletableButNotStarCandidates() {
        val rows = listOf(Row("pending", failed = true, text = "retry"))
        val result = summary(rows)
        assertEquals(listOf("pending"), result.deletableKeys)
        assertTrue(result.starKeys.isEmpty())
        assertTrue(result.canDelete)
        assertFalse(result.canStar)
        assertEqualsOriginal(rows)
    }

    @Test
    fun singleRowAndAllBlankTextsAreHandled() {
        val single = listOf(Row("only", messageId = "1", starred = true, text = "hello"))
        assertEquals("hello", summary(single).copyText)
        assertTrue(summary(single).areAllStarred)
        assertEqualsOriginal(single)

        val blanks = listOf(Row("a", messageId = "1", text = " "), Row("b", messageId = "2", text = ""))
        assertEquals("", summary(blanks).copyText)
        assertEqualsOriginal(blanks)
    }

    @Test
    fun randomizedSelectionsMatchTheOriginalThreePassChain() {
        var seed = 3501
        fun next(limit: Int): Int {
            seed = (seed * 1_103_515_245 + 12_345) and 0x7fffffff
            return seed % limit
        }
        repeat(2_000) { case ->
            val rows = List(next(9)) { index ->
                val hasId = next(3) != 0
                Row(
                    key = "k$case-$index",
                    messageId = if (hasId) "m$index" else null,
                    failed = next(4) == 0,
                    starred = next(2) == 0,
                    text = when (next(5)) {
                        0 -> null
                        1 -> ""
                        2 -> "  "
                        else -> "text-$case-$index",
                    },
                )
            }
            val expected = original(rows)
            val actual = summary(rows)
            assertEquals(expected.deletableKeys, actual.deletableKeys, "deletable keys in case $case")
            assertEquals(expected.starKeys, actual.starKeys, "star keys in case $case")
            assertEquals(expected.copyText, actual.copyText, "copy text in case $case")
            assertEquals(expected.canDelete, actual.canDelete, "canDelete in case $case")
            assertEquals(expected.canStar, actual.canStar, "canStar in case $case")
            assertEquals(expected.areAllStarred, actual.areAllStarred, "areAllStarred in case $case")
        }
    }
}
