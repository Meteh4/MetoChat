@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import android.content.Context
import android.os.Build
import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.uuid.Uuid

/**
 * Android [DeviceIdentity]: manufacturer + model where the platform exposes them, the OS release,
 * and the app's `versionName`. The installation id is generated once and kept in the app's private
 * preferences, so a reinstall looks like a new device (which it is, to the server).
 */
internal class AndroidDeviceIdentity(
    context: Context,
    private val preferences: DevicePreferencesDataSource,
) : DeviceIdentity {

    private val appContext: Context = context.applicationContext

    override fun deviceInfo(): LocalDeviceInfo {
        val osVersion = Build.VERSION.RELEASE.takeIf { it.isNotBlank() }?.let { "Android $it" }
        return LocalDeviceInfo(
            deviceId = installationId(),
            deviceName = deviceName(),
            platform = DevicePlatform.ANDROID,
            osVersion = osVersion,
            appVersion = appVersionName(),
        )
    }

    override fun rotateInstallationIdForTest(): String? {
        val previous = preferences.getString(DEVICE_ID_PREFERENCE_KEY)
        val generated = Uuid.random().toString()
        if (generated == previous) return null
        preferences.putString(DEVICE_ID_PREFERENCE_KEY, generated)
        return generated
    }

    private fun deviceName(): String {
        val manufacturer = Build.MANUFACTURER
            .trim()
            .takeIf { it.isNotEmpty() }
            ?.replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.trim().takeIf { it.isNotEmpty() }
        val name = listOfNotNull(manufacturer, model).joinToString(" ")
        return name.ifBlank { "Android device" }
    }

    private fun installationId(): String {
        preferences.getString(DEVICE_ID_PREFERENCE_KEY)?.let { return it }
        val generated = Uuid.random().toString()
        preferences.putString(DEVICE_ID_PREFERENCE_KEY, generated)
        return generated
    }

    private fun appVersionName(): String? = runCatching {
        @Suppress("DEPRECATION")
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
    }.getOrNull()
}
