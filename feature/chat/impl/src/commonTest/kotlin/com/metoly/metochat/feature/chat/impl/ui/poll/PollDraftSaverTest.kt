@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.poll

import androidx.compose.runtime.saveable.SaverScope
import com.metoly.metochat.core.domain.validation.MessageLimits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * What the poll sheet's draft saves, and what it accepts back (PROJECT_RULES §11.3). A saved state
 * that this version cannot read is restored as far as it goes — a restore that throws is a sheet
 * that never opens again.
 */
class PollDraftSaverTest {

    /** Whatever a draft holds is saveable here; the real registry's answers are Android's business. */
    private val scope = object : SaverScope {
        override fun canBeSaved(value: Any): Boolean = true
    }

    @Test
    fun `a draft that is saved and restored keeps its question, answers and mode`() {
        val draft = PollDraft(question = "Which day?", options = listOf("Monday", "Tuesday"), multiple = true)

        val saved = PollDraft.Saver.save(scope, draft)!!

        val restored = PollDraft.Saver.restore(saved)!!

        assertEquals("Which day?", restored.question.text.toString())
        assertEquals(listOf("Monday", "Tuesday"), restored.options.map { it.text.text.toString() })
        assertEquals(true, restored.multiple)
    }

    @Test
    fun `a shortened list restores defaults instead of throwing`() {
        val restored = PollDraft.Saver.restore(emptyList<Any>())!!

        assertEquals("", restored.question.text.toString())
        assertEquals(MessageLimits.MIN_POLL_OPTIONS, restored.options.size)
        assertFalse(restored.multiple)
    }

    @Test
    fun `answers of the wrong type are dropped, and the rest still lands`() {
        val restored = PollDraft.Saver.restore(listOf<Any>("Question", true, "Monday", 7))!!

        assertEquals(listOf("Monday"), restored.options.map { it.text.text.toString() })
        assertEquals(true, restored.multiple)
    }
}
