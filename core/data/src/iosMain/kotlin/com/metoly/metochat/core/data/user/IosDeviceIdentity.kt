@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.uuid.Uuid
import platform.Foundation.NSBundle
import platform.UIKit.UIDevice

/**
 * iOS [DeviceIdentity]. Without the user-assigned-device-name entitlement `UIDevice.name` returns
 * the model ("iPhone"), which is exactly the neutral label the list should show; the OS string and
 * the bundle's short version complete it.
 */
internal class IosDeviceIdentity(
    private val preferences: DevicePreferencesDataSource,
) : DeviceIdentity {

    override fun deviceInfo(): LocalDeviceInfo {
        val device = UIDevice.currentDevice
        val systemName = device.systemName.takeIf { it.isNotBlank() }
        val systemVersion = device.systemVersion.takeIf { it.isNotBlank() }
        return LocalDeviceInfo(
            deviceId = installationId(),
            deviceName = device.model.takeIf { it.isNotBlank() } ?: "iOS device",
            platform = DevicePlatform.IOS,
            osVersion = listOfNotNull(systemName, systemVersion).joinToString(" ").ifBlank { null },
            appVersion = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String,
        )
    }

    private fun installationId(): String {
        preferences.getString(DEVICE_ID_PREFERENCE_KEY)?.let { return it }
        val generated = Uuid.random().toString()
        preferences.putString(DEVICE_ID_PREFERENCE_KEY, generated)
        return generated
    }
}
