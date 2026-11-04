@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

/** Both text and password fields use one focus-glow precedence rule. */
class MetoFieldFocusColorsTest {

    @Test
    fun `section focus color replaces primary only when supplied`() {
        val primary = Color(0xFF4C56AF)
        val section = Color(0xFF14B8A6)
        val error = Color(0xFFBA1A1A)
        assertEquals(primary, fieldGlowColor(isError = false, focusedColor = null, primary = primary, error = error))
        assertEquals(section, fieldGlowColor(isError = false, focusedColor = section, primary = primary, error = error))
    }

    @Test
    fun `an inline error always keeps its semantic color`() {
        val error = Color(0xFFBA1A1A)
        assertEquals(
            error,
            fieldGlowColor(isError = true, focusedColor = Color(0xFF14B8A6), primary = Color(0xFF4C56AF), error = error),
        )
    }
}
