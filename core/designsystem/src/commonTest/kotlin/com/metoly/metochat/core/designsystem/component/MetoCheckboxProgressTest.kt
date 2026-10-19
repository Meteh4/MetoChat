@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import kotlin.test.Test
import kotlin.test.assertEquals

class MetoCheckboxProgressTest {

    @Test
    fun `check mark stays hidden while the glow blooms`() {
        assertEquals(0f, checkMarkProgress(0f))
        assertEquals(0f, checkMarkProgress(0.2f))
        assertEquals(0f, checkMarkProgress(0.35f))
    }

    @Test
    fun `check mark draws after the glow and completes with it`() {
        assertEquals(0.5f, checkMarkProgress(0.675f), absoluteTolerance = 0.001f)
        assertEquals(1f, checkMarkProgress(1f))
    }

    @Test
    fun `check mark progress is clamped outside the animation range`() {
        assertEquals(0f, checkMarkProgress(-1f))
        assertEquals(1f, checkMarkProgress(2f))
    }
}
