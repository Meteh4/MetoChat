@file:Suppress("RedundantSuppression", "SpellCheckingInspection", "CAST_NEVER_SUCCEEDS")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.uuid.Uuid
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSFileProtectionCompleteUntilFirstUserAuthentication
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.UIKit.UIDevice
import platform.posix.memcpy

/**
 * The installation ID must NOT come from backed-up NSUserDefaults: restoring it on a different
 * phone could impersonate a server-pinned MLS device without the original phone's Keychain key.
 * Missing or torn files are never recovered from the old backed-up preference. A missing file
 * with an existing native vault is rejected by IosMlsKeyVault, not auto-provisioned.
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosDeviceIdentity(
    private val preferences: DevicePreferencesDataSource,
    private val base: String = IosProtectedLocalStorage.base,
) : DeviceIdentity {
    private val lock = Any()
    private val file: String get() = "$base/metochat-installation-id"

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

    /** After invalidating the Room owner marker; before any native vault deletion. */
    fun rotateInstallationId(): String = synchronized(lock) {
        val old = readExisting()
        storeNewId().also { check(it != old) { "iOS installation rotation failed" } }
    }

    private fun installationId(): String = synchronized(lock) {
        readExisting()?.also {
            // An upgrade intentionally does not migrate the former backed-up device identity.
            preferences.putString(DEVICE_ID_PREFERENCE_KEY, null)
            return@synchronized it
        }
        storeNewId()
    }

    private fun readExisting(): String? {
        if (!IosProtectedLocalStorage.manager.fileExistsAtPath(file)) return null
        check(IosProtectedLocalStorage.isRegularFile(file)) { "iOS installation identity unavailable" }
        val data = NSData.dataWithContentsOfFile(file) ?: error("iOS installation identity unreadable")
        check(data.length.toInt() == 36) { "iOS installation identity is invalid" }
        val bytes = ByteArray(36)
        bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        val id = bytes.decodeToString()
        check(runCatching { Uuid.parse(id).toString() == id }.getOrDefault(false)) {
            "iOS installation identity is invalid"
        }
        return id
    }

    private fun storeNewId(): String {
        IosProtectedLocalStorage.ensureDirectory(base)
        val generated = Uuid.random().toString()
        check((generated as NSString).writeToFile(file, true, NSUTF8StringEncoding, null)) {
            "iOS installation identity commit failed"
        }
        check(IosProtectedLocalStorage.manager.setAttributes(
            mapOf(NSFileProtectionKey to NSFileProtectionCompleteUntilFirstUserAuthentication),
            ofItemAtPath = file, error = null,
        )) { "iOS installation protection failed" }
        IosProtectedLocalStorage.excludeFromBackup(file)
        preferences.putString(DEVICE_ID_PREFERENCE_KEY, null)
        return generated
    }
}
