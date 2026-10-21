@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.settings

/**
 * Small key-value store for preferences belonging to **this device** rather than an account
 * (`docs/adr/0035-theme-preference.md`).
 *
 * Platform implementations map straight onto the platform's own device preference primitive
 * (`SharedPreferences` on Android, `NSUserDefaults` on iOS, an atomic `Properties` file under
 * `FileKit.filesDir` on Desktop). Reads are synchronous so cold start and process-death recovery
 * can seed UI state before the very first frame is composed.
 */
internal interface DevicePreferencesDataSource {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
}
