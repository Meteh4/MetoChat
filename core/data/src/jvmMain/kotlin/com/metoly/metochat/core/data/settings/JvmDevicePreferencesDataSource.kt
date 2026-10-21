@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.settings

import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.filesDir
import io.github.vinceglb.filekit.path
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties

private const val PREFS_FILE_NAME = "device-preferences.properties"
private const val PREFS_TEMP_FILE_NAME = "device-preferences.properties.tmp"

/**
 * Desktop (JVM) [DevicePreferencesDataSource] stored as a UTF-8 `Properties` file under
 * `FileKit.filesDir` (`java.base` only — compatible with the jlink runtime list in `desktopApp`).
 *
 * Writes stage into a sibling `.tmp` file and replace the target via [Files.move] so power loss or
 * forced termination mid-write never leaves a half-written properties file behind.
 */
internal class JvmDevicePreferencesDataSource(
    directory: Path = Path.of(FileKit.filesDir.path),
) : DevicePreferencesDataSource {

    private val lock = Any()
    private val file: Path = directory.resolve(PREFS_FILE_NAME)
    private val tempFile: Path = directory.resolve(PREFS_TEMP_FILE_NAME)

    override fun getString(key: String): String? = synchronized(lock) {
        readProperties().getProperty(key)
    }

    override fun putString(key: String, value: String?) {
        synchronized(lock) {
            val properties = readProperties()
            if (value == null) {
                properties.remove(key)
            } else {
                properties.setProperty(key, value)
            }
            Files.createDirectories(file.parent)
            Files.newBufferedWriter(tempFile, Charsets.UTF_8).use { writer ->
                properties.store(writer, null)
            }
            Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun readProperties(): Properties {
        val properties = Properties()
        if (Files.isRegularFile(file)) {
            Files.newBufferedReader(file, Charsets.UTF_8).use(properties::load)
        }
        return properties
    }
}
