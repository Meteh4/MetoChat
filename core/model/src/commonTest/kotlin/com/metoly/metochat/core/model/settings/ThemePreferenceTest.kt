@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

class ThemePreferenceTest {

    @Test
    fun `default theme preference follows the system`() {
        assertEquals(ThemePreference.System, ThemePreference.Default)
    }

    @Test
    fun `every theme preference round-trips through JSON serialization`() {
        ThemePreference.entries.forEach { preference ->
            val encoded = Json.encodeToString(preference)
            assertEquals(preference, Json.decodeFromString<ThemePreference>(encoded))
        }
    }
}
