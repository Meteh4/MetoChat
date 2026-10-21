@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.settings

import platform.Foundation.NSUserDefaults

private const val KEY_NAMESPACE = "com.metoly.metochat."

/**
 * iOS [DevicePreferencesDataSource] backed by [NSUserDefaults.standardUserDefaults].
 *
 * `NSUserDefaults` is thread-safe and writes straight through to `cfprefsd` over IPC, surviving
 * immediate app termination and system memory-pressure eviction without an explicit `synchronize()`.
 */
internal class IosDevicePreferencesDataSource(
    private val defaults: NSUserDefaults = NSUserDefaults.standardUserDefaults,
) : DevicePreferencesDataSource {

    override fun getString(key: String): String? = defaults.stringForKey(KEY_NAMESPACE + key)

    override fun putString(key: String, value: String?) {
        val namespacedKey = KEY_NAMESPACE + key
        if (value == null) {
            defaults.removeObjectForKey(namespacedKey)
        } else {
            defaults.setObject(value, forKey = namespacedKey)
        }
    }
}
