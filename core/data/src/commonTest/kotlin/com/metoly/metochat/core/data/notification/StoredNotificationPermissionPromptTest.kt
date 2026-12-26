package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class StoredNotificationPermissionPromptTest {
    private class InMemoryStore : DevicePreferencesDataSource {
        private val values = mutableMapOf<String, String>()
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String?) {
            if (value == null) values.remove(key) else values[key] = value
        }
    }

    @Test
    fun automaticRequestIsOncePerInstallationEvenAcrossNewInstances() {
        val store = InMemoryStore()
        assertTrue(StoredNotificationPermissionPrompt(store).claimAutomaticRequest())
        assertFalse(StoredNotificationPermissionPrompt(store).claimAutomaticRequest())
    }

    @Test
    fun aManualRequestPreventsAutomaticReprompt() {
        val store = InMemoryStore()
        StoredNotificationPermissionPrompt(store).markRequested()
        assertFalse(StoredNotificationPermissionPrompt(store).claimAutomaticRequest())
    }
}
