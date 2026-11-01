@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import android.content.Context
import android.os.Build
import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import java.io.File
import java.io.FileOutputStream
import kotlin.uuid.Uuid

/**
 * Android [DeviceIdentity]. The installation ID is deliberately NOT kept in backed-up settings:
 * restoring the same ID on another phone could let that phone attempt to reuse a pinned MLS
 * device identity without its Keystore key. It lives in noBackupFilesDir and rotates before native
 * sign-out/account-switch erasure, so a new MLS signer never reuses the server's old device ID.
 * An existing backed-up legacy preference is ignored; an upgrade gets a new device ID. A torn
 * identity file is a hard failure, not permission to silently replace the existing installation.
 */
internal class AndroidDeviceIdentity(
    context: Context,
    private val preferences: DevicePreferencesDataSource,
) : DeviceIdentity {

    private val appContext: Context = context.applicationContext
    private val identityFile: File get() = File(appContext.noBackupFilesDir, "metochat-installation-id")
    private val lock = Any()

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

    /** Call only after invalidating the durable owner marker, before deleting the old MLS vault. */
    fun rotateInstallationId(): String = synchronized(lock) { storeNewId() }

    private fun deviceName(): String {
        val manufacturer = Build.MANUFACTURER
            .trim()
            .takeIf { it.isNotEmpty() }
            ?.replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.trim().takeIf { it.isNotEmpty() }
        val name = listOfNotNull(manufacturer, model).joinToString(" ")
        return name.ifBlank { "Android device" }
    }

    private fun installationId(): String = synchronized(lock) {
        val file = identityFile
        if (file.exists()) {
            check(file.isFile && file.length() in 36..128) { "Android installation identity unavailable" }
            val id = file.readText(Charsets.US_ASCII).trim()
            check(runCatching { Uuid.parse(id).toString() == id }.getOrDefault(false)) {
                "Android installation identity is invalid"
            }
            return@synchronized id
        }
        storeNewId()
    }

    private fun storeNewId(): String {
        val generated = Uuid.random().toString()
        val file = identityFile
        check(file.parentFile?.isDirectory == true) { "Android no-backup directory unavailable" }
        val temporary = File.createTempFile("metochat-installation-", ".tmp", file.parentFile)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(generated.toByteArray(Charsets.US_ASCII))
                output.fd.sync()
            }
            check(temporary.renameTo(file)) { "Android installation identity commit failed" }
            // The old general preferences file is backed up for user settings. Drop its former
            // installation ID after persisting the no-backup copy; do not clone device IDs.
            preferences.putString(DEVICE_ID_PREFERENCE_KEY, null)
            return generated
        } finally {
            temporary.delete()
        }
    }

    private fun appVersionName(): String? = runCatching {
        @Suppress("DEPRECATION")
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
    }.getOrNull()
}
