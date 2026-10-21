@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.uuid.Uuid

/**
 * Desktop [DeviceIdentity]: the operating system the window runs on. The desktop distribution has
 * no version in the library's manifest, so `appVersion` stays `null` rather than inventing one.
 */
internal class JvmDeviceIdentity(
    private val preferences: DevicePreferencesDataSource,
) : DeviceIdentity {

    override fun deviceInfo(): LocalDeviceInfo {
        val osName = System.getProperty("os.name")?.trim().orEmpty()
        val osVersion = System.getProperty("os.version")?.trim()?.takeIf { it.isNotEmpty() }
        return LocalDeviceInfo(
            deviceId = installationId(),
            deviceName = osName.ifBlank { "Desktop" },
            platform = DevicePlatform.DESKTOP,
            osVersion = listOfNotNull(osName.takeIf { it.isNotEmpty() }, osVersion)
                .joinToString(" ")
                .ifBlank { null },
            appVersion = null,
        )
    }

    private fun installationId(): String {
        preferences.getString(DEVICE_ID_PREFERENCE_KEY)?.let { return it }
        val generated = Uuid.random().toString()
        preferences.putString(DEVICE_ID_PREFERENCE_KEY, generated)
        return generated
    }
}
