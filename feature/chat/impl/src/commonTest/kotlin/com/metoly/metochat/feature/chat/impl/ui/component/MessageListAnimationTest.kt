@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals

class MessageListAnimationTest {

    @Test
    fun arrivalUsesTheBubbleSideInBothLayoutDirections() {
        val cases = listOf(
            Triple(ArrivalSide.Start, LayoutDirection.Ltr, false),
            Triple(ArrivalSide.End, LayoutDirection.Ltr, true),
            Triple(ArrivalSide.Start, LayoutDirection.Rtl, true),
            Triple(ArrivalSide.End, LayoutDirection.Rtl, false),
        )

        cases.forEach { (side, direction, expected) ->
            assertEquals(expected, arrivalStartsFromRight(side, direction))
        }
    }

    @Test
    fun fadeOutIsSuppressedOnlyWhenTheBurstLayerOwnsTheRemoval() {
        val cases = listOf(
            Triple(true, false, false) to true,  // ordinary poppable message
            Triple(true, true, false) to false,  // deletion burst draws over the removed bubble
            Triple(true, false, true) to false,  // send recall owns the outgoing bubble
            Triple(false, true, false) to true,  // non-poppable rows still fade as before
            Triple(false, false, true) to true,
        )

        cases.forEach { (inputs, expected) ->
            val (canPop, deletionPending, isSending) = inputs
            assertEquals(
                expected,
                shouldFadeOutMessageRow(canPop, deletionPending, isSending),
                "canPop=$canPop, deletionPending=$deletionPending, isSending=$isSending",
            )
        }
    }
}
