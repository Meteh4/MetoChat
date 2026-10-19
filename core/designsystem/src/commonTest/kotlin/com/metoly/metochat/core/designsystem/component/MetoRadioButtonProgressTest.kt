@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import kotlin.test.Test
import kotlin.test.assertEquals

class MetoRadioButtonProgressTest {

    @Test
    fun `core dot stays hidden while the glow blooms`() {
        assertEquals(0f, radioDotProgress(0f))
        assertEquals(0f, radioDotProgress(0.2f))
        assertEquals(0f, radioDotProgress(0.3f))
    }

    @Test
    fun `core dot grows after the glow and completes with it`() {
        assertEquals(0.5f, radioDotProgress(0.65f), absoluteTolerance = 0.001f)
        assertEquals(1f, radioDotProgress(1f))
    }

    @Test
    fun `core dot progress is clamped outside the animation range`() {
        assertEquals(0f, radioDotProgress(-1f))
        assertEquals(1f, radioDotProgress(2f))
    }
}
