@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The tab and its destinations must share accents without making small labels unreadable. */
class ProfileSectionColorsTest {

    @Test
    fun `each profile group keeps its original tab tint`() {
        assertEquals(MetoSettingColors.Profile, ProfileSectionColors.Account)
        assertEquals(MetoSettingColors.Privacy, ProfileSectionColors.Security)
        assertEquals(MetoSettingColors.Storage, ProfileSectionColors.App)
    }

    @Test
    fun `section accent labels remain readable on tinted pills in both themes`() {
        // The neutral chip surfaces and onSurface colors from the light/dark MetoChat palettes.
        val themes = listOf(
            Color(0xFFEAE7EF) to Color(0xFF1B1B21),
            Color(0xFF2A292F) to Color(0xFFE4E1E9),
        )
        for (accent in listOf(ProfileSectionColors.Account, ProfileSectionColors.Security, ProfileSectionColors.App)) {
            for ((surface, onSurface) in themes) {
                for (alpha in listOf(0.10f, 0.12f, 0.14f)) {
                    val background = accent.copy(alpha = alpha).compositeOver(surface)
                    val label = ProfileSectionColors.readableOnSurface(accent, onSurface)
                    assertTrue(contrastRatio(label, background) >= MINIMUM_TEXT_CONTRAST, "Unreadable profile section label")
                }
            }
        }
    }

    @Test
    fun `selected radio and checkbox marks contrast with each section accent`() {
        for (accent in listOf(ProfileSectionColors.Account, ProfileSectionColors.Security, ProfileSectionColors.App)) {
            assertTrue(
                contrastRatio(ProfileSectionColors.onAccent(accent), accent) >= MINIMUM_MARK_CONTRAST,
                "Unreadable selection mark",
            )
        }
    }

    private fun contrastRatio(first: Color, second: Color): Float {
        val a = first.luminance()
        val b = second.luminance()
        return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
    }

    private companion object {
        const val MINIMUM_TEXT_CONTRAST = 4.5f
        const val MINIMUM_MARK_CONTRAST = 3f
    }
}
