@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

/** State resolution for the chip's neutral body, selection tint and disabled appearance. */
class MetoFilterChipColorsTest {
    private val colors = MetoFilterChipColors(
        containerColor = Color(0xFFEAE7EF),
        contentColor = Color(0xFF46464F),
        selectedContainerColor = Color(0x1A4C56AF),
        selectedContentColor = Color(0xFF4C56AF),
        disabledContainerColor = Color(0x61EAE7EF),
        disabledContentColor = Color(0x6146464F),
    )

    @Test
    fun `an unselected chip keeps the neutral body and content`() {
        assertEquals(colors.containerColor, colors.containerColorFor(enabled = true))
        assertEquals(colors.contentColor, colors.contentColorFor(selected = false, enabled = true))
        assertEquals(Color.Transparent, colors.selectionTintFor(selected = false, enabled = true))
    }

    @Test
    fun `a selected chip keeps the body and adds its configured tint and content`() {
        assertEquals(colors.containerColor, colors.containerColorFor(enabled = true))
        assertEquals(colors.selectedContentColor, colors.contentColorFor(selected = true, enabled = true))
        assertEquals(colors.selectedContainerColor, colors.selectionTintFor(selected = true, enabled = true))
    }

    @Test
    fun `a section accent changes the selected tint and label without changing the neutral or disabled states`() {
        val blue = Color(0xFF3D8BFF)
        val readableBlue = Color(0xFF24599B)
        val custom = filterChipColors(
            container = colors.containerColor,
            content = colors.contentColor,
            selectedColor = blue,
            selectedContent = readableBlue,
        )

        assertEquals(blue.copy(alpha = 0.10f), custom.selectionTintFor(selected = true, enabled = true))
        assertEquals(readableBlue, custom.contentColorFor(selected = true, enabled = true))
        assertEquals(colors.contentColor, custom.contentColorFor(selected = false, enabled = true))
        assertEquals(Color.Transparent, custom.selectionTintFor(selected = false, enabled = true))
        assertEquals(Color.Transparent, custom.selectionTintFor(selected = true, enabled = false))
        assertEquals(colors.contentColor.copy(alpha = 0.38f), custom.contentColorFor(selected = true, enabled = false))
    }

    @Test
    fun `a disabled unselected chip fades its body and content without a tint`() {
        assertEquals(colors.disabledContainerColor, colors.containerColorFor(enabled = false))
        assertEquals(colors.disabledContentColor, colors.contentColorFor(selected = false, enabled = false))
        assertEquals(Color.Transparent, colors.selectionTintFor(selected = false, enabled = false))
    }

    @Test
    fun `a disabled selected chip stays muted and never wears the active tint`() {
        assertEquals(colors.disabledContainerColor, colors.containerColorFor(enabled = false))
        assertEquals(colors.disabledContentColor, colors.contentColorFor(selected = true, enabled = false))
        assertEquals(Color.Transparent, colors.selectionTintFor(selected = true, enabled = false))
    }
}
