@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.storage

import androidx.compose.ui.graphics.Color
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.feature.profile.impl.ui.ProfileSectionColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The storage usage chart uses App blue, with a matching shade per file type in its legend. */
class StorageChartColorsTest {

    @Test
    fun `bar and legend have distinct blue shades in both themes`() {
        for (onSurface in listOf(Color(0xFF1B1B21), Color(0xFFE4E1E9))) {
            val shades = MediaFileKind.entries.map { it.storageColor(onSurface) }
            assertEquals(ProfileSectionColors.App, shades.first())
            assertEquals(MediaFileKind.entries.size, shades.distinct().size)
            for (shade in shades) {
                assertTrue(shade.blue > shade.red && shade.blue > shade.green, "Chart shade must stay blue")
            }
        }
    }
}
