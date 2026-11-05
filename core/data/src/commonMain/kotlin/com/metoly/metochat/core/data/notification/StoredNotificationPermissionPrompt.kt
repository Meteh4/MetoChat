package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.data.settings.DevicePreferencesDataSource
import com.metoly.metochat.core.domain.notification.NotificationPermissionPrompt

private const val REQUESTED_KEY = "notification_permission_requested_v1"

/** Called from the UI thread; the device-local flag survives logout and process death. */
internal class StoredNotificationPermissionPrompt(
    private val store: DevicePreferencesDataSource,
) : NotificationPermissionPrompt {
    override fun claimAutomaticRequest(): Boolean {
        if (store.getString(REQUESTED_KEY) != null) return false
        store.putString(REQUESTED_KEY, "yes")
        return true
    }

    override fun markRequested() {
        store.putString(REQUESTED_KEY, "yes")
    }
}
