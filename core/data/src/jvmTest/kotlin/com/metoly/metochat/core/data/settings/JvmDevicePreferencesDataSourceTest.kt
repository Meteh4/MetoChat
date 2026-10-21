@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.settings

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JvmDevicePreferencesDataSourceTest {

    @Test
    fun `persists and deletes values atomically across new instances`() {
        val tempDir = Files.createTempDirectory("metochat-prefs-test")
        try {
            val writer = JvmDevicePreferencesDataSource(directory = tempDir)
            assertNull(writer.getString("theme_preference"))

            writer.putString("theme_preference", "dark")

            // Fresh instance reading straight from disk simulates a new JVM process.
            val reader = JvmDevicePreferencesDataSource(directory = tempDir)
            assertEquals("dark", reader.getString("theme_preference"))

            reader.putString("theme_preference", null)
            assertNull(JvmDevicePreferencesDataSource(directory = tempDir).getString("theme_preference"))
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
