@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.settings

import android.content.Context

private const val PREFS_FILE_NAME = "metochat_device_preferences"

/**
 * Android [DevicePreferencesDataSource] backed by app-private `SharedPreferences`
 * (`Context.MODE_PRIVATE`).
 *
 * Uses synchronous `commit()` (`putString` is invoked exclusively on `Dispatchers.IO` inside
 * [DefaultThemePreferencesRepository]) so a process death immediately after selecting a theme can
 * never lose an un-flushed in-memory `apply()` queue.
 */
internal class AndroidDevicePreferencesDataSource(
    context: Context,
) : DevicePreferencesDataSource {

    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_FILE_NAME,
        Context.MODE_PRIVATE,
    )

    override fun getString(key: String): String? = preferences.getString(key, null)

    @Suppress("ApplySharedPref")
    override fun putString(key: String, value: String?) {
        val editor = preferences.edit()
        if (value == null) {
            editor.remove(key)
        } else {
            editor.putString(key, value)
        }
        editor.commit()
    }
}
