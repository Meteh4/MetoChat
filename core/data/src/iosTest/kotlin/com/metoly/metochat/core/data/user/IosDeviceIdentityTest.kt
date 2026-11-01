@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid
import platform.Foundation.NSData

/** A backed-up legacy preference must never clone a server-pinned MLS device identity. */
internal class IosDeviceIdentityTest {
    @Test
    fun legacyPreferenceIsIgnoredAndNoBackupIdentityRotates(): Unit {
        val base = "${IosProtectedLocalStorage.base}/ios-installation-test-${Uuid.random()}"
        val prefs = FakePreferences()
        val legacy = Uuid.random().toString()
        prefs.putString(DEVICE_ID_PREFERENCE_KEY, legacy)
        try {
            val first = IosDeviceIdentity(prefs, base)
            val id = first.deviceInfo().deviceId
            assertNotEquals(legacy, id)
            assertEquals(id, IosDeviceIdentity(prefs, base).deviceInfo().deviceId)
            assertNull(prefs.getString(DEVICE_ID_PREFERENCE_KEY))
            assertTrue(IosProtectedLocalStorage.isRegularFile("$base/metochat-installation-id"))
            val next = first.rotateInstallationId()
            assertNotEquals(id, next)
            assertEquals(next, IosDeviceIdentity(prefs, base).deviceInfo().deviceId)

            // A truncated identity is NOT replaced from preferences or auto-regenerated.
            val file = "$base/metochat-installation-id"
            assertTrue(IosProtectedLocalStorage.manager.removeItemAtPath(file, null))
            assertTrue(IosProtectedLocalStorage.manager.createFileAtPath(file, NSData(), null))
            val blocked = runCatching { IosDeviceIdentity(prefs, base).deviceInfo() }.isFailure
            assertTrue(blocked)
        } finally {
            if (IosProtectedLocalStorage.manager.fileExistsAtPath(base)) {
                assertTrue(IosProtectedLocalStorage.manager.removeItemAtPath(base, null))
            }
            assertFalse(IosProtectedLocalStorage.manager.fileExistsAtPath(base))
        }
    }

    private class FakePreferences : DevicePreferencesDataSource {
        private val data = mutableMapOf<String, String>()
        override fun getString(key: String): String? = data[key]
        override fun putString(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
    }
}
