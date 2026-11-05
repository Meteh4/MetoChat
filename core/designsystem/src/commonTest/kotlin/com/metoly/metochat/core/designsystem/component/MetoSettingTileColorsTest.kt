@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

/** The selected tile keeps its caller's accent and only varies the faint light's intensity. */
class MetoSettingTileColorsTest {

    @Test
    fun `selection light follows the supplied accent at every animation step`() {
        val blue = Color(0xFF3D8BFF)
        assertEquals(blue.copy(alpha = 0f), selectedTileLight(blue, 0f))
        assertEquals(blue.copy(alpha = 0.06f), selectedTileLight(blue, 0.5f))
        assertEquals(blue.copy(alpha = 0.12f), selectedTileLight(blue, 1f))
    }

    @Test
    fun `selection animation cannot exceed its intended alpha`() {
        val teal = Color(0xFF14B8A6)
        assertEquals(teal.copy(alpha = 0f), selectedTileLight(teal, -1f))
        assertEquals(teal.copy(alpha = 0.12f), selectedTileLight(teal, 2f))
    }
}
