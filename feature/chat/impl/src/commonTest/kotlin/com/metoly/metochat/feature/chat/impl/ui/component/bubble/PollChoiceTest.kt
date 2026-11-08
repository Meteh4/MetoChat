@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import com.metoly.metochat.feature.chat.impl.ui.model.PollOptionUi
import com.metoly.metochat.feature.chat.impl.ui.model.PollUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

class PollChoiceTest {

    private fun option(id: String, selected: Boolean) = PollOptionUi(
        id = id,
        text = id,
        votes = if (selected) 1 else 0,
        selected = selected,
    )

    @Test
    fun singleChoiceReplacesThePreviousAnswerWithAnImmutableList() {
        val poll = PollUi(
            question = "Pick one",
            multiple = false,
            options = persistentListOf(option("a", selected = true), option("b", selected = false)),
        )

        val choice = poll.choiceAfterTap(poll.options[1])

        assertEquals(persistentListOf("b"), choice)
        assertTrue(choice is ImmutableList<*>)
    }

    @Test
    fun tappingTheSelectedSingleChoiceWithdrawsIt() {
        val poll = PollUi(
            question = "Pick one",
            multiple = false,
            options = persistentListOf(option("a", selected = true)),
        )

        assertEquals(persistentListOf<String>(), poll.choiceAfterTap(poll.options.single()))
    }

    @Test
    fun multipleChoicePreservesOptionOrderWhileToggling() {
        val poll = PollUi(
            question = "Pick any",
            multiple = true,
            options = persistentListOf(
                option("a", selected = true),
                option("b", selected = true),
                option("c", selected = false),
            ),
        )

        assertEquals(persistentListOf("a"), poll.choiceAfterTap(poll.options[1]))
        assertEquals(persistentListOf("a", "b", "c"), poll.choiceAfterTap(poll.options[2]))
    }
}
